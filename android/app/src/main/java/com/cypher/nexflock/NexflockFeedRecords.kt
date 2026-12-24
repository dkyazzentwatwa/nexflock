package com.cypher.nexflock

import com.cypher.nexflock.ui.state.Detection
import org.json.JSONObject

/**
 * Kotlin mirror of nexflock/feed.py — pure functions that turn a scored
 * Detection into the raw NDJSON records nexbase's `_store_records()` inserts
 * (sighting / ble / alert / timeline). The Android app writes the "app
 * variant" (geotagged, includeAlert=true) via [NexbaseFeedWriter] into
 * /sdcard/sandbox/feeds/nexflock-<phone_id>.ndjson.
 *
 * Kept separate from the writer so the record shapes are unit-testable
 * without touching the shell / filesystem.
 */
object NexflockFeedRecords {
    private const val FEED_APP_NAME = "nexflock"
    private const val FLOCK_ALERT_TYPE = "flock_camera_detected"
    /** Trackers and glasses are other people's devices: phone only. */
    private val FEED_CATEGORIES = setOf("police", "camera", "drone")

    /** Mirrors feed.py:severity_for. */
    fun severityFor(det: Detection): String = when {
        det.candidate -> "low"
        det.evidence == "high" -> "high"
        else -> "medium"
    }

    private fun normMac(mac: String): String = mac.lowercase()

    private fun dedupKey(det: Detection): String =
        "${det.family}:${normMac(det.mac)}"

    /** Build the sighting/ble + alert + timeline records for one detection.
     *  Wi-Fi detections produce a `sighting` first; BLE detections produce
     *  a `ble` record instead. `includeAlert=false` skips the alert (backend
     *  variant — the Python side never has GPS so it emits only sighting +
     *  timeline). */
    fun recordsFor(det: Detection, phoneId: String,
                    includeAlert: Boolean = true): List<JSONObject> {
        if (det.category !in FEED_CATEGORIES) return emptyList()
        val flock = det.family == "flock"
        val seenAt = det.lastSeenMs / 1000.0
        val out = mutableListOf<JSONObject>()

        if (det.protocol.contains("bluetooth")) {
            out += JSONObject().apply {
                put("record", "ble")
                put("address", normMac(det.mac))
                put("phone_id", phoneId)
                put("app", FEED_APP_NAME)
                put("name", det.name)
                put("rssi", det.rssi)
                put("seen_at", seenAt)
                put("times_seen", det.hits)
                if (det.serviceUuids.isNotEmpty()) put("service_uuids", det.serviceUuids)
                if (det.lat != null && det.lon != null) {
                    put("lat", det.lat); put("lon", det.lon)
                    if (det.accuracy != null) put("acc", det.accuracy.toDouble())
                }
            }
        } else {
            out += JSONObject().apply {
                put("record", "sighting")
                put("bssid", normMac(det.mac))
                put("phone_id", phoneId)
                put("app", FEED_APP_NAME)
                put("signal", det.rssi)
                put("channel", det.channel)
                put("seen_at", seenAt)
                put("ssid", det.ssid)
                put("enc", "")           // app doesn't currently know enc
                put("pmf", false)
                put("times_seen", det.hits)
                if (det.lat != null && det.lon != null) {
                    put("lat", det.lat); put("lon", det.lon)
                    if (det.accuracy != null) put("acc", det.accuracy.toDouble())
                }
            }
        }

        if (includeAlert) {
            val detail = buildString {
                append("method=${det.method}")
                append(" confidence=${det.confidence}")
                append(" family=${det.family}")
                if (det.name.isNotEmpty()) append(" name=${det.name}")
            }
            out += JSONObject().apply {
                put("record", "alert")
                put("dedup_key", dedupKey(det))
                put("type", if (flock) FLOCK_ALERT_TYPE else "${det.category}_detected")
                put("severity", severityFor(det))
                put("bssid", normMac(det.mac))
                put("ssid", det.ssid)
                put("channel", det.channel)
                put("client", JSONObject.NULL)
                put("detail", detail)
                put("evidence", JSONObject().apply {
                    put("signature_ids", det.signatureIds)
                    put("candidate", det.candidate)
                    put("evidence_tier", det.evidence)
                })
                put("count", 1)
                put("first_seen", seenAt)
                put("last_seen", seenAt)
                put("phone_id", phoneId)
            }
        }

        out += JSONObject().apply {
            put("record", "timeline")
            put("ts", seenAt)
            put("app", FEED_APP_NAME)
            put("kind", if (flock) "flock_detected" else "${det.category}_detected")
            put("bssid", normMac(det.mac))
            put("detail",
                "${det.family.replaceFirstChar { it.uppercase() }} " +
                "(${det.method}, confidence=${det.confidence})")
            put("phone_id", phoneId)
        }
        return out
    }
}
