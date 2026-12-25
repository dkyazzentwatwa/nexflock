package com.cypher.nexflock

import android.app.Application
import android.bluetooth.le.ScanResult
import android.net.wifi.ScanResult as WifiResult
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.cypher.nexflock.ui.state.AppMode
import com.cypher.nexflock.ui.state.ROOT_HELP
import com.cypher.nexflock.ui.state.preflightFinished
import com.cypher.nexflock.ui.state.Detection
import com.cypher.nexflock.ui.state.GpsFix
import com.cypher.nexflock.ui.state.ExportResult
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
import java.io.File
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Owns a scan session: Bluetooth, GPS, compass, and Wi-Fi from one of two
 * places. STANDARD uses Android's network scan and never touches `su`;
 * ROOTED runs the NetHunter monitor-mode backend and feeds nexbase.
 */
class NexflockViewModel(app: Application) : AndroidViewModel(app) {
    private val bridge = NexflockBridge()
    // Resolved the same way as the backend so both write one feed file. It
    // runs `su`, so only Rooted mode may touch it, and only off the main thread.
    private val feedWriter by lazy { NexbaseFeedWriter(PhoneId.resolve(app)) }
    private val feedThrottle = FeedThrottle()
    private val indexer = NexbaseIndexer(scope = viewModelScope)
    private val store = SessionStore(app)

    // BLE + GPS pipelines: created eagerly, started when a session begins.
    val catalog: Catalog by lazy {
        Catalog.fromStream(app.assets.open("catalog.json"))
    }
    private val gpsPipeline = GpsPipeline(app, ::onLocation)
    private val blePipeline = BlePipeline(app, ::onBleScanResult)
    private val wifiPipeline = WifiScanPipeline(app, ::onWifiResult)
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
            mode = if (prefs.getString("mode", null) == AppMode.ROOTED.name)
                AppMode.ROOTED else AppMode.STANDARD,
            rootAvailable = RootCheck.hasSu(),
            showIntro = !prefs.getBoolean("introSeen", false),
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

    private var sessionStartMs: Long = 0L
    private val sessionOpen = AtomicBoolean(false)     // running and not yet saved
    private var ticker: Job? = null

    private val rooted get() = _core.value.mode == AppMode.ROOTED

    // --- settings ----------------------------------------------------------

    fun setMode(mode: AppMode) {
        if (_core.value.running || _core.value.stopping) return
        prefs.edit().putString("mode", mode.name).apply()
        _core.update { it.copy(mode = mode, checks = emptyList(), preflightOk = null) }
    }

    fun finishIntro(mode: AppMode) {
        setMode(mode)
        prefs.edit().putBoolean("introSeen", true).apply()
        _core.update { it.copy(showIntro = false) }
    }

    // --- lifecycle actions -------------------------------------------------

    fun runPreflight() {
        _core.update { it.copy(busy = true, lastError = null,
            preflightOk = null, checks = emptyList()) }
        bridge.runJson(BackendCommand.json("preflight"), object : NexflockBridge.Listener {
            override fun onEvent(event: BackendEvent) = _core.update { reduceUi(it, event) }
            override fun onFinished(exitCode: Int) =
                _core.update { preflightFinished(it).copy(busy = false) }
        })
    }

    fun startDetect(dwellMs: Int = 400) {
        val before = _core.value
        if (before.running || before.stopping) return
        sessionStartMs = System.currentTimeMillis()
        sessionOpen.set(true)
        alerted.clear()
        trackers.clear()
        feedThrottle.clear()
        _core.update { it.copy(
            running = true, elapsed = 0, pcap = null, lastError = null, wifiNote = null,
            statusLine = "Listening…", viewingSession = null,
            detections = emptyList(), unknowns = emptyList(),
            track = emptyList(), hits = 0, apsSeen = 0, following = emptySet(),
        ) }

        val problems = buildList {
            if (!gpsPipeline.start()) add("Allow location so the radar can place targets.")
            if (!blePipeline.start()) add("Turn on Bluetooth and allow Nearby devices.")
        }
        if (problems.isNotEmpty()) {
            _core.update { it.copy(lastError = problems.joinToString(" ")) }
        }
        compass.start()
        ticker?.cancel()
        ticker = viewModelScope.launch {
            while (true) {
                delay(1000)
                val elapsed = ((System.currentTimeMillis() - sessionStartMs) / 1000).toInt()
                _core.update { it.copy(elapsed = elapsed) }
            }
        }

        if (before.mode == AppMode.ROOTED) {
            val park = before.parkChannel
            val args = if (park != null) {
                arrayOf("park", "--channel", park.toString(), "--dwell-ms", dwellMs.toString())
            } else {
                arrayOf("detect", "--channels", "1", "6", "11", "--dwell-ms", dwellMs.toString())
            }
            bridge.runJson(BackendCommand.json(*args), listener(sessionStartMs))
        } else {
            val note = wifiPipeline.start()
            _core.update { it.copy(wifiNote = note) }
        }
    }

    fun stopDetect() {
        stopHoming()
        if (rooted) {
            // Sensors stay on until Wi-Fi is restored; see restore_complete.
            _core.update { it.copy(stopping = true) }
            viewModelScope.launch(Dispatchers.IO) { bridge.signalStop() }
        } else {
            saveSession(pcap = null)
            stopSensors()
            _core.update { it.copy(
                running = false, statusLine = "Stopped · ${it.detections.size} found") }
        }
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
        if (_core.value.running || _core.value.stopping) {
            _core.update { it.copy(lastError = "Stop scanning to open a past run.",
                destination = com.cypher.nexflock.ui.state.Destination.RADAR, morePage = null) }
            return
        }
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

    // Exports always land in app storage so they can be shared; Rooted mode
    // also copies them to /sdcard/nexflock/exports/ for adb and nexbase.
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
            _core.update { it.copy(lastExport = ExportResult(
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
        // Kicks a fresh index run without waiting on the debounce.
        if (rooted) indexer.flushNow()
    }

    private fun exportText(ext: String, build: () -> String) {
        viewModelScope.launch(Dispatchers.IO) {
            val name = "nexflock-${System.currentTimeMillis()}"
            val result = try {
                val content = build()
                val dir = File(getApplication<Application>().filesDir, "exports")
                    .apply { mkdirs() }
                val file = File(dir, "$name.$ext").apply { writeText(content) }
                if (rooted) {
                    ExportWriter.writeText(name, ext, content).copy(sharePath = file.path)
                } else {
                    ExportResult(ok = true, path = file.name, bytes = file.length(),
                        sharePath = file.path)
                }
            } catch (e: IOException) {
                ExportResult(ok = false, path = "", bytes = 0, message = e.message ?: "write failed")
            }
            _core.update { it.copy(lastExport = result) }
        }
    }

    /** Saves the session once, whichever way it ends. */
    private fun saveSession(pcap: String?) {
        if (!sessionOpen.compareAndSet(true, false)) return
        val s = _core.value
        if (s.detections.isEmpty() && s.unknowns.isEmpty() && s.track.isEmpty()) {
            return   // don't clutter history with empty sessions
        }
        val saved = SavedSession(
            id = sessionStartMs,
            startedAt = sessionStartMs,
            endedAt = System.currentTimeMillis(),
            catalogVersion = s.catalogVersion.ifEmpty { catalog.version },
            catalogHash = s.catalogHash.ifEmpty { catalog.hash },
            channels = if (s.mode == AppMode.ROOTED) s.channels else emptyList(),
            parkChannel = if (s.mode == AppMode.ROOTED) s.parkChannel else null,
            pcap = pcap,
            detections = s.detections, unknowns = s.unknowns, track = s.track,
        )
        // A plain thread, so the write survives onCleared().
        Thread {
            val updated = store.add(saved)
            _core.update { it.copy(savedSessions = updated) }
        }.start()
    }

    private fun JSONObject.optStringOrNull(key: String): String? {
        if (!has(key) || isNull(key)) return null
        val v = optString(key, "")
        return v.ifEmpty { null }
    }

    private fun stopSensors() {
        stopHoming()
        ticker?.cancel()
        ticker = null
        wifiPipeline.stop()
        compass.stop()
        blePipeline.stop()
        gpsPipeline.stop()
    }

    // --- backend NDJSON listener -----------------------------------------

    /** [session] guards against a finished backend thread ending a newer scan. */
    private fun listener(session: Long) = object : NexflockBridge.Listener {
        override fun onEvent(event: BackendEvent) {
            if (session != sessionStartMs) return
            // Backend NEVER emits park_* events — `park` delegates to detect(),
            // which always emits detect_*. Park mode is signalled purely by
            // state.parkChannel being non-null.
            when (event.name) {
                "wifi_hit" -> onWifiHit(event.payload)
                "wifi_seen" -> onWifiSeen(event.payload)
                "detect_tick" -> {
                    _core.update { reduceUi(it, event) }
                    indexer.tickLive()
                }
                "detect_complete" -> {
                    // Still busy until Wi-Fi is back, so Start stays disabled.
                    _core.update { reduceUi(it, event).copy(stopping = true) }
                    indexer.flushNow()   // one final sync of this session's hits
                    saveSession(event.payload.optStringOrNull("pcap"))
                }
                "restore_complete" -> {
                    _core.update { reduceUi(it, event) }
                    viewModelScope.launch {
                        stopSensors()
                        // Magisk can keep the su pipe open after the chrooted
                        // child exits; destroying the wrapper unwedges the reader.
                        launch(Dispatchers.IO) { bridge.stop() }
                    }
                }
                else -> _core.update { reduceUi(it, event) }
            }
        }
        override fun onFinished(exitCode: Int) {
            viewModelScope.launch {
                if (session != sessionStartMs) return@launch
                val unexpected = sessionOpen.get() && !_core.value.stopping
                saveSession(pcap = null)
                stopSensors()
                _core.update { it.copy(
                    busy = false, stopping = false, running = false,
                    lastError = if (unexpected) it.lastError
                        ?: ROOT_HELP
                    else it.lastError) }
            }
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
        feed(det)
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

    // --- Android Wi-Fi scan (Standard mode) ---------------------------------

    @Suppress("DEPRECATION")
    private fun onWifiResult(result: WifiResult, vendorIes: List<String>) {
        val det = WifiScan.detect(catalog, result.BSSID, result.SSID, result.level,
            result.frequency, vendorIes, System.currentTimeMillis(), _core.value.gps)
        if (det != null) {
            addDetection(det)
            return
        }
        _core.value.detections.firstOrNull {
            it.protocol.startsWith("wifi") && it.mac.equals(result.BSSID, ignoreCase = true)
        }?.let { refresh(it, result.level) }
    }

    /** A known target was heard again without matching anything new. */
    private fun refresh(known: Detection, rssi: Int) {
        val fix = _core.value.gps
        addDetection(known.copy(
            rssi = rssi, lastRssi = rssi, lastSeenMs = System.currentTimeMillis(),
            lat = fix?.lat, lon = fix?.lon, accuracy = fix?.accuracy))
    }

    private fun feed(det: Detection) {
        if (!rooted || !feedThrottle.shouldWrite(det.key, det.confidence, det.lastSeenMs)) return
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
                feed(classified.detection)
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
                    refresh(known, result.rssi)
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
        if (rooted && (s.running || s.stopping)) {
            Thread { bridge.signalStop() }.apply { isDaemon = true }.start()
        }
        // Backstop: destroy the outer su wrapper in case signalStop can't reach
        // the chrooted child (e.g. the su process itself is wedged).
        Thread { bridge.stop() }.apply { isDaemon = true }.start()
        saveSession(pcap = null)
        stopSensors()
        alerter.release()
        indexer.shutdown()
    }
}
