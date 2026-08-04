package com.cypher.nexflock.ui.state

/**
 * Pure export builders — KML (Google Earth), GPX (mapping tools), and a
 * WiGLE-shaped CSV so a nexflock session can round-trip through any
 * wardriving tool. All XML values are escaped; the callers just write the
 * returned strings to a file (or hand them to a share sheet).
 */

private fun xml(value: String): String = value
    .replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
    .replace("\"", "&quot;")

/** One KML placemark per located Detection + a Track line if we have >=2 fixes. */
fun kml(detections: List<Detection>, track: List<GpsFix> = emptyList()): String = buildString {
    append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n")
    append("<kml xmlns=\"http://www.opengis.net/kml/2.2\"><Document><name>Nexflock</name>\n")
    detections.filter { it.located }.forEach { d ->
        val display = when {
            d.ssid.isNotEmpty() -> d.ssid
            d.name.isNotEmpty() -> d.name
            else -> d.mac
        }
        val desc = buildString {
            append("${d.mac} · ${d.family} · ${d.method}")
            append(" · confidence=${d.confidence} (${d.evidence})")
            if (d.candidate) append(" · CANDIDATE")
            if (d.protocol.contains("wifi")) append(" · ch${d.channel}")
            append(" · ${d.rssi} dBm")
        }
        append("<Placemark><name>${xml(display)}</name>")
        append("<description>${xml(desc)}</description>")
        append("<Point><coordinates>${d.lon},${d.lat},0</coordinates></Point></Placemark>\n")
    }
    if (track.size >= 2) {
        append("<Placemark><name>Track</name><LineString><tessellate>1</tessellate><coordinates>\n")
        track.forEach { append("${it.lon},${it.lat},0 ") }
        append("\n</coordinates></LineString></Placemark>\n")
    }
    append("</Document></kml>\n")
}

/** GPX waypoints for each located detection + a trkseg for the drive path. */
fun gpx(detections: List<Detection>, track: List<GpsFix> = emptyList()): String = buildString {
    append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n")
    append("<gpx version=\"1.1\" creator=\"nexflock\" xmlns=\"http://www.topografix.com/GPX/1/1\">\n")
    detections.filter { it.located }.forEach { d ->
        val display = when {
            d.ssid.isNotEmpty() -> d.ssid
            d.name.isNotEmpty() -> d.name
            else -> d.mac
        }
        append("<wpt lat=\"${d.lat}\" lon=\"${d.lon}\">")
        append("<name>${xml(display)}</name>")
        append("<desc>${xml("${d.mac} ${d.family} conf=${d.confidence}")}</desc>")
        append("</wpt>\n")
    }
    if (track.size >= 2) {
        append("<trk><name>track</name><trkseg>\n")
        track.forEach { append("<trkpt lat=\"${it.lat}\" lon=\"${it.lon}\"></trkpt>\n") }
        append("</trkseg></trk>\n")
    }
    append("</gpx>\n")
}

/** WiGLE-adjacent CSV row per Detection (both Wi-Fi and BLE). Header mirrors
 *  flock-cube/src/storage.cpp:194 so nexbase's WigleWifi-sniff fallback can
 *  ingest a nexflock export unchanged. */
fun wigleCsv(detections: List<Detection>): String = buildString {
    append("WigleWifi-1.4,appRelease=nexflock,model=Nexus 5,release=6.0.1,")
    append("device=hammerhead,display=,board=,brand=nexflock\n")
    append("MAC,SSID,AuthMode,FirstSeen,Channel,RSSI,CurrentLatitude,")
    append("CurrentLongitude,AltitudeMeters,AccuracyMeters,Type\n")
    detections.forEach { d ->
        val type = if (d.protocol.contains("bluetooth")) "BLE" else "WIFI"
        val name = if (d.ssid.isNotEmpty()) d.ssid else d.name
        append("${d.mac},")
        append("${csvEscape(name)},")
        append("[${d.family.uppercase()}],")
        append("${d.firstSeenMs / 1000},")
        append("${d.channel},")
        append("${d.rssi},")
        append("${d.lat ?: 0.0},")
        append("${d.lon ?: 0.0},")
        append("0,")
        append("${d.accuracy ?: 0f},")
        append("$type\n")
    }
}

private fun csvEscape(value: String): String {
    val needs = value.contains(',') || value.contains('"') || value.contains('\n')
    if (!needs) return value
    return "\"${value.replace("\"", "\"\"")}\""
}

/** One NDJSON line per Detection — same superset schema SessionStore uses on
 *  disk. Suitable for `adb pull` + jq inspection, or for ingestion into
 *  external analysis. */
fun detectionsJsonl(detections: List<Detection>): String = buildString {
    detections.forEach { d ->
        append(org.json.JSONObject().apply {
            put("mac", d.mac); put("protocol", d.protocol); put("family", d.family)
            put("method", d.method); put("signatureIds", d.signatureIds)
            put("ssid", d.ssid); put("name", d.name)
            put("manufacturer", d.manufacturer); put("serviceUuids", d.serviceUuids)
            put("evidence", d.evidence); put("confidenceLabel", d.confidenceLabel)
            put("rssi", d.rssi); put("channel", d.channel); put("frequency", d.frequency)
            put("confidence", d.confidence); put("hits", d.hits)
            put("candidate", d.candidate)
            put("firstSeenMs", d.firstSeenMs); put("lastSeenMs", d.lastSeenMs)
            d.lat?.let { put("lat", it) }; d.lon?.let { put("lon", it) }
            d.accuracy?.let { put("accuracy", it.toDouble()) }
        }.toString())
        append("\n")
    }
}
