package com.cypher.nexflock

import com.cypher.nexflock.ui.state.Detection
import com.cypher.nexflock.ui.state.GpsFix
import com.cypher.nexflock.ui.state.Unknown
import com.cypher.nexflock.ui.state.confidenceName

/**
 * Pure observation → {Detection or Unknown}. The pipelines only adapt Android
 * callbacks into a [Sighting]; everything that decides lives here and in [Catalog].
 */
object BleScoring {
    sealed interface Classified {
        data class Hit(val detection: Detection) : Classified
        data class Miss(val unknown: Unknown) : Classified
    }

    fun classify(
        catalog: Catalog,
        address: String,
        name: String?,
        serviceUuids: List<String> = emptyList(),
        serviceData: List<Pair<String, String>> = emptyList(),
        mfg: List<Pair<Int, String>> = emptyList(),
        rssi: Int,
        nowMs: Long,
        fix: GpsFix? = null,
    ): Classified {
        val sighting = Sighting(
            transport = "ble", mac = address.lowercase(), name = name.orEmpty(),
            mfg = mfg, serviceUuids = serviceUuids, serviceData = serviceData, rssi = rssi)
        val uuidText = serviceUuids.joinToString(",") { it.lowercase() }
        val mfgText = mfg.joinToString(" ") { (company, data) -> "%04x:%s".format(company, data) }
        val match = catalog.evaluate(sighting) ?: return Classified.Miss(Unknown(
            address = sighting.mac, rssi = rssi, name = sighting.name,
            manufacturer = mfgText, serviceUuids = uuidText, lastSeenMs = nowMs))
        val remote = if (match.category == "drone") serviceData
            .firstOrNull { Catalog.shortUuid(it.first) == "fffa" }
            ?.let { RemoteId.fromBleServiceData(it.second) } else null
        return Classified.Hit(detectionOf(match, sighting, nowMs, fix, remote)
            .copy(manufacturer = mfgText, serviceUuids = uuidText))
    }

    /** Shared by the Bluetooth and Android Wi-Fi scan paths. */
    fun detectionOf(
        match: Match, s: Sighting, nowMs: Long, fix: GpsFix?, remote: RemoteIdInfo? = null,
    ) = Detection(
        mac = s.mac,
        protocol = if (s.transport == "ble") "bluetooth_le" else "wifi_2_4ghz",
        category = match.category,
        family = match.family,
        label = match.label,
        method = match.method,
        signatureIds = match.signatureIds,
        ssid = s.ssid,
        name = s.name,
        evidence = match.evidence,
        confidenceLabel = confidenceName(match.confidence),
        rssi = s.rssi,
        lastRssi = s.rssi,
        confidence = match.confidence,
        candidate = match.candidate,
        firstSeenMs = nowMs,
        lastSeenMs = nowMs,
        lat = fix?.lat, lon = fix?.lon, accuracy = fix?.accuracy,
        droneId = remote?.id,
        droneLat = remote?.lat, droneLon = remote?.lon,
        operatorLat = remote?.operatorLat, operatorLon = remote?.operatorLon,
    )
}
