package com.cypher.nexflock.ui.state

import com.cypher.nexflock.BackendEvent
import com.cypher.nexflock.RadarGeometry
import org.json.JSONObject

// --- destinations, enums, sub-records ---------------------------------------

enum class Destination { RADAR, FEED, LEARN, MORE }

/** Screens reached from the More tab. */
enum class MorePage { RUNS, EXPORT, SETTINGS, SIGNATURES }

/** STANDARD works on any Android phone; ROOTED adds monitor-mode Wi-Fi. */
enum class AppMode { STANDARD, ROOTED }

enum class DetectionFilter { All, Police, Cameras, Drones, Trackers, Glasses }

data class DeviceCheck(val name: String, val ok: Boolean, val detail: String = "")

const val ROOT_HELP = "Root access was refused or is missing. In Magisk, open Superuser " +
    "and turn on nexflock, or switch to Standard in Settings."

/** A preflight that ends without reporting never started: su said no. */
fun preflightFinished(state: UiState): UiState =
    if (state.preflightOk != null) state
    else state.copy(preflightOk = false,
        checks = listOf(DeviceCheck("root access", false, ROOT_HELP)))

/** What the Wi-Fi backend sends when a capture carries no signal strength. */
const val NO_SIGNAL = -100

val Detection.hasSignal: Boolean
    get() = !(protocol.contains("wifi") && lastRssi == NO_SIGNAL)

/** Wi-Fi can be fully back with no network in range to join. */
private fun restoreStatus(p: JSONObject): String {
    if (p.optBoolean("connected", false)) return "Wi-Fi restored"
    val states = p.optJSONArray("states")
    val done = (0 until (states?.length() ?: 0)).map { states!!.optString(it) }
    return if (done.containsAll(listOf("monitor_disabled", "interface_up", "supplicant_restarted")))
        "Wi-Fi is back on, not connected to a network"
    else "Restore incomplete — toggle Wi-Fi in Quick Settings"
}

data class GpsFix(
    val lat: Double, val lon: Double, val accuracy: Float, val time: Long,
    val course: Float? = null,   // direction of travel, when moving
)

/**
 * One unified scored detection (Wi-Fi or BLE). Mirrors flock-cube's Detection
 * record (src/models.h:21-44) with the fields that survive the C++→Kotlin
 * port. Keyed by (mac.lowercase(), protocol, family) for upsert.
 */
data class Detection(
    val mac: String,
    val protocol: String,                   // "wifi_2_4ghz" | "bluetooth_le"
    val family: String,                     // "flock" | "raven" | "axon" | "public-safety" | ""
    val method: String,                     // "+"-joined
    val signatureIds: String,               // "+"-joined
    val ssid: String = "",
    val name: String = "",                  // BLE advertised name
    val manufacturer: String = "",
    val serviceUuids: String = "",
    val evidence: String = "candidate",     // "candidate" | "medium" | "high"
    val confidenceLabel: String = "LOW",    // "LOW" | "MEDIUM" | "HIGH" | "CERTAIN"
    val rssi: Int = -127,
    val channel: Int = 0,
    val frequency: Int = 0,
    val confidence: Int = 0,
    val hits: Int = 1,
    val candidate: Boolean = true,
    val firstSeenMs: Long = 0,
    val lastSeenMs: Long = 0,
    val lat: Double? = null,
    val lon: Double? = null,
    val accuracy: Float? = null,
    val category: String = "camera",        // police | camera | drone | tracker | glasses
    val label: String = "",                 // plain-language name from the rule
    val lastRssi: Int = rssi,               // newest reading; rssi keeps the loudest
    val droneId: String? = null,            // Remote ID, as the drone reports it
    val droneLat: Double? = null,
    val droneLon: Double? = null,
    val operatorLat: Double? = null,
    val operatorLon: Double? = null,
) {
    /** Word shown to people instead of a number. */
    val strength: String get() = when (evidence) {
        "high" -> "Strong"
        "medium" -> "Likely"
        else -> "Possible"
    }
    /** Identity used for upsert, alerts and homing. */
    val key: String get() = "${mac.lowercase()}|$protocol|$family"
    val located: Boolean get() = lat != null && lon != null
    val oui: String get() = if (mac.length >= 8) mac.substring(0, 8) else ""
}

/** One BLE advert that matched no signature (bounded LRU per flock-cube). */
data class Unknown(
    val address: String,
    val rssi: Int,
    val name: String = "",
    val manufacturer: String = "",
    val serviceUuids: String = "",
    val lastSeenMs: Long,
)

/** Nexbase sync status pill on Live/Sessions. */
sealed interface NexbaseSyncState {
    data object Idle : NexbaseSyncState
    data object Running : NexbaseSyncState
    data class OkAt(val time: Long, val networks: Int, val alerts: Int) : NexbaseSyncState
    data class Failed(val message: String) : NexbaseSyncState
}

/** Result of the last export attempt — surfaced on ExportScreen as a
 *  short status line so the user knows where the file landed (or why it
 *  didn't). */
data class ExportResult(val ok: Boolean, val path: String, val bytes: Long,
                         val message: String = "",
                         val sharePath: String? = null)     // app-storage copy

// --- top-level state --------------------------------------------------------

data class UiState(
    val busy: Boolean = false,
    val statusLine: String = "Ready when you are",
    val checks: List<DeviceCheck> = emptyList(),
    val preflightOk: Boolean? = null,
    val running: Boolean = false,
    val stopping: Boolean = false,
    val elapsed: Int = 0,
    val channel: Int = 0,
    val apsSeen: Int = 0,
    val hits: Int = 0,
    val pcapBytes: Long = 0L,
    val pcap: String? = null,
    val catalogVersion: String = "",
    val catalogHash: String = "",
    val channels: List<Int> = listOf(1, 6, 11),
    val parkChannel: Int? = null,           // null = hop; else park single channel
    val gps: GpsFix? = null,
    val track: List<GpsFix> = emptyList(),
    val detections: List<Detection> = emptyList(),
    val unknowns: List<Unknown> = emptyList(),
    val filter: DetectionFilter = DetectionFilter.All,
    val log: List<String> = emptyList(),
    val lastError: String? = null,
    val destination: Destination = Destination.RADAR,
    val morePage: MorePage? = null,
    val mode: AppMode = AppMode.STANDARD,
    val rootAvailable: Boolean = false,
    val showIntro: Boolean = false,
    val muted: Boolean = false,
    val northUp: Boolean = false,
    val heading: Float? = null,                        // compass, degrees
    val homingKey: String? = null,                     // Detection.key being homed in on
    val homingLost: Boolean = false,
    val following: Set<String> = emptySet(),           // tracker keys moving with you
    val wifiNote: String? = null,                      // Standard-mode Wi-Fi limits
    val nexbase: NexbaseSyncState = NexbaseSyncState.Idle,
    // Phase 6 additions
    val savedSessions: List<com.cypher.nexflock.SavedSession> = emptyList(),
    val selectedDetection: Detection? = null,          // detail overlay
    val viewingSession: com.cypher.nexflock.SavedSession? = null,
    val lastExport: ExportResult? = null,              // toast-style status
) {
    val locatedCount: Int get() = detections.count { it.located }
    val confirmedCount: Int get() = detections.count { !it.candidate }
    val candidateCount: Int get() = detections.count { it.candidate }
}

// --- upsert (called from the ViewModel after geotag; kept pure so tests can drive it)

/** Caps and eviction thresholds — mirror of flock-cube's kMaxDetections /
 *  kMaxUnknowns (src/detector.cpp constants). */
const val MAX_DETECTIONS = 96
const val MAX_UNKNOWNS = 24
const val MAX_TRACK = 10_000
private const val LOG_CAP = 250

/**
 * Detection upsert with the flock-cube dedup rule (models.cpp / detector.cpp:
 * key on (mac.lowercase(), protocol, family); confidence is monotonic max,
 * hits increments, lastSeenMs advances). LRU eviction on lastSeenMs when the
 * list would exceed [MAX_DETECTIONS].
 */
fun upsertDetection(state: UiState, det: Detection): UiState {
    val key = Triple(det.mac.lowercase(), det.protocol, det.family)
    val existing = state.detections.indexOfFirst {
        Triple(it.mac.lowercase(), it.protocol, it.family) == key
    }
    val merged = if (existing >= 0) {
        val prev = state.detections[existing]
        prev.copy(
            confidence = maxOf(prev.confidence, det.confidence),
            hits = prev.hits + 1,
            lastSeenMs = det.lastSeenMs,
            rssi = if (det.rssi > prev.rssi) det.rssi else prev.rssi,
            // Take the strongest-signal location if the new sighting had one.
            lat = if (det.lat != null && (prev.lat == null || det.rssi > prev.rssi)) det.lat else prev.lat,
            lon = if (det.lon != null && (prev.lat == null || det.rssi > prev.rssi)) det.lon else prev.lon,
            accuracy = if (det.accuracy != null && (prev.lat == null || det.rssi > prev.rssi)) det.accuracy else prev.accuracy,
            // Confirmations stick (candidate=false wins over candidate=true when
            // the strongest signal seen ever was a confirmed match).
            candidate = prev.candidate && det.candidate,
            evidence = if (evidenceRank(det.evidence) > evidenceRank(prev.evidence)) det.evidence else prev.evidence,
            confidenceLabel = confidenceName(maxOf(prev.confidence, det.confidence)),
            // Merge method and signature_ids uniquely.
            method = mergeTokens(prev.method, det.method),
            signatureIds = mergeTokens(prev.signatureIds, det.signatureIds),
            lastRssi = det.lastRssi,
            label = if (evidenceRank(det.evidence) > evidenceRank(prev.evidence)) det.label else prev.label,
            ssid = det.ssid.ifEmpty { prev.ssid },
            name = det.name.ifEmpty { prev.name },
            // Remote ID arrives a few fields at a time; newest non-null wins.
            droneId = det.droneId ?: prev.droneId,
            droneLat = det.droneLat ?: prev.droneLat,
            droneLon = det.droneLon ?: prev.droneLon,
            operatorLat = det.operatorLat ?: prev.operatorLat,
            operatorLon = det.operatorLon ?: prev.operatorLon,
        )
    } else {
        det.copy(
            firstSeenMs = if (det.firstSeenMs > 0) det.firstSeenMs else det.lastSeenMs,
            confidenceLabel = confidenceName(det.confidence),
        )
    }
    val without = if (existing >= 0)
        state.detections.toMutableList().also { it.removeAt(existing) }
    else state.detections.toMutableList()
    without.add(merged)
    val capped = if (without.size > MAX_DETECTIONS)
        without.sortedByDescending { it.lastSeenMs }.take(MAX_DETECTIONS)
    else without
    return state.copy(detections = capped, hits = capped.size)
}

/** BLE unknown queue upsert with LRU eviction at [MAX_UNKNOWNS]. */
fun upsertUnknown(state: UiState, unk: Unknown): UiState {
    val existing = state.unknowns.indexOfFirst {
        it.address.equals(unk.address, ignoreCase = true)
    }
    val list = state.unknowns.toMutableList()
    if (existing >= 0) list.removeAt(existing)
    list.add(unk)
    val capped = if (list.size > MAX_UNKNOWNS)
        list.sortedByDescending { it.lastSeenMs }.take(MAX_UNKNOWNS)
    else list
    return state.copy(unknowns = capped)
}

private fun evidenceRank(tier: String): Int = when (tier) {
    "high" -> 3
    "medium" -> 2
    "candidate" -> 1
    else -> 0
}

/** Ports flock-cube/src/models.cpp:confidenceName. */
fun confidenceName(confidence: Int): String = when {
    confidence >= 85 -> "CERTAIN"
    confidence >= 70 -> "HIGH"
    confidence >= 40 -> "MEDIUM"
    else -> "LOW"
}

private fun mergeTokens(a: String, b: String): String {
    if (a.isEmpty()) return b
    if (b.isEmpty()) return a
    val seen = (a.split("+") + b.split("+")).filter { it.isNotEmpty() }.toSet()
    return seen.joinToString("+")
}

// --- filter + feed ordering (used by DetectionsScreen and LiveScreen) -------

fun filterMatches(det: Detection, filter: DetectionFilter): Boolean = when (filter) {
    DetectionFilter.All -> true
    DetectionFilter.Police -> det.category == "police"
    DetectionFilter.Cameras -> det.category == "camera"
    DetectionFilter.Drones -> det.category == "drone"
    DetectionFilter.Trackers -> det.category == "tracker"
    DetectionFilter.Glasses -> det.category == "glasses"
}

fun UiState.feed(filter: DetectionFilter = this.filter): List<Detection> =
    detections
        .filter { filterMatches(it, filter) }
        // Surest first, then newest find. Hearing one again must not move it,
        // or rows shift under your finger.
        .sortedWith(compareByDescending<Detection> { evidenceRank(it.evidence) }
            .thenByDescending { it.firstSeenMs })

/** How far away a target is: a drone's own position if it reports one,
 *  otherwise where it was heard loudest. Null without both positions. */
fun UiState.distanceLabel(det: Detection): String? {
    val here = gps ?: return null
    val lat = det.droneLat ?: det.lat ?: return null
    val lon = det.droneLon ?: det.lon ?: return null
    val meters = RadarGeometry.distanceMeters(here.lat, here.lon, lat, lon)
    return when {
        meters < 10 -> "right here"
        meters < 1000 -> "${Math.round(meters / 10) * 10} m"
        else -> String.format(java.util.Locale.US, "%.1f km", meters / 1000)
    }
}

/** One mark on the radar, relative to where you are now. */
data class Blip(
    val det: Detection, val meters: Double, val bearing: Double,
    val isOperator: Boolean = false,        // a drone's reported pilot position
)

fun UiState.blips(): List<Blip> {
    val here = gps ?: return emptyList()
    fun blip(det: Detection, lat: Double?, lon: Double?, operator: Boolean): Blip? {
        if (lat == null || lon == null) return null
        return Blip(det,
            RadarGeometry.distanceMeters(here.lat, here.lon, lat, lon),
            RadarGeometry.bearingDegrees(here.lat, here.lon, lat, lon),
            operator)
    }
    return detections.flatMap { det ->
        listOfNotNull(
            blip(det, det.droneLat ?: det.lat, det.droneLon ?: det.lon, false),
            blip(det, det.operatorLat, det.operatorLon, true),
        )
    }
}

// --- reducer ----------------------------------------------------------------

/**
 * Pure reducer for the streaming lifecycle. `wifi_hit` events are NOT handled
 * here — the ViewModel geotags them with the live GPS fix first, then folds
 * the result in via [upsertDetection].
 *
 * The backend NEVER emits `park_*` events — `park` delegates straight to
 * `detect()`, which always emits `detect_*`. Park mode is distinguished
 * purely by [UiState.parkChannel] being non-null (set by the ViewModel
 * before dispatching the park command). The reducer preserves that field
 * across `detect_started` instead of trying to switch on a non-existent
 * event name.
 */
fun reduceUi(state: UiState, event: BackendEvent): UiState {
    val p = event.payload
    val next = when (event.name) {
        "preflight_started" -> state.copy(
            checks = emptyList(), preflightOk = null, lastError = null,
            statusLine = "Checking device…"
        )
        "check" -> state.copy(
            checks = state.checks + DeviceCheck(
                name = p.optString("name"),
                ok = p.optString("status") == "ok",
                detail = p.optString("detail"),
            )
        )
        "device_info" -> state
        "preflight_complete" -> state.copy(
            preflightOk = p.optBoolean("ok", false),
            statusLine = if (p.optBoolean("ok", false)) "Ready" else "Preflight failed",
        )
        "detect_started" -> state.copy(
            running = true, stopping = false, elapsed = 0, apsSeen = 0, hits = 0,
            pcapBytes = 0, pcap = null,
            catalogVersion = p.optString("catalog_version", state.catalogVersion),
            catalogHash = p.optString("catalog_hash", state.catalogHash),
            channels = jsonIntList(p.optJSONArray("channels")) ?: state.channels,
            // parkChannel is set by the ViewModel BEFORE dispatch (startPark)
            // and cleared by startDetect; do not touch it here — the backend
            // has no way to signal park-vs-hop in the event stream.
            statusLine = state.parkChannel?.let { "Parked on ch $it" }
                ?: "Detecting on ${jsonIntList(p.optJSONArray("channels"))?.joinToString(",") ?: "1,6,11"}",
            lastError = null,
        )
        "detect_tick" -> state.copy(
            elapsed = p.optInt("elapsed", state.elapsed),
            channel = p.optInt("channel", state.channel),
            apsSeen = p.optInt("aps_seen", state.apsSeen),
            pcapBytes = p.optLong("pcap_bytes", state.pcapBytes),
        )
        "detect_complete" -> state.copy(
            running = false, stopping = false,
            pcap = p.optStringOrNull("pcap"),
            statusLine = "Stopping — restoring Wi-Fi…",
        )
        "restore_complete" -> state.copy(
            // Belt-and-braces reset — the bridge's reader thread sometimes
            // hangs on the Magisk `su -c` pipe not closing when the chrooted
            // child dies, so onFinished can be late or never arrive. When
            // restore_complete lands the session is definitively over.
            running = false, stopping = false, busy = false,
            statusLine = restoreStatus(p),
        )
        "error" -> state.copy(
            lastError = "${p.optString("code", "error")}: ${p.optString("message", "")}",
        )
        else -> state
    }
    return next.copy(log = appendLog(state.log, event))
}

private fun JSONObject.optStringOrNull(key: String): String? {
    if (!has(key) || isNull(key)) return null
    val s = optString(key, "")
    return s.ifEmpty { null }
}

private fun jsonIntList(a: org.json.JSONArray?): List<Int>? {
    if (a == null) return null
    return (0 until a.length()).map { a.optInt(it) }
}

private fun appendLog(prev: List<String>, event: BackendEvent): List<String> {
    val line = "${event.name}  ${event.payload}"
    val next = prev + line
    return if (next.size > LOG_CAP) next.takeLast(LOG_CAP) else next
}
