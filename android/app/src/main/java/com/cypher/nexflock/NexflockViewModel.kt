package com.cypher.nexflock

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.cypher.nexflock.ui.state.Detection
import com.cypher.nexflock.ui.state.GpsFix
import com.cypher.nexflock.ui.state.NexbaseSyncState
import com.cypher.nexflock.ui.state.UiState
import com.cypher.nexflock.ui.state.channelToMhz
import com.cypher.nexflock.ui.state.confidenceName
import com.cypher.nexflock.ui.state.reduceUi
import com.cypher.nexflock.ui.state.upsertDetection
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import org.json.JSONObject

/**
 * Wires the bridge (Wi-Fi backend NDJSON), the feed writer (per-hit nexbase
 * feed), and the debounced nexbase indexer around a single StateFlow<UiState>.
 * Phase 5 will add BluetoothLeScanner + GPS pipelines here.
 */
class NexflockViewModel(app: Application) : AndroidViewModel(app) {
    private val bridge = NexflockBridge()
    private val feedWriter = NexbaseFeedWriter()
    private val indexer = NexbaseIndexer(scope = viewModelScope)

    private val _core = MutableStateFlow(UiState())
    /** UI state — merges the core state with the indexer's sync status. */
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
        val args = mutableListOf("detect", "--channels")
        channels.forEach { args += it.toString() }
        args += listOf("--dwell-ms", dwellMs.toString())
        stream = bridge.runJson(args, listener())
    }

    fun startPark(channel: Int, dwellMs: Int = 400) {
        _core.update { it.copy(parkChannel = channel, busy = true, lastError = null) }
        stream = bridge.runJson(BackendCommand.json(
            "park", "--channel", channel.toString(),
            "--dwell-ms", dwellMs.toString()), listener())
    }

    fun stopDetect() {
        _core.update { it.copy(stopping = true) }
        viewModelScope.launch(Dispatchers.IO) { bridge.signalStop() }
    }

    fun setFilter(f: com.cypher.nexflock.ui.state.DetectionFilter) {
        _core.update { it.copy(filter = f) }
    }

    fun setDestination(d: com.cypher.nexflock.ui.state.Destination) {
        _core.update { it.copy(destination = d) }
    }

    fun dismissError() = _core.update { it.copy(lastError = null) }

    // --- listener wiring --------------------------------------------------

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
                else -> _core.update { reduceUi(it, event) }
            }
        }
        override fun onFinished(exitCode: Int) {
            _core.update { it.copy(busy = false, stopping = false, running = false) }
        }
    }

    /** Geotag a wifi_hit from the backend and fold it in via upsertDetection.
     *  Also writes the app-variant feed record (sighting + alert + timeline)
     *  so nexbase's next index picks it up. */
    private fun onWifiHit(p: JSONObject) {
        val fix = _core.value.gps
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
            firstSeenMs = System.currentTimeMillis(),
            lastSeenMs = System.currentTimeMillis(),
            lat = fix?.lat, lon = fix?.lon, accuracy = fix?.accuracy,
        )
        _core.update { upsertDetection(it, det) }
        // Best-effort per-hit feed write. Runs off the main thread.
        viewModelScope.launch(Dispatchers.IO) { feedWriter.appendDetection(det) }
    }

    override fun onCleared() {
        super.onCleared()
        indexer.shutdown()
    }
}

private inline fun <T> MutableStateFlow<T>.update(block: (T) -> T) {
    value = block(value)
}
