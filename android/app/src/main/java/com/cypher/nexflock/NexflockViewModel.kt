package com.cypher.nexflock

import android.app.Application
import android.bluetooth.le.ScanResult
import android.os.ParcelUuid
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.cypher.nexflock.ui.state.Detection
import com.cypher.nexflock.ui.state.GpsFix
import com.cypher.nexflock.ui.state.MAX_TRACK
import com.cypher.nexflock.ui.state.NexbaseSyncState
import com.cypher.nexflock.ui.state.UiState
import com.cypher.nexflock.ui.state.channelToMhz
import com.cypher.nexflock.ui.state.confidenceName
import com.cypher.nexflock.ui.state.reduceUi
import com.cypher.nexflock.ui.state.upsertDetection
import com.cypher.nexflock.ui.state.upsertUnknown
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import org.json.JSONObject

/**
 * Wires the Wi-Fi backend bridge (NDJSON), the app-side BLE scanner, the
 * platform GPS listener, the per-hit nexbase feed writer, and the debounced
 * nexbase indexer around a single StateFlow<UiState>.
 *
 * Wi-Fi and BLE run concurrently — the Nexus 5 has independent radios so
 * there's no serialization needed (unlike the ESP32-S3 flock-cube which
 * has to pause Wi-Fi 2.2 s out of every 9 s for BLE).
 */
class NexflockViewModel(app: Application) : AndroidViewModel(app) {
    private val bridge = NexflockBridge()
    private val feedWriter = NexbaseFeedWriter()
    private val indexer = NexbaseIndexer(scope = viewModelScope)

    // BLE + GPS pipelines: created eagerly, started when a session begins.
    private val catalog: Catalog by lazy {
        Catalog.fromStream(app.assets.open("catalog.json"))
    }
    private val gpsPipeline = GpsPipeline(app, ::onLocation)
    private val blePipeline = BlePipeline(app, ::onBleScanResult)

    private val _core = MutableStateFlow(UiState())
    val uiState: StateFlow<UiState> =
        combine(_core, indexer.state) { s, sync -> s.copy(nexbase = sync) }
            .stateIn(viewModelScope, SharingStarted.Eagerly, UiState())

    private var stream: Thread? = null

    // --- lifecycle actions ------------------------------------------------

    fun runPreflight() {
        _core.update { it.copy(busy = true, lastError = null) }
        bridge.runJson(BackendCommand.json("preflight"), listener())
    }

    fun startDetect(channels: List<Int> = listOf(1, 6, 11), dwellMs: Int = 400) {
        _core.update { it.copy(parkChannel = null, busy = true, lastError = null) }
        startSensors()
        val args = mutableListOf("detect", "--channels")
        channels.forEach { args += it.toString() }
        args += listOf("--dwell-ms", dwellMs.toString())
        stream = bridge.runJson(args, listener())
    }

    fun startPark(channel: Int, dwellMs: Int = 400) {
        _core.update { it.copy(parkChannel = channel, busy = true, lastError = null) }
        startSensors()
        stream = bridge.runJson(BackendCommand.json(
            "park", "--channel", channel.toString(),
            "--dwell-ms", dwellMs.toString()), listener())
    }

    fun stopDetect() {
        _core.update { it.copy(stopping = true) }
        viewModelScope.launch(Dispatchers.IO) { bridge.signalStop() }
        // BLE + GPS keep running until restore_complete so we don't lose
        // the tail of a batch mid-scan; stopSensors() fires from the
        // listener when restore_complete arrives.
    }

    fun setFilter(f: com.cypher.nexflock.ui.state.DetectionFilter) {
        _core.update { it.copy(filter = f) }
    }
    fun setDestination(d: com.cypher.nexflock.ui.state.Destination) {
        _core.update { it.copy(destination = d) }
    }
    fun dismissError() = _core.update { it.copy(lastError = null) }

    private fun startSensors() {
        gpsPipeline.start()
        blePipeline.start()
    }

    private fun stopSensors() {
        blePipeline.stop()
        gpsPipeline.stop()
    }

    // --- backend NDJSON listener -----------------------------------------

    private fun listener() = object : NexflockBridge.Listener {
        override fun onEvent(event: BackendEvent) {
            when (event.name) {
                "wifi_hit" -> onWifiHit(event.payload)
                "detect_tick", "park_tick" -> {
                    _core.update { reduceUi(it, event) }
                    indexer.tickLive()
                }
                "detect_complete", "park_complete" -> {
                    _core.update { reduceUi(it, event) }
                    indexer.flushNow()   // one final sync of this session's hits
                }
                "restore_complete" -> {
                    _core.update { reduceUi(it, event) }
                    stopSensors()
                    // Force-close the outer su process — Magisk sometimes
                    // keeps the stdout pipe open after the chrooted child
                    // exits, wedging the bridge's reader thread so
                    // onFinished never fires. Destroying the su wrapper
                    // triggers useLines to return; the reducer has already
                    // reset running/stopping/busy so the UI is correct
                    // regardless.
                    viewModelScope.launch(Dispatchers.IO) { bridge.stop() }
                }
                else -> _core.update { reduceUi(it, event) }
            }
        }
        override fun onFinished(exitCode: Int) {
            _core.update { it.copy(busy = false, stopping = false, running = false) }
            // If the reducer's restore_complete branch never fired (odd
            // backend exit), still make sure sensors stop.
            stopSensors()
        }
    }

    /** Geotag a Wi-Fi hit and fold it in. Also writes app-variant feed. */
    private fun onWifiHit(p: JSONObject) {
        val fix = _core.value.gps
        val now = System.currentTimeMillis()
        val det = Detection(
            mac = p.optString("mac"),
            protocol = "wifi_2_4ghz",
            family = p.optString("family"),
            method = p.optString("method"),
            signatureIds = p.optString("signature_ids"),
            ssid = p.optString("ssid"),
            evidence = p.optString("evidence"),
            confidenceLabel = confidenceName(p.optInt("confidence")),
            rssi = p.optInt("rssi"),
            channel = p.optInt("channel"),
            frequency = channelToMhz(p.optInt("channel")),
            confidence = p.optInt("confidence"),
            candidate = p.optBoolean("candidate"),
            firstSeenMs = now,
            lastSeenMs = now,
            lat = fix?.lat, lon = fix?.lon, accuracy = fix?.accuracy,
        )
        _core.update { upsertDetection(it, det) }
        viewModelScope.launch(Dispatchers.IO) { feedWriter.appendDetection(det) }
    }

    // --- GPS callback -----------------------------------------------------

    private fun onLocation(fix: GpsFix) {
        _core.update { state ->
            val track = if (state.running)
                (state.track + fix).let {
                    if (it.size > MAX_TRACK) it.drop(it.size - MAX_TRACK) else it
                }
            else state.track
            state.copy(gps = fix, track = track)
        }
    }

    // --- BLE callback → classify → upsert + feed --------------------------

    private fun onBleScanResult(result: ScanResult) {
        val address = result.device.address ?: return
        val name = result.scanRecord?.deviceName.orEmpty()
        val uuids = result.scanRecord?.serviceUuids
            ?.map { p: ParcelUuid -> p.uuid.toString() } ?: emptyList()
        val uuidsString = BleScoring.uuidsToString(uuids)
        val mfgHex = manufacturerHex(result)
        val fix = _core.value.gps
        val now = System.currentTimeMillis()
        val classified = BleScoring.classify(
            catalog = catalog,
            address = address,
            name = name,
            serviceUuids = uuidsString,
            manufacturerHex = mfgHex,
            rssi = result.rssi,
            nowMs = now,
            fix = fix,
        )
        when (classified) {
            is BleScoring.Classified.Hit -> {
                _core.update { upsertDetection(it, classified.detection) }
                viewModelScope.launch(Dispatchers.IO) {
                    feedWriter.appendDetection(classified.detection)
                }
            }
            is BleScoring.Classified.Miss -> {
                _core.update { upsertUnknown(it, classified.unknown) }
            }
        }
    }

    private fun manufacturerHex(result: ScanResult): String {
        val sa = result.scanRecord?.manufacturerSpecificData ?: return ""
        val parts = mutableListOf<String>()
        for (i in 0 until sa.size()) {
            val companyId = sa.keyAt(i)
            val data = sa.valueAt(i)
            parts += BleScoring.manufacturerToHex(companyId, data)
        }
        return parts.joinToString(" ")
    }

    override fun onCleared() {
        super.onCleared()
        stopSensors()
        indexer.shutdown()
    }
}

private inline fun <T> MutableStateFlow<T>.update(block: (T) -> T) {
    value = block(value)
}
