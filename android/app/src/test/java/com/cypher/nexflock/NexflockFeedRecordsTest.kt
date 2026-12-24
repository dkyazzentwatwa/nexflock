package com.cypher.nexflock

import com.cypher.nexflock.ui.state.Detection
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Kotlin mirror of nexflock/test_nexflock.py::TestNexbaseFeed. Asserts the
 * feed records match nexbase's `_store_records()` shapes exactly, including
 * the severity map and the dedup_key format.
 */
class NexflockFeedRecordsTest {

    private fun wifiDet(family: String = "flock", candidate: Boolean = false,
                         evidence: String = "high", confidence: Int = 75,
                         mac: String = "AA:BB:CC:11:22:33",
                         ssid: String = "flock-a1b2c3"): Detection =
        Detection(mac = mac, protocol = "wifi_2_4ghz", family = family,
            method = "wifi_ssid_format",
            signatureIds = "wifi.ssid.flock_format",
            ssid = ssid, evidence = evidence, confidence = confidence,
            candidate = candidate, rssi = -55, channel = 6,
            hits = 1, lastSeenMs = 1_735_689_600_000L,
            lat = 37.7749, lon = -122.4194, accuracy = 8f)

    private fun bleDet(family: String = "flock", candidate: Boolean = false,
                        evidence: String = "high",
                        method: String = "ble_manufacturer",
                        confidence: Int = 80,
                        name: String = "FS ext battery",
                        mac: String = "AA:BB:CC:DD:EE:FF"): Detection =
        Detection(mac = mac, protocol = "bluetooth_le", family = family,
            method = method, signatureIds = "ble.manufacturer.tn_serial",
            name = name, evidence = evidence, confidence = confidence,
            candidate = candidate, rssi = -40, channel = 0,
            hits = 1, lastSeenMs = 1_735_689_610_000L,
            lat = 37.7749, lon = -122.4194, accuracy = 8f)

    // --- severity ---------------------------------------------------------

    @Test
    fun `axon candidate maps to low severity`() {
        assertEquals("low", NexflockFeedRecords.severityFor(bleDet(
            family = "axon", candidate = true, evidence = "candidate")))
    }

    @Test
    fun `flock high-evidence non-candidate maps to high severity`() {
        assertEquals("high", NexflockFeedRecords.severityFor(bleDet()))
    }

    @Test
    fun `flock medium-evidence non-candidate maps to medium severity`() {
        assertEquals("medium", NexflockFeedRecords.severityFor(
            bleDet(evidence = "medium", confidence = 45)))
    }

    // --- categories -------------------------------------------------------

    @Test
    fun `other categories use their own alert type and timeline kind`() {
        val recs = NexflockFeedRecords.recordsFor(
            bleDet(family = "axon").copy(category = "police"), "phone2")
        assertEquals("police_detected",
            recs.first { it.optString("record") == "alert" }.optString("type"))
        assertEquals("police_detected", recs.last().optString("kind"))
    }

    @Test
    fun `trackers and glasses never reach the fleet index`() {
        for (category in listOf("tracker", "glasses")) {
            val recs = NexflockFeedRecords.recordsFor(
                bleDet().copy(category = category), "phone2")
            assertEquals(emptyList<JSONObject>(), recs)
        }
    }

    // --- Wi-Fi shape ------------------------------------------------------

    @Test
    fun `wifi with GPS produces sighting alert timeline`() {
        val recs = NexflockFeedRecords.recordsFor(wifiDet(), "phone2",
            includeAlert = true)
        assertEquals(listOf("sighting", "alert", "timeline"),
            recs.map { it.optString("record") })
        val s = recs[0]
        assertEquals("aa:bb:cc:11:22:33", s.optString("bssid"))
        assertEquals("phone2", s.optString("phone_id"))
        assertEquals("nexflock", s.optString("app"))
        assertEquals(-55, s.optInt("signal"))
        assertEquals(6, s.optInt("channel"))
        assertEquals("flock-a1b2c3", s.optString("ssid"))
        assertEquals(37.7749, s.optDouble("lat"), 1e-6)
        assertEquals(-122.4194, s.optDouble("lon"), 1e-6)
        assertEquals(8.0, s.optDouble("acc"), 1e-6)
    }

    @Test
    fun `wifi alert row uses correct dedup key and severity`() {
        val recs = NexflockFeedRecords.recordsFor(wifiDet(), "phone2",
            includeAlert = true)
        val a = recs.first { it.optString("record") == "alert" }
        assertEquals("flock:aa:bb:cc:11:22:33", a.optString("dedup_key"))
        assertEquals("flock_camera_detected", a.optString("type"))
        assertEquals("high", a.optString("severity"))
        val ev = a.getJSONObject("evidence")
        assertEquals("wifi.ssid.flock_format", ev.optString("signature_ids"))
        assertFalse(ev.optBoolean("candidate"))
    }

    @Test
    fun `backend variant omits alert but keeps sighting and timeline`() {
        val recs = NexflockFeedRecords.recordsFor(wifiDet(), "phone2",
            includeAlert = false)
        assertEquals(listOf("sighting", "timeline"),
            recs.map { it.optString("record") })
    }

    // --- BLE shape --------------------------------------------------------

    @Test
    fun `ble hit produces ble alert timeline`() {
        val recs = NexflockFeedRecords.recordsFor(bleDet(), "phone2",
            includeAlert = true)
        assertEquals(listOf("ble", "alert", "timeline"),
            recs.map { it.optString("record") })
        val b = recs[0]
        assertEquals("aa:bb:cc:dd:ee:ff", b.optString("address"))
        assertEquals("nexflock", b.optString("app"))
        assertEquals("FS ext battery", b.optString("name"))
        assertEquals(-40, b.optInt("rssi"))
    }

    @Test
    fun `ble axon alert stays low severity even with strong signal`() {
        val det = bleDet(family = "axon", candidate = true,
            evidence = "candidate", confidence = 45,
            name = "Axon Body 3", method = "ble_axon_name_candidate")
        val recs = NexflockFeedRecords.recordsFor(det, "phone2",
            includeAlert = true)
        val alert = recs.first { it.optString("record") == "alert" }
        assertEquals("axon:aa:bb:cc:dd:ee:ff", alert.optString("dedup_key"))
        assertEquals("low", alert.optString("severity"))
    }

    // --- No GPS case ------------------------------------------------------

    @Test
    fun `wifi record without lat lon omits geotag fields`() {
        val det = wifiDet().copy(lat = null, lon = null, accuracy = null)
        val recs = NexflockFeedRecords.recordsFor(det, "phone2",
            includeAlert = true)
        val s = recs[0]
        assertFalse("no lat when GPS absent", s.has("lat"))
        assertFalse("no lon when GPS absent", s.has("lon"))
        assertFalse("no acc when GPS absent", s.has("acc"))
    }

    // --- Timeline detail formatting ---------------------------------------

    @Test
    fun `timeline detail sentence includes family method and confidence`() {
        val recs = NexflockFeedRecords.recordsFor(wifiDet(), "phone2")
        val t = recs.last()
        assertEquals("timeline", t.optString("record"))
        assertEquals("flock_detected", t.optString("kind"))
        assertEquals("nexflock", t.optString("app"))
        assertTrue(t.optString("detail").contains("Flock"))
        assertTrue(t.optString("detail").contains("wifi_ssid_format"))
        assertTrue(t.optString("detail").contains("75"))
    }
}
