package com.cypher.nexflock

import org.json.JSONArray
import org.json.JSONObject
import java.io.InputStream

/**
 * Kotlin mirror of nexflock/catalog.py. Loads the same catalog.json (bundled
 * as an asset) and applies the flock-cube BLE scoring policy verbatim
 * (processBle at src/detector.cpp:481-570), including the Axon-always-candidate
 * clobber and the +20 multi-signal / +10 RSSI bumps.
 *
 * The Python side owns Wi-Fi scoring (backend). This Kotlin side owns BLE
 * scoring (app) because BLE runs in-app via BluetoothLeScanner.
 *
 * Cross-language parity is fixture-tested: test/resources/catalog_golden.json
 * is written by test_nexflock.py::TestKotlinGolden and read by
 * CatalogTest.kt — any change to either side without reconciling fails a
 * test on both sides.
 */
class Catalog(json: JSONObject) {
    val version: String = json.optString("version")
    val hash: String = json.optString("hash")

    private val wifiOuis: Set<String> =
        json.optJSONArray("wifi_ouis").toStringList().map { it.lowercase() }.toSet()
    private val flockText: List<String> =
        json.optJSONArray("flock_text").toStringList()
    private val flockBleNames: List<String> =
        json.optJSONArray("flock_ble_names").toStringList()
    private val axonBleNames: List<String> =
        json.optJSONArray("axon_ble_names").toStringList()
    private val otherBleNames: List<String> =
        json.optJSONArray("other_ble_names").toStringList()
    private val ravenUuids: List<String> =
        json.optJSONArray("raven_uuids").toStringList().map { it.lowercase() }
    private val manufacturerFlockHex: List<String> =
        json.optJSONArray("manufacturer_flock_hex").toStringList().map { it.lowercase() }
    private val manufacturerTnSerialHex: List<String> =
        json.optJSONArray("manufacturer_tn_serial_hex").toStringList().map { it.lowercase() }
    val entries: List<Entry> = json.optJSONArray("entries").let { arr ->
        (0 until (arr?.length() ?: 0)).map { i ->
            val e = arr!!.getJSONObject(i)
            Entry(
                id = e.optString("id"),
                family = e.optString("family"),
                tier = e.optString("tier"),
                note = e.optString("note"),
                active = e.optBoolean("active", true),
            )
        }
    }

    data class Entry(val id: String, val family: String, val tier: String,
                     val note: String, val active: Boolean)

    // --- matchers ---------------------------------------------------------

    /** True iff mac's first three bytes match a known Flock/vendor OUI.
     *  Also rejects group/local addresses (bit 0 of first byte set). */
    fun matchWifiOui(mac: ByteArray): Boolean {
        if (mac.size < 3) return false
        if (mac[0].toInt() and 0x01 != 0) return false
        val prefix = "%02x:%02x:%02x".format(
            mac[0].toInt() and 0xff, mac[1].toInt() and 0xff, mac[2].toInt() and 0xff)
        return prefix in wifiOuis
    }

    fun matchWifiOuiText(mac: String?): Boolean {
        if (mac == null || mac.length < 8) return false
        return mac.substring(0, 8).lowercase() in wifiOuis
    }

    private fun containsAny(text: String?, needles: List<String>): Boolean {
        if (text.isNullOrEmpty()) return false
        val lower = text.lowercase()
        return needles.any { it.isNotEmpty() && lower.contains(it.lowercase()) }
    }

    fun containsFlockText(text: String?): Boolean = containsAny(text, flockText)
    fun matchesFlockName(text: String?): Boolean = containsAny(text, flockBleNames)
    fun matchesAxonName(text: String?): Boolean = containsAny(text, axonBleNames)
    fun matchesOtherName(text: String?): Boolean = containsAny(text, otherBleNames)

    fun countRavenUuids(uuidText: String?): Int {
        if (uuidText.isNullOrEmpty()) return 0
        val lower = uuidText.lowercase()
        return ravenUuids.count { lower.contains(it) }
    }

    /** Returns (matches, tnSerial). See flock-cube catalog.cpp:118-123. */
    fun matchManufacturer(hexText: String?): Pair<Boolean, Boolean> {
        if (hexText.isNullOrEmpty()) return false to false
        val lower = hexText.lowercase()
        val mfg = manufacturerFlockHex.any { lower.contains(it) }
        val tn = manufacturerTnSerialHex.any { lower.contains(it) }
        return (mfg || tn) to tn
    }

    // --- BLE scoring — mirror of catalog.py:score_ble ---------------------

    data class BleScoreResult(
        val confidence: Int,
        val family: String,
        val method: String,
        val signatureIds: String,
        val candidate: Boolean,
        val evidence: String,
    )

    fun scoreBle(
        flockOui: Boolean = false,
        flockName: Boolean = false,
        numericName: Boolean = false,
        manufacturer: Boolean = false,
        tnSerial: Boolean = false,
        ravenUuidCount: Int = 0,
        axon: Boolean = false,
        other: Boolean = false,
        rssi: Int = -100,
    ): BleScoreResult {
        var confidence = 0
        var family = "public-safety"
        var candidate = true
        var evidence = "candidate"
        val methods = mutableListOf<String>()
        val ids = mutableListOf<String>()

        if (flockOui) {
            confidence += 40; family = "flock"; candidate = false; evidence = "medium"
            methods += "ble_flock_oui"; ids += "ble.oui.flock"
        }
        if (flockName) {
            confidence += 45; family = "flock"; candidate = false; evidence = "medium"
            methods += "ble_flock_name"; ids += "ble.name.flock"
        }
        if (numericName) {
            confidence += 15
            methods += "ble_numeric_name"; ids += "ble.name.numeric_candidate"
        }
        if (manufacturer) {
            confidence += if (tnSerial) 80 else 60
            family = "flock"; candidate = false; evidence = "high"
            methods += "ble_manufacturer"
            ids += if (tnSerial) "ble.manufacturer.tn_serial" else "ble.manufacturer.0x09c8"
        }
        if (ravenUuidCount > 0) {
            confidence += if (ravenUuidCount >= 3) 90 else 70
            family = "raven"; candidate = false
            evidence = if (ravenUuidCount >= 3) "high" else "medium"
            methods += "ble_raven_uuid"; ids += "ble.uuid.raven"
        }
        if (axon) {
            // Load-bearing invariant — clobbers family unconditionally.
            confidence = maxOf(confidence, 45)
            family = "axon"; candidate = true; evidence = "candidate"
            methods += "ble_axon_name_candidate"; ids += "ble.name.axon_candidate"
        } else if (other && family == "public-safety") {
            confidence = maxOf(confidence, 42)
            family = "public-safety"
            methods += "ble_other_public_safety_candidate"
            ids += "ble.name.public_safety_candidate"
        }

        if (methods.size > 1) confidence = minOf(100, confidence + 20)
        if (rssi > -50 && confidence > 0) confidence = minOf(100, confidence + 10)

        return BleScoreResult(
            confidence = confidence,
            family = family,
            method = methods.joinToString("+"),
            signatureIds = ids.joinToString("+"),
            candidate = candidate,
            evidence = evidence,
        )
    }

    companion object {
        /** Load from a raw JSON string (test-friendly). */
        fun fromJson(text: String): Catalog = Catalog(JSONObject(text))

        /** Load from an InputStream (both asset and test-resource paths). */
        fun fromStream(input: InputStream): Catalog =
            input.bufferedReader().use { fromJson(it.readText()) }
    }
}

private fun JSONArray?.toStringList(): List<String> {
    if (this == null) return emptyList()
    return (0 until length()).map { optString(it) }
}
