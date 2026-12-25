package com.cypher.nexflock

import com.cypher.nexflock.ui.state.Destination
import com.cypher.nexflock.ui.state.Detection
import com.cypher.nexflock.ui.state.DetectionFilter
import com.cypher.nexflock.ui.state.MAX_DETECTIONS
import com.cypher.nexflock.ui.state.MAX_UNKNOWNS
import com.cypher.nexflock.ui.state.UiState
import com.cypher.nexflock.ui.state.Unknown
import com.cypher.nexflock.ui.state.GpsFix
import com.cypher.nexflock.ui.state.confidenceName
import com.cypher.nexflock.ui.state.distanceLabel
import com.cypher.nexflock.ui.state.feed
import com.cypher.nexflock.ui.state.filterMatches
import com.cypher.nexflock.ui.state.hasSignal
import com.cypher.nexflock.ui.state.preflightFinished
import com.cypher.nexflock.ui.state.reduceUi
import com.cypher.nexflock.ui.state.upsertDetection
import com.cypher.nexflock.ui.state.upsertUnknown
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UiStateTest {

    private fun event(name: String, payload: String = "{}"): BackendEvent =
        BackendEvent(name, JSONObject(payload))

    private fun det(mac: String = "aa:bb:cc:11:22:33", family: String = "flock",
                     protocol: String = "wifi_2_4ghz", confidence: Int = 65,
                     candidate: Boolean = false, rssi: Int = -55,
                     lastSeenMs: Long = 1_000L): Detection =
        Detection(mac = mac, protocol = protocol, family = family,
            method = "wifi_ssid_format", signatureIds = "wifi.ssid.flock_format",
            evidence = "high", confidence = confidence, candidate = candidate,
            rssi = rssi, channel = 6, lastSeenMs = lastSeenMs)

    // --- reducer: lifecycle -----------------------------------------------

    @Test
    fun `detect_started clears prior tallies and stamps catalog version`() {
        val s0 = UiState(elapsed = 42, apsSeen = 12, hits = 5,
            statusLine = "old", lastError = "stale")
        val s1 = reduceUi(s0, event("detect_started",
            """{"channels":[1,6,11],"dwell_ms":400,"catalog_version":"nexflock-1","catalog_hash":"nexflock-v1-passive"}"""))
        assertTrue(s1.running)
        assertEquals(0, s1.elapsed)
        assertEquals(0, s1.apsSeen)
        assertEquals(0, s1.hits)
        assertEquals("nexflock-1", s1.catalogVersion)
        assertEquals("nexflock-v1-passive", s1.catalogHash)
        assertEquals(listOf(1, 6, 11), s1.channels)
        assertNull(s1.lastError)
    }

    @Test
    fun `park run drives reducer with the real detect_started event`() {
        // The backend NEVER emits park_started — park() delegates to detect(),
        // which always emits detect_started. Simulate what the ViewModel
        // actually observes: startPark() sets parkChannel=6, then the backend
        // emits detect_started.  The reducer must preserve parkChannel so the
        // UI shows "Parked on ch 6" instead of a hop line.
        val s0 = UiState(parkChannel = 6)
        val s1 = reduceUi(s0, event("detect_started",
            """{"channels":[6],"dwell_ms":400,"catalog_version":"nexflock-1","catalog_hash":"nexflock-v1-passive"}"""))
        assertTrue(s1.running)
        assertEquals(6, s1.parkChannel)
        assertTrue("statusLine=${s1.statusLine}",
            s1.statusLine.contains("Parked on ch 6"))
    }

    @Test
    fun `detect_started clears parkChannel only when ViewModel has (never sets it)`() {
        // A plain hop run: parkChannel starts null (startDetect sets it),
        // reducer must leave it null.
        val s0 = UiState(parkChannel = null)
        val s1 = reduceUi(s0, event("detect_started",
            """{"channels":[1,6,11],"catalog_version":"v","catalog_hash":"h"}"""))
        assertTrue(s1.running)
        assertNull(s1.parkChannel)
        assertTrue("statusLine=${s1.statusLine}",
            s1.statusLine.contains("Detecting on"))
    }

    @Test
    fun `detect_tick updates rolling counters`() {
        val s0 = reduceUi(UiState(), event("detect_started",
            """{"channels":[1,6,11],"catalog_version":"v","catalog_hash":"h"}"""))
        val s1 = reduceUi(s0, event("detect_tick",
            """{"elapsed":9,"channel":6,"aps_seen":4,"hits":0,"pcap_bytes":11706}"""))
        assertEquals(9, s1.elapsed)
        assertEquals(6, s1.channel)
        assertEquals(4, s1.apsSeen)
        assertEquals(11706L, s1.pcapBytes)
    }

    @Test
    fun `detect_complete flips running off and stashes pcap path`() {
        val s0 = UiState(running = true, hits = 3)
        val s1 = reduceUi(s0, event("detect_complete",
            """{"hits":3,"pcap":"/root/nexflock/nexflock_1785871643.pcap"}"""))
        assertFalse(s1.running)
        assertEquals("/root/nexflock/nexflock_1785871643.pcap", s1.pcap)
    }

    @Test
    fun `restore_complete honest status when disconnected`() {
        val s = reduceUi(UiState(),
            event("restore_complete", """{"connected":false,"ok":false}"""))
        assertTrue(s.statusLine.contains("Restore incomplete") ||
                    s.statusLine.contains("toggle"))
    }

    @Test
    fun `restore_complete resets running stopping and busy — regression`() {
        // Found on-device 2026-08-04 Phase 4: pressing Stop left the button
        // wedged at "Stopping…" for ~50s+ after the backend had fully died
        // and Wi-Fi was already restored. Root cause was the Magisk `su -c`
        // pipe not closing when the chrooted child exits, so the bridge
        // reader thread hangs and onFinished never fires. Fix: reducer must
        // definitively clear running/stopping/busy when restore_complete
        // lands (the session is over regardless of what the bridge does).
        val s0 = UiState(running = true, stopping = true, busy = true)
        val s1 = reduceUi(s0,
            event("restore_complete", """{"connected":true,"ok":true}"""))
        assertFalse("running must reset", s1.running)
        assertFalse("stopping must reset", s1.stopping)
        assertFalse("busy must reset", s1.busy)
    }

    @Test
    fun `error records message and code in lastError`() {
        val s = reduceUi(UiState(), event("error",
            """{"code":"operation_failed","message":"chroot missing"}"""))
        assertTrue(s.lastError!!.contains("operation_failed"))
        assertTrue(s.lastError!!.contains("chroot missing"))
    }

    @Test
    fun `preflight_started clears prior checks`() {
        val s0 = UiState(checks = listOf(
            com.cypher.nexflock.ui.state.DeviceCheck("root", true, "")))
        val s1 = reduceUi(s0, event("preflight_started"))
        assertTrue(s1.checks.isEmpty())
        assertNull(s1.preflightOk)
    }

    @Test
    fun `check accumulates in the checks list`() {
        val s0 = UiState()
        val s1 = reduceUi(s0, event("check",
            """{"name":"root","status":"ok","detail":"run as root"}"""))
        val s2 = reduceUi(s1, event("check",
            """{"name":"catalog_load","status":"ok","detail":"nexflock-1 hash=..."}"""))
        assertEquals(2, s2.checks.size)
        assertEquals("root", s2.checks[0].name)
        assertEquals("catalog_load", s2.checks[1].name)
    }

    // --- upsertDetection --------------------------------------------------

    @Test
    fun `upsertDetection new mac is appended and hits is set to list size`() {
        val s0 = UiState()
        val s1 = upsertDetection(s0, det(mac = "aa:bb:cc:00:00:01"))
        assertEquals(1, s1.detections.size)
        assertEquals(1, s1.hits)
    }

    @Test
    fun `upsertDetection same key increments hits and takes max confidence`() {
        val s0 = upsertDetection(UiState(), det(confidence = 50, rssi = -70))
        val s1 = upsertDetection(s0, det(confidence = 75, rssi = -55, lastSeenMs = 2_000L))
        assertEquals(1, s1.detections.size)                     // dedup
        assertEquals(2, s1.detections[0].hits)                   // incremented
        assertEquals(75, s1.detections[0].confidence)            // monotonic max
        assertEquals(-55, s1.detections[0].rssi)                 // stronger signal wins
        assertEquals(2_000L, s1.detections[0].lastSeenMs)
    }

    @Test
    fun `upsertDetection confirmation sticks even when a candidate arrives later`() {
        // A confirmed match (candidate=false) should not be downgraded to
        // candidate=true by a later weaker sighting of the same key.
        val s0 = upsertDetection(UiState(),
            det(candidate = false, confidence = 65, rssi = -55))
        val s1 = upsertDetection(s0,
            det(candidate = true, confidence = 45, rssi = -75, lastSeenMs = 2_000L))
        assertEquals(1, s1.detections.size)
        assertFalse("confirmation must stick", s1.detections[0].candidate)
    }

    @Test
    fun `upsertDetection stronger rssi transfers the location fix`() {
        val s0 = upsertDetection(UiState(), det(rssi = -80).copy(
            lat = 37.7749, lon = -122.4194, accuracy = 20f))
        val s1 = upsertDetection(s0, det(rssi = -50, lastSeenMs = 2_000L).copy(
            lat = 37.8000, lon = -122.5000, accuracy = 5f))
        val d = s1.detections[0]
        assertEquals(37.8000, d.lat!!, 1e-6)
        assertEquals(-122.5000, d.lon!!, 1e-6)
        assertEquals(5f, d.accuracy!!, 1e-6f)
    }

    @Test
    fun `upsertDetection separate family creates separate rows on same mac`() {
        // Same MAC can appear on both wifi_2_4ghz and bluetooth_le, or under
        // different families — the key is (mac, protocol, family).
        val s0 = upsertDetection(UiState(),
            det(mac = "aa:bb:cc:dd:ee:ff", family = "flock", protocol = "wifi_2_4ghz"))
        val s1 = upsertDetection(s0,
            det(mac = "aa:bb:cc:dd:ee:ff", family = "raven", protocol = "bluetooth_le"))
        assertEquals(2, s1.detections.size)
    }

    @Test
    fun `upsertDetection caps at MAX_DETECTIONS with LRU eviction`() {
        var s = UiState()
        for (i in 0 until MAX_DETECTIONS + 5) {
            val macBytes = i.toString(16).padStart(6, '0')
            val mac = "aa:bb:cc:${macBytes.substring(0, 2)}:${macBytes.substring(2, 4)}:${macBytes.substring(4, 6)}"
            s = upsertDetection(s, det(mac = mac, lastSeenMs = i.toLong()))
        }
        assertEquals(MAX_DETECTIONS, s.detections.size)
        // Newest 5 (indexes MAX_DETECTIONS..MAX_DETECTIONS+4) all present.
        val latestMs = s.detections.map { it.lastSeenMs }.max()
        assertEquals((MAX_DETECTIONS + 4).toLong(), latestMs)
    }

    // --- upsertUnknown ----------------------------------------------------

    @Test
    fun `upsertUnknown caps at MAX_UNKNOWNS with LRU eviction`() {
        var s = UiState()
        for (i in 0 until MAX_UNKNOWNS + 3) {
            s = upsertUnknown(s, Unknown(
                address = "AA:BB:CC:DD:EE:%02x".format(i),
                rssi = -60, lastSeenMs = i.toLong()))
        }
        assertEquals(MAX_UNKNOWNS, s.unknowns.size)
    }

    // --- filter and feed --------------------------------------------------

    @Test
    fun `filterMatches routes each category`() {
        val camera = det()
        for ((category, filter) in listOf(
            "police" to DetectionFilter.Police, "camera" to DetectionFilter.Cameras,
            "drone" to DetectionFilter.Drones, "tracker" to DetectionFilter.Trackers,
            "glasses" to DetectionFilter.Glasses)) {
            val d = camera.copy(category = category)
            assertTrue(filterMatches(d, DetectionFilter.All))
            assertTrue("$category", filterMatches(d, filter))
        }
        assertFalse(filterMatches(camera, DetectionFilter.Drones))
    }

    @Test
    fun `detect_tick never overrides the app's own count of targets`() {
        val s0 = upsertDetection(UiState(), det())
        val s1 = reduceUi(s0, event("detect_tick", """{"hits":0,"elapsed":3}"""))
        assertEquals(1, s1.hits)
    }

    @Test
    fun `upsert keeps the loudest signal but remembers the newest`() {
        val s0 = upsertDetection(UiState(), det(rssi = -50).copy(lastRssi = -50))
        val s1 = upsertDetection(s0, det(rssi = -80, lastSeenMs = 2_000L).copy(lastRssi = -80))
        assertEquals(-50, s1.detections[0].rssi)
        assertEquals(-80, s1.detections[0].lastRssi)
    }

    @Test
    fun `feed orders newest first and filters`() {
        val s = UiState().let { upsertDetection(it, det(mac = "01:00:00:00:00:01", lastSeenMs = 100L)) }
            .let { upsertDetection(it, det(mac = "02:00:00:00:00:02", family = "raven",
                protocol = "bluetooth_le", lastSeenMs = 200L)) }
            .let { upsertDetection(it, det(mac = "03:00:00:00:00:03", lastSeenMs = 300L)) }
        val newestFirst = s.feed().map { it.mac }
        assertEquals(listOf("03:00:00:00:00:03", "02:00:00:00:00:02", "01:00:00:00:00:01"),
            newestFirst)
        assertTrue(s.feed(DetectionFilter.Drones).isEmpty())
    }

    // --- confidenceName mapping (mirror of flock-cube models.cpp) ---------

    @Test
    fun `confidenceName mapping matches flock-cube`() {
        assertEquals("LOW", confidenceName(39))
        assertEquals("MEDIUM", confidenceName(40))
        assertEquals("MEDIUM", confidenceName(69))
        assertEquals("HIGH", confidenceName(70))
        assertEquals("HIGH", confidenceName(84))
        assertEquals("CERTAIN", confidenceName(85))
        assertEquals("CERTAIN", confidenceName(100))
    }

    // --- Destinations enum stability --------------------------------------

    @Test
    fun `four tabs`() {
        assertEquals(listOf("RADAR", "FEED", "LEARN", "MORE"),
            Destination.entries.map { it.name })
    }

    @Test
    fun `distance is shown in metres then kilometres, only with both positions`() {
        val here = UiState(gps = GpsFix(40.0, -105.0, 5f, 0L))
        assertEquals("110 m", here.distanceLabel(det().copy(lat = 40.001, lon = -105.0)))
        assertEquals("1.1 km", here.distanceLabel(det().copy(lat = 40.01, lon = -105.0)))
        assertNull(here.distanceLabel(det()))
        assertNull(UiState().distanceLabel(det().copy(lat = 40.0, lon = -105.0)))
    }

    @Test
    fun `a drone's own reported position wins over where we heard it`() {
        val here = UiState(gps = GpsFix(40.0, -105.0, 5f, 0L))
        val drone = det().copy(lat = 40.0, lon = -105.0, droneLat = 40.001, droneLon = -105.0)
        assertEquals("110 m", here.distanceLabel(drone))
    }

    @Test
    fun `rows hold their place when a target is heard again`() {
        val s = UiState()
            .let { upsertDetection(it, det(mac = "01:00:00:00:00:01", lastSeenMs = 100L)) }
            .let { upsertDetection(it, det(mac = "02:00:00:00:00:02", lastSeenMs = 200L)) }
            .let { upsertDetection(it, det(mac = "01:00:00:00:00:01", lastSeenMs = 900L)) }
        assertEquals(listOf("02:00:00:00:00:02", "01:00:00:00:00:01"), s.feed().map { it.mac })
    }

    @Test
    fun `surer matches are listed above weaker ones`() {
        val s = UiState()
            .let { upsertDetection(it, det(mac = "01:00:00:00:00:01", lastSeenMs = 100L)) }
            .let { upsertDetection(it,
                det(mac = "02:00:00:00:00:02", lastSeenMs = 200L).copy(evidence = "candidate")) }
        assertEquals(listOf("01:00:00:00:00:01", "02:00:00:00:00:02"), s.feed().map { it.mac })
    }

    @Test
    fun `a preflight that never ran says how to allow root`() {
        val s = preflightFinished(UiState())
        assertEquals(false, s.preflightOk)
        assertEquals("root access", s.checks.single().name)
        assertFalse(s.checks.single().ok)
        assertTrue(s.checks.single().detail.contains("Superuser"))
    }

    @Test
    fun `a preflight that reported is left alone`() {
        val s = UiState(preflightOk = true)
        assertEquals(s, preflightFinished(s))
    }

    @Test
    fun `a restore with no network to join is not reported as a failure`() {
        val s = reduceUi(UiState(), event("restore_complete",
            """{"connected":false,"ok":false,"states":["monitor_disabled",""" +
                """"interface_up","supplicant_restarted","restoration_incomplete"]}"""))
        assertEquals("Wi-Fi is back on, not connected to a network", s.statusLine)
    }

    @Test
    fun `a wifi target with the placeholder reading has no signal`() {
        assertFalse(det(rssi = -100).copy(lastRssi = -100).hasSignal)
        assertTrue(det(rssi = -60).copy(lastRssi = -60).hasSignal)
        assertTrue(det(protocol = "bluetooth_le", rssi = -100).copy(lastRssi = -100).hasSignal)
    }
}
