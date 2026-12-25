package com.cypher.nexflock

import android.app.Application
import android.bluetooth.le.ScanResult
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
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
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
    // Resolve the per-device phone_id the same way the backend does — otherwise
    // app writes (BLE + geotagged alerts) land in a different feed file than
    // backend writes (Wi-Fi hits), splitting one device across two nexbase
    // identities. See PhoneId.kt for the resolution order.
    private val feedWriter = NexbaseFeedWriter(PhoneId.resolve(app))
    private val indexer = NexbaseIndexer(scope = viewModelScope)
    private val store = SessionStore(app)

    // BLE + GPS pipelines: created eagerly, started when a session begins.
    val catalog: Catalog by lazy {
        Catalog.fromStream(app.assets.open("catalog.json"))
    }
    private val gpsPipeline = GpsPipeline(app, ::onLocation)
    private val blePipeline = BlePipeline(app, ::onBleScanResult)
    private val compass = CompassPipeline(app, { _core.value.gps }) { degrees ->
        _core.update { it.copy(heading = degrees) }
    }
    private val alerter = Alerter(app)
    private val trackers = TrackerWatch()
    private val alerted: MutableSet<String> =
        java.util.Collections.synchronizedSet(HashSet<String>())
    private val prefs = app.getSharedPreferences("settings", android.content.Context.MODE_PRIVATE)
    private var homing: Job? = null

    // Start with an empty session list; load() is disk I/O (matches the
    // export pattern that already uses Dispatchers.IO). Sessions land in the
    // UI as soon as the load coroutine below completes — usually within a
    // frame on a warm store.
    private val _core = MutableStateFlow(
        UiState(
            catalogVersion = catalog.version, catalogHash = catalog.hash,
            muted = prefs.getBoolean("muted", false),
            northUp = prefs.getBoolean("northUp", false),
        ))
    val uiState: StateFlow<UiState> =
        combine(_core, indexer.state) { s, sync -> s.copy(nexbase = sync) }
            .stateIn(viewModelScope, SharingStarted.Eagerly, _core.value)

    init {
        viewModelScope.launch(Dispatchers.IO) {
            val loaded = store.load()
            _core.update { it.copy(savedSessions = loaded) }
        }
    }

    private var stream: Thread? = null
    private var sessionStartMs: Long = 0L

    // --- lifecycle actions ------------------------------------------------

    fun runPreflight() {
        _core.update { it.copy(busy = true, lastError = null) }
        bridge.runJson(BackendCommand.json("preflight"), listener())
    }

    fun startDetect(dwellMs: Int = 400) {
        sessionStartMs = System.currentTimeMillis()
        val park = _core.value.parkChannel
        _core.update { it.copy(
            busy = true, lastError = null, viewingSession = null,
            detections = emptyList(), unknowns = emptyList(),
            track = emptyList(), hits = 0, apsSeen = 0,
            following = emptySet(),
        ) }
        alerted.clear()
        trackers.clear()
        startSensors()
        val args = if (park != null) {
            listOf("park", "--channel", park.toString(), "--dwell-ms", dwellMs.toString())
        } else {
            listOf("detect", "--channels", "1", "6", "11", "--dwell-ms", dwellMs.toString())
        }
        stream = bridge.runJson(
            BackendCommand.json(args.first(), *args.drop(1).toTypedArray()), listener())
    }

    fun stopDetect() {
        stopHoming()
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
        _core.update { it.copy(destination = d, morePage = null) }
    }
    fun openMorePage(page: com.cypher.nexflock.ui.state.MorePage?) {
        _core.update { it.copy(morePage = page) }
    }
    /** null = hop 1/6/11, otherwise stay on one channel (Rooted mode). */
    fun setParkChannel(channel: Int?) = _core.update { it.copy(parkChannel = channel) }
    // --- sound and homing --------------------------------------------------

    fun toggleMute() {
        val muted = !_core.value.muted
        prefs.edit().putBoolean("muted", muted).apply()
        _core.update { it.copy(muted = muted) }
    }

    fun toggleNorthUp() {
        val northUp = !_core.value.northUp
        prefs.edit().putBoolean("northUp", northUp).apply()
        _core.update { it.copy(northUp = northUp) }
    }

    /** Beep faster as the chosen target gets louder. */
    fun homeIn(key: String) {
        stopHoming()
        _core.update { it.copy(
            homingKey = key, homingLost = false, selectedDetection = null,
            destination = com.cypher.nexflock.ui.state.Destination.RADAR, morePage = null) }
        homing = viewModelScope.launch {
            while (true) {
                val state = _core.value
                val target = state.detections.firstOrNull { it.key == key } ?: break
                if (AlertLogic.isLost(target, System.currentTimeMillis(), state.mode)) {
                    if (!state.homingLost) {
                        _core.update { it.copy(homingLost = true) }
                        alerter.lost(state.muted)
                    }
                    delay(500)
                } else {
                    if (state.homingLost) _core.update { it.copy(homingLost = false) }
                    alerter.tick(state.muted)
                    delay(AlertLogic.beepIntervalMs(target.lastRssi))
                }
            }
        }
    }

    fun stopHoming() {
        homing?.cancel()
        homing = null
        _core.update { it.copy(homingKey = null, homingLost = false) }
    }

    /** Fold a sighting in, then decide whether it deserves a chirp. */
    private fun addDetection(det: Detection) {
        _core.update { upsertDetection(it, det) }
        val merged = _core.value.detections.firstOrNull { it.key == det.key } ?: return
        val following = merged.category == "tracker" &&
            trackers.observe(merged.mac.lowercase(), det.lastSeenMs, _core.value.gps)
        if (following) _core.update { it.copy(following = it.following + merged.key) }
        if (AlertLogic.shouldChirp(merged, alerted, following) && alerted.add(merged.key)) {
            alerter.chirp(merged.category, _core.value.muted)
        }
    }

    fun dismissError() = _core.update { it.copy(lastError = null) }
    fun openDetail(det: com.cypher.nexflock.ui.state.Detection) {
        _core.update { it.copy(selectedDetection = det) }
    }
    fun closeDetail() = _core.update { it.copy(selectedDetection = null) }
    fun viewSession(session: SavedSession) {
        // Show a past session's detections in the Feed/Map screens by
        // dropping them into state.detections + track under a viewingSession
        // flag. Overrides the live-session data until the user closes it.
        _core.update { it.copy(
            viewingSession = session,
            detections = session.detections,
            unknowns = session.unknowns,
            track = session.track,
        ) }
    }
    fun closeSession() {
        // Clear the viewed session and restore live state (empty until the
        // next scan). Kept simple — power users can re-open from Runs.
        _core.update { it.copy(
            viewingSession = null,
            detections = emptyList(), unknowns = emptyList(),
            track = emptyList(),
        ) }
    }
    fun deleteSession(id: Long) {
        // Optimistic-update first (main-thread cheap) then persist off-main;
        // matches the export pattern. Prevents an ANR on a store with many
        // saved runs.
        _core.update { it.copy(
            savedSessions = it.savedSessions.filter { s -> s.id != id }) }
        viewModelScope.launch(Dispatchers.IO) { store.delete(id) }
    }
    fun dismissExport() = _core.update { it.copy(lastExport = null) }

    // Exports — write to /sdcard/nexflock/exports/ via su (Nexus 5's
    // WRITE_EXTERNAL_STORAGE doesn't grant sdcard_rw gid, so app-side
    // FileWriter fails EACCES on this ROM).
    fun exportKml() = exportText("kml") {
        com.cypher.nexflock.ui.state.kml(
            _core.value.detections, _core.value.track) }
    fun exportGpx() = exportText("gpx") {
        com.cypher.nexflock.ui.state.gpx(
            _core.value.detections, _core.value.track) }
    fun exportJsonl() = exportText("jsonl") {
        com.cypher.nexflock.ui.state.detectionsJsonl(_core.value.detections) }
    fun exportCsv() = exportText("csv") {
        com.cypher.nexflock.ui.state.wigleCsv(_core.value.detections) }

    fun exportPcap() {
        val src = _core.value.pcap ?: _core.value.viewingSession?.pcap
            ?: _core.value.savedSessions.firstOrNull()?.pcap
        if (src == null) {
            _core.update { it.copy(lastExport = com.cypher.nexflock.ui.state.ExportResult(
                ok = false, path = "", bytes = 0,
                message = "no pcap in the current session yet")) }
            return
        }
        viewModelScope.launch(Dispatchers.IO) {
            val ts = System.currentTimeMillis()
            val result = ExportWriter.copyFromChroot(src, "nexflock-$ts", "pcap")
            _core.update { it.copy(lastExport = result) }
        }
    }

    fun resyncToNexbase() {
        // "Re-sync to nexbase" — kicks a fresh index run without waiting on
        // the debounce. Useful after a headless adb session or when the
        // debounce hasn't fired yet.
        indexer.flushNow()
    }

    private fun exportText(ext: String, build: () -> String) {
        viewModelScope.launch(Dispatchers.IO) {
            val ts = System.currentTimeMillis()
            val result = ExportWriter.writeText("nexflock-$ts", ext, build())
            _core.update { it.copy(lastExport = result) }
        }
    }

    private fun saveCurrentSession(completeEvent: JSONObject) {
        val s = _core.value
        if (s.detections.isEmpty() && s.unknowns.isEmpty() && s.track.isEmpty()) {
            return   // don't clutter history with empty sessions
        }
        val saved = SavedSession(
            id = if (sessionStartMs > 0) sessionStartMs else System.currentTimeMillis(),
            startedAt = if (sessionStartMs > 0) sessionStartMs else System.currentTimeMillis(),
            endedAt = System.currentTimeMillis(),
            catalogVersion = s.catalogVersion.ifEmpty { catalog.version },
            catalogHash = s.catalogHash.ifEmpty { catalog.hash },
            channels = s.channels, parkChannel = s.parkChannel,
            pcap = completeEvent.optStringOrNull("pcap"),
            detections = s.detections, unknowns = s.unknowns, track = s.track,
        )
        // store.add does load+save (file I/O); dispatch off the bridge reader
        // thread to keep the event loop responsive.
        viewModelScope.launch(Dispatchers.IO) {
            val updated = store.add(saved)
            _core.update { it.copy(savedSessions = updated) }
        }
    }

    private fun JSONObject.optStringOrNull(key: String): String? {
        if (!has(key) || isNull(key)) return null
        val v = optString(key, "")
        return v.ifEmpty { null }
    }

    private fun startSensors() {
        gpsPipeline.start()
        blePipeline.start()
        compass.start()
    }

    private fun stopSensors() {
        stopHoming()
        compass.stop()
        blePipeline.stop()
        gpsPipeline.stop()
    }

    // --- backend NDJSON listener -----------------------------------------

    private fun listener() = object : NexflockBridge.Listener {
        override fun onEvent(event: BackendEvent) {
            // Backend NEVER emits park_* events — `park` delegates to detect(),
            // which always emits detect_*. Park mode is signalled purely by
            // state.parkChannel being non-null (set by startPark).
            when (event.name) {
                "wifi_hit" -> onWifiHit(event.payload)
                "wifi_seen" -> onWifiSeen(event.payload)
                "detect_tick" -> {
                    _core.update { reduceUi(it, event) }
                    indexer.tickLive()
                }
                "detect_complete" -> {
                    _core.update { reduceUi(it, event) }
                    indexer.flushNow()   // one final sync of this session's hits
                    saveCurrentSession(event.payload)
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
        val remote = RemoteId.fromWifiVendorIe(p.optString("vendor_ie"))
        val det = Detection(
            mac = p.optString("mac"),
            protocol = "wifi_2_4ghz",
            category = p.optString("category", "camera"),
            family = p.optString("family"),
            label = p.optString("label"),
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
            droneId = remote?.id,
            droneLat = remote?.lat, droneLon = remote?.lon,
            operatorLat = remote?.operatorLat, operatorLon = remote?.operatorLon,
            firstSeenMs = now,
            lastSeenMs = now,
            lat = fix?.lat, lon = fix?.lon, accuracy = fix?.accuracy,
        )
        addDetection(det)
        viewModelScope.launch(Dispatchers.IO) { feedWriter.appendDetection(det) }
    }

    /** A device already found was heard again: refresh its signal and, for
     *  drones, the position it reports. */
    private fun onWifiSeen(p: JSONObject) {
        val mac = p.optString("mac")
        val family = p.optString("family")
        val known = _core.value.detections.firstOrNull {
            it.protocol.startsWith("wifi") && it.family == family &&
                it.mac.equals(mac, ignoreCase = true)
        } ?: return
        val remote = RemoteId.fromWifiVendorIe(p.optString("vendor_ie"))
        val fix = _core.value.gps
        val rssi = p.optInt("rssi", known.lastRssi)
        addDetection(known.copy(
            rssi = rssi, lastRssi = rssi, lastSeenMs = System.currentTimeMillis(),
            lat = fix?.lat, lon = fix?.lon, accuracy = fix?.accuracy,
            droneLat = remote?.lat, droneLon = remote?.lon,
            operatorLat = remote?.operatorLat, operatorLon = remote?.operatorLon,
        ))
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
        val record = result.scanRecord
        val classified = BleScoring.classify(
            catalog = catalog,
            address = address,
            name = record?.deviceName,
            serviceUuids = record?.serviceUuids?.map { it.uuid.toString() } ?: emptyList(),
            serviceData = record?.serviceData?.map { (uuid, data) ->
                uuid.uuid.toString() to (data?.toHex() ?: "")
            } ?: emptyList(),
            mfg = record?.manufacturerSpecificData?.let { sparse ->
                (0 until sparse.size()).map { sparse.keyAt(it) to sparse.valueAt(it).toHex() }
            } ?: emptyList(),
            rssi = result.rssi,
            nowMs = System.currentTimeMillis(),
            fix = _core.value.gps,
        )
        when (classified) {
            is BleScoring.Classified.Hit -> {
                addDetection(classified.detection)
                viewModelScope.launch(Dispatchers.IO) {
                    feedWriter.appendDetection(classified.detection)
                }
            }
            is BleScoring.Classified.Miss -> {
                // A found device's other adverts may match nothing on their
                // own; they still tell us how close it is.
                val known = _core.value.detections.firstOrNull {
                    it.protocol == "bluetooth_le" && it.mac.equals(address, ignoreCase = true)
                }
                if (known == null) {
                    _core.update { upsertUnknown(it, classified.unknown) }
                } else {
                    val fix = _core.value.gps
                    addDetection(known.copy(
                        rssi = result.rssi, lastRssi = result.rssi,
                        lastSeenMs = System.currentTimeMillis(),
                        lat = fix?.lat, lon = fix?.lon, accuracy = fix?.accuracy))
                }
            }
        }
    }

    private fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it.toInt() and 0xff) }

    override fun onCleared() {
        super.onCleared()
        // If a monitor-mode session is still live when the Activity is finishing,
        // signal the chrooted backend to stop cleanly so Wi-Fi restore runs.
        // viewModelScope is cancelled around onCleared(), so run these blocking
        // calls on plain worker threads — mirrors nexlens's teardown.
        val s = _core.value
        if (s.running || s.stopping) {
            Thread { bridge.signalStop() }.apply { isDaemon = true }.start()
        }
        // Backstop: destroy the outer su wrapper in case signalStop can't reach
        // the chrooted child (e.g. the su process itself is wedged).
        Thread { bridge.stop() }.apply { isDaemon = true }.start()
        stopSensors()
        alerter.release()
        indexer.shutdown()
    }
}
