package com.cypher.nexflock

import com.cypher.nexflock.ui.state.Detection
import com.cypher.nexflock.ui.state.GpsFix
import com.cypher.nexflock.ui.state.Unknown
import com.cypher.nexflock.ui.state.confidenceName

/**
 * Pure BLE advert → {Detection or Unknown} classifier. Wraps [Catalog]'s
 * matchers + [Catalog.scoreBle] so the Android [BlePipeline] side stays
 * dumb (just adapts the ScanResult callback to string/int primitives and
 * hands off here).
 *
 * A hit at confidence >= 40 becomes a scored [Detection]; anything below is
 * an [Unknown] that goes into the bounded LRU queue (per flock-cube).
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
        serviceUuids: String,
        manufacturerHex: String,
        rssi: Int,
        nowMs: Long,
        fix: GpsFix? = null,
    ): Classified {
        val effectiveName = name ?: ""
        val addressLower = address.lowercase()
        val addressBytes = address.split(":").mapNotNull {
            it.trim().toIntOrNull(16)?.toByte()
        }.toByteArray()

        val flockOui = catalog.matchWifiOui(addressBytes)
        val flockName = catalog.matchesFlockName(effectiveName)
        val axon = catalog.matchesAxonName(effectiveName)
        val other = catalog.matchesOtherName(effectiveName)
        val ravenCount = catalog.countRavenUuids(serviceUuids)
        val (mfgHit, tnSerial) = catalog.matchManufacturer(manufacturerHex)

        val score = catalog.scoreBle(
            flockOui = flockOui, flockName = flockName,
            manufacturer = mfgHit, tnSerial = tnSerial,
            ravenUuidCount = ravenCount, axon = axon, other = other,
            rssi = rssi,
        )

        return if (score.confidence >= 40) {
            Classified.Hit(Detection(
                mac = addressLower,
                protocol = "bluetooth_le",
                family = score.family,
                method = score.method,
                signatureIds = score.signatureIds,
                name = effectiveName,
                manufacturer = manufacturerHex,
                serviceUuids = serviceUuids,
                evidence = score.evidence,
                confidenceLabel = confidenceName(score.confidence),
                rssi = rssi,
                channel = 0,
                frequency = 0,
                confidence = score.confidence,
                hits = 1,
                candidate = score.candidate,
                firstSeenMs = nowMs,
                lastSeenMs = nowMs,
                lat = fix?.lat, lon = fix?.lon, accuracy = fix?.accuracy,
            ))
        } else {
            Classified.Miss(Unknown(
                address = addressLower,
                rssi = rssi,
                name = effectiveName,
                manufacturer = manufacturerHex,
                serviceUuids = serviceUuids,
                lastSeenMs = nowMs,
            ))
        }
    }

    /** Format a list of UUID strings into a comma-joined lowercase blob that
     *  matches Catalog.countRavenUuids' substring search. */
    fun uuidsToString(uuids: List<String>): String =
        uuids.joinToString(",") { it.lowercase() }

    /** Format one manufacturer-data block (companyId + bytes) into the
     *  space-separated hex representation Catalog.matchManufacturer expects
     *  (e.g. "c8 09 aa bb"). */
    fun manufacturerToHex(companyId: Int, data: ByteArray?): String {
        val head = "%02x %02x".format(companyId and 0xff, (companyId shr 8) and 0xff)
        if (data == null || data.isEmpty()) return head
        val tail = data.joinToString(" ") { "%02x".format(it.toInt() and 0xff) }
        return "$head $tail"
    }
}
