package com.cypher.nexflock

import android.content.Context
import com.cypher.nexflock.ui.state.Detection
import com.cypher.nexflock.ui.state.GpsFix
import com.cypher.nexflock.ui.state.Unknown
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * One completed nexflock session (a detect/park run from start to
 * detect_complete). Persisted in a single file-backed JSON store to keep
 * the build free of annotation processing (same shape wardriver uses).
 */
data class SavedSession(
    val id: Long,                       // session start epoch ms
    val startedAt: Long,
    val endedAt: Long,
    val catalogVersion: String,
    val catalogHash: String,
    val channels: List<Int>,
    val parkChannel: Int?,              // null = hop mode
    val pcap: String? = null,           // path inside the chroot
    val detections: List<Detection>,
    val unknowns: List<Unknown>,
    val track: List<GpsFix>,
) {
    val locatedDetections: Int get() = detections.count { it.located }
    val confirmedCount: Int get() = detections.count { !it.candidate }
    val candidateCount: Int get() = detections.count { it.candidate }
    val hitsTotal: Int get() = detections.size

    /** Standard scans save no channels: Android picks them, the app doesn't. */
    fun howLine(): String {
        val how = when {
            parkChannel != null -> "Wi-Fi channel $parkChannel only"
            channels.isEmpty() -> "Standard scan"
            else -> "Rooted scan"
        }
        val secs = (endedAt - startedAt) / 1000
        return "$how · ${if (secs < 60) "$secs s" else "${secs / 60} min"}"
    }

    fun foundLine(): String = "$hitsTotal found · $confirmedCount likely or strong · " +
        "$candidateCount possible · $locatedDetections on the map"
}

class SessionStore(private val file: File) {
    constructor(context: Context) : this(File(context.filesDir, "sessions.json"))

    fun load(): List<SavedSession> {
        if (!file.exists()) return emptyList()
        return try {
            val arr = JSONArray(file.readText())
            (0 until arr.length()).map { fromJson(arr.getJSONObject(it)) }
                .sortedByDescending { it.startedAt }
        } catch (_: Exception) { emptyList() }
    }

    fun add(session: SavedSession): List<SavedSession> = save(load() + session)

    fun delete(id: Long): List<SavedSession> =
        save(load().filter { it.id != id })

    /** Newest session started within `windowMs` of `nowMs`. Used by the
     *  ViewModel on resume to decide whether to adopt as the active
     *  session (flock-cube 6-hour rule). */
    fun adoptable(nowMs: Long, windowMs: Long = 6 * 60 * 60 * 1000L): SavedSession? =
        load().firstOrNull { nowMs - it.startedAt < windowMs }

    private fun save(sessions: List<SavedSession>): List<SavedSession> {
        // Cap at 100 to keep the file size bounded; oldest evicted first.
        val ordered = sessions.sortedByDescending { it.startedAt }.take(100)
        val arr = JSONArray()
        ordered.forEach { arr.put(toJson(it)) }
        try { file.writeText(arr.toString()) } catch (_: Exception) {}
        return ordered
    }

    private fun toJson(s: SavedSession) = JSONObject().apply {
        put("id", s.id); put("startedAt", s.startedAt); put("endedAt", s.endedAt)
        put("catalogVersion", s.catalogVersion); put("catalogHash", s.catalogHash)
        put("channels", JSONArray().apply { s.channels.forEach { put(it) } })
        s.parkChannel?.let { put("parkChannel", it) }
        s.pcap?.let { put("pcap", it) }
        put("detections", JSONArray().apply {
            s.detections.forEach { d -> put(detectionToJson(d)) }
        })
        put("unknowns", JSONArray().apply {
            s.unknowns.forEach { u -> put(unknownToJson(u)) }
        })
        put("track", JSONArray().apply {
            s.track.forEach { g -> put(gpsToJson(g)) }
        })
    }

    private fun detectionToJson(d: Detection) = JSONObject().apply {
        put("mac", d.mac); put("protocol", d.protocol); put("family", d.family)
        put("method", d.method); put("signatureIds", d.signatureIds)
        put("ssid", d.ssid); put("name", d.name)
        put("manufacturer", d.manufacturer); put("serviceUuids", d.serviceUuids)
        put("evidence", d.evidence); put("confidenceLabel", d.confidenceLabel)
        put("rssi", d.rssi); put("channel", d.channel); put("frequency", d.frequency)
        put("confidence", d.confidence); put("hits", d.hits); put("candidate", d.candidate)
        put("firstSeenMs", d.firstSeenMs); put("lastSeenMs", d.lastSeenMs)
        d.lat?.let { put("lat", it) }; d.lon?.let { put("lon", it) }
        d.accuracy?.let { put("accuracy", it.toDouble()) }
        put("category", d.category); put("label", d.label); put("lastRssi", d.lastRssi)
        d.droneId?.let { put("droneId", it) }
        d.droneLat?.let { put("droneLat", it) }; d.droneLon?.let { put("droneLon", it) }
        d.operatorLat?.let { put("operatorLat", it) }
        d.operatorLon?.let { put("operatorLon", it) }
    }

    private fun unknownToJson(u: Unknown) = JSONObject().apply {
        put("address", u.address); put("rssi", u.rssi); put("name", u.name)
        put("manufacturer", u.manufacturer); put("serviceUuids", u.serviceUuids)
        put("lastSeenMs", u.lastSeenMs)
    }

    private fun gpsToJson(g: GpsFix) = JSONObject().apply {
        put("lat", g.lat); put("lon", g.lon)
        put("accuracy", g.accuracy.toDouble()); put("time", g.time)
    }

    private fun fromJson(o: JSONObject): SavedSession {
        val chArr = o.optJSONArray("channels")
        val channels = if (chArr != null)
            (0 until chArr.length()).map { chArr.optInt(it) } else emptyList()
        val detections = o.optJSONArray("detections")?.let { arr ->
            (0 until arr.length()).map { detectionFromJson(arr.getJSONObject(it)) }
        } ?: emptyList()
        val unknowns = o.optJSONArray("unknowns")?.let { arr ->
            (0 until arr.length()).map { unknownFromJson(arr.getJSONObject(it)) }
        } ?: emptyList()
        val track = o.optJSONArray("track")?.let { arr ->
            (0 until arr.length()).map { gpsFromJson(arr.getJSONObject(it)) }
        } ?: emptyList()
        return SavedSession(
            id = o.optLong("id"),
            startedAt = o.optLong("startedAt"),
            endedAt = o.optLong("endedAt"),
            catalogVersion = o.optString("catalogVersion"),
            catalogHash = o.optString("catalogHash"),
            channels = channels,
            parkChannel = if (o.has("parkChannel")) o.optInt("parkChannel") else null,
            pcap = if (o.has("pcap")) o.optString("pcap") else null,
            detections = detections, unknowns = unknowns, track = track,
        )
    }

    private fun detectionFromJson(o: JSONObject) = Detection(
        mac = o.optString("mac"),
        protocol = o.optString("protocol"),
        family = o.optString("family"),
        method = o.optString("method"),
        signatureIds = o.optString("signatureIds"),
        ssid = o.optString("ssid"), name = o.optString("name"),
        manufacturer = o.optString("manufacturer"),
        serviceUuids = o.optString("serviceUuids"),
        evidence = o.optString("evidence", "candidate"),
        confidenceLabel = o.optString("confidenceLabel", "LOW"),
        rssi = o.optInt("rssi", -127),
        channel = o.optInt("channel"), frequency = o.optInt("frequency"),
        confidence = o.optInt("confidence"),
        hits = o.optInt("hits", 1),
        candidate = o.optBoolean("candidate", true),
        firstSeenMs = o.optLong("firstSeenMs"),
        lastSeenMs = o.optLong("lastSeenMs"),
        lat = if (o.has("lat")) o.optDouble("lat") else null,
        lon = if (o.has("lon")) o.optDouble("lon") else null,
        accuracy = if (o.has("accuracy")) o.optDouble("accuracy").toFloat() else null,
        // Runs saved before categories existed: Axon and public safety were
        // the only non-camera families.
        category = o.optString("category").ifEmpty {
            if (o.optString("family") in setOf("axon", "public-safety")) "police" else "camera"
        },
        label = o.optString("label"),
        lastRssi = o.optInt("lastRssi", o.optInt("rssi", -127)),
        droneId = o.optString("droneId").ifEmpty { null },
        droneLat = o.optDoubleOrNull("droneLat"),
        droneLon = o.optDoubleOrNull("droneLon"),
        operatorLat = o.optDoubleOrNull("operatorLat"),
        operatorLon = o.optDoubleOrNull("operatorLon"),
    )

    private fun JSONObject.optDoubleOrNull(key: String): Double? =
        if (has(key)) optDouble(key) else null

    private fun unknownFromJson(o: JSONObject) = Unknown(
        address = o.optString("address"),
        rssi = o.optInt("rssi", -127),
        name = o.optString("name"),
        manufacturer = o.optString("manufacturer"),
        serviceUuids = o.optString("serviceUuids"),
        lastSeenMs = o.optLong("lastSeenMs"),
    )

    private fun gpsFromJson(o: JSONObject) = GpsFix(
        lat = o.optDouble("lat"), lon = o.optDouble("lon"),
        accuracy = o.optDouble("accuracy").toFloat(),
        time = o.optLong("time"),
    )
}
