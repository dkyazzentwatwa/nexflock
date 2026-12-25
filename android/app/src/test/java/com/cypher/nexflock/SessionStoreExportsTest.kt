package com.cypher.nexflock

import com.cypher.nexflock.ui.state.Detection
import com.cypher.nexflock.ui.state.GpsFix
import com.cypher.nexflock.ui.state.Unknown
import com.cypher.nexflock.ui.state.detectionsJsonl
import com.cypher.nexflock.ui.state.gpx
import com.cypher.nexflock.ui.state.kml
import com.cypher.nexflock.ui.state.wigleCsv
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File

class SessionStoreExportsTest {

    private lateinit var tmp: File
    private lateinit var store: SessionStore

    @Before
    fun setUp() {
        tmp = File.createTempFile("nexflock-sessions", ".json").apply { delete() }
        store = SessionStore(tmp)
    }

    @After
    fun tearDown() { tmp.delete() }

    private fun det(mac: String = "aa:bb:cc:11:22:33", family: String = "flock",
                     protocol: String = "wifi_2_4ghz", confidence: Int = 65,
                     candidate: Boolean = false, ssid: String = "flock-a1b2c3",
                     lat: Double? = 37.7749, lon: Double? = -122.4194,
                     lastSeenMs: Long = 1_000L): Detection =
        Detection(mac = mac, protocol = protocol, family = family,
            method = "wifi_ssid_format", signatureIds = "wifi.ssid.flock_format",
            ssid = ssid, evidence = "high", confidence = confidence,
            candidate = candidate, rssi = -55, channel = 6, frequency = 2437,
            firstSeenMs = lastSeenMs, lastSeenMs = lastSeenMs, hits = 3,
            lat = lat, lon = lon, accuracy = if (lat != null) 8f else null)

    private fun session(id: Long, dets: List<Detection> = listOf(det()),
                         track: List<GpsFix> = emptyList()): SavedSession =
        SavedSession(id = id, startedAt = id, endedAt = id + 60_000,
            catalogVersion = "nexflock-1", catalogHash = "nexflock-v1-passive",
            channels = listOf(1, 6, 11), parkChannel = null,
            detections = dets, unknowns = emptyList(), track = track)

    @Test
    fun `past runs are described in plain words`() {
        val dets = listOf(det(), det(mac = "aa:bb:cc:44:55:66", candidate = true, lat = null, lon = null))
        val rooted = session(1L, dets)
        assertEquals("Rooted scan · 1 min", rooted.howLine())
        assertEquals("Standard scan · 1 min", rooted.copy(channels = emptyList()).howLine())
        assertEquals("Wi-Fi channel 6 only · 45 s",
            rooted.copy(parkChannel = 6, endedAt = 45_001L).howLine())
        assertEquals("2 found · 1 likely or strong · 1 possible · 1 on the map", rooted.foundLine())
    }

    // --- SessionStore round-trips -----------------------------------------

    @Test
    fun `category label and drone position survive a reload`() {
        store.add(session(5_000L, listOf(det().copy(category = "drone",
            label = "Drone (Remote ID)", droneId = "ABC", droneLat = 1.5,
            droneLon = 2.5, operatorLat = 3.5, operatorLon = 4.5, lastRssi = -61))))
        val d = store.load().first().detections.first()
        assertEquals("drone", d.category)
        assertEquals("Drone (Remote ID)", d.label)
        assertEquals("ABC", d.droneId)
        assertEquals(1.5, d.droneLat!!, 1e-9)
        assertEquals(4.5, d.operatorLon!!, 1e-9)
        assertEquals(-61, d.lastRssi)
    }

    @Test
    fun `add then load round-trips the session`() {
        val s = session(1_000L)
        store.add(s)
        val loaded = store.load()
        assertEquals(1, loaded.size)
        assertEquals(1_000L, loaded[0].id)
        assertEquals(1, loaded[0].detections.size)
        assertEquals("flock-a1b2c3", loaded[0].detections[0].ssid)
        assertEquals("nexflock-1", loaded[0].catalogVersion)
    }

    @Test
    fun `load returns empty list when file missing`() {
        assertTrue(store.load().isEmpty())
    }

    @Test
    fun `add preserves detection candidate flag and evidence tier`() {
        val d = det(candidate = true, family = "axon").copy(evidence = "candidate")
        store.add(session(2_000L, listOf(d)))
        val loaded = store.load()
        assertTrue(loaded[0].detections[0].candidate)
        assertEquals("candidate", loaded[0].detections[0].evidence)
    }

    @Test
    fun `delete removes by id and keeps the others`() {
        store.add(session(1_000L))
        store.add(session(2_000L))
        store.delete(1_000L)
        val loaded = store.load()
        assertEquals(1, loaded.size)
        assertEquals(2_000L, loaded[0].id)
    }

    @Test
    fun `newest-first ordering`() {
        store.add(session(1_000L))
        store.add(session(3_000L))
        store.add(session(2_000L))
        val loaded = store.load()
        assertEquals(listOf(3_000L, 2_000L, 1_000L), loaded.map { it.id })
    }

    @Test
    fun `adoptable returns newest within window`() {
        val now = 10_000_000L
        val recent = session(now - 60_000L)   // 1 min ago
        val old = session(now - 25L * 60 * 60 * 1000L)  // 25h ago
        store.add(old); store.add(recent)
        val adopted = store.adoptable(now, windowMs = 6 * 60 * 60 * 1000L)
        assertNotNull(adopted)
        assertEquals(recent.id, adopted!!.id)
    }

    @Test
    fun `adoptable returns null when none within window`() {
        val now = 10_000_000L
        val old = session(now - 25L * 60 * 60 * 1000L)
        store.add(old)
        assertNull(store.adoptable(now, windowMs = 6 * 60 * 60 * 1000L))
    }

    @Test
    fun `unknowns and track round-trip`() {
        val u = Unknown(address = "de:ad:be:ef:00:11", rssi = -70,
            name = "Random", manufacturer = "", serviceUuids = "",
            lastSeenMs = 500L)
        val track = listOf(
            GpsFix(37.7, -122.4, 5f, 1_000L),
            GpsFix(37.71, -122.41, 5f, 2_000L),
        )
        store.add(session(5_000L).copy(unknowns = listOf(u), track = track))
        val loaded = store.load()
        assertEquals(1, loaded[0].unknowns.size)
        assertEquals("de:ad:be:ef:00:11", loaded[0].unknowns[0].address)
        assertEquals(2, loaded[0].track.size)
        assertEquals(37.7, loaded[0].track[0].lat, 1e-6)
    }

    // --- KML export -------------------------------------------------------

    @Test
    fun `kml emits one placemark per located detection`() {
        val out = kml(listOf(det(), det(mac = "22:22:22:22:22:22", lat = null, lon = null)))
        // Only the geotagged detection lands in KML.
        assertEquals(1, out.split("<Placemark>").size - 1)
        assertTrue(out.contains("<name>flock-a1b2c3</name>"))
        assertTrue(out.contains("-122.4194,37.7749"))
    }

    @Test
    fun `kml appends a track linestring when 2 plus fixes`() {
        val track = listOf(GpsFix(37.7, -122.4, 5f, 1L),
                            GpsFix(37.71, -122.41, 5f, 2L))
        val out = kml(emptyList(), track)
        assertTrue(out.contains("<LineString>"))
        assertTrue(out.contains("-122.4,37.7,0"))
    }

    @Test
    fun `kml escapes xml special chars in ssid`() {
        val out = kml(listOf(det(ssid = "flock<a&b>c")))
        assertTrue(out.contains("flock&lt;a&amp;b&gt;c"))
        assertFalse(out.contains("flock<a&b>c"))
    }

    // --- GPX export -------------------------------------------------------

    @Test
    fun `gpx emits wpt per located detection and trkseg for track`() {
        val out = gpx(listOf(det()), listOf(
            GpsFix(37.7, -122.4, 5f, 1L), GpsFix(37.71, -122.41, 5f, 2L)))
        assertTrue(out.contains("<wpt lat=\"37.7749\" lon=\"-122.4194\">"))
        assertTrue(out.contains("<trkseg>"))
        assertTrue(out.contains("<trkpt lat=\"37.7\" lon=\"-122.4\">"))
    }

    // --- WiGLE CSV --------------------------------------------------------

    @Test
    fun `wigle csv header is standard and one row per detection`() {
        val out = wigleCsv(listOf(det(), det(mac = "bb:bb:bb:bb:bb:bb",
            protocol = "bluetooth_le", ssid = "", family = "raven")))
        val lines = out.lines().filter { it.isNotEmpty() }
        assertTrue(lines[0].startsWith("WigleWifi-1.4,"))
        assertTrue(lines[1].startsWith("MAC,SSID,AuthMode,"))
        assertEquals(4, lines.size)   // header + column-header + 2 rows
        assertTrue(lines[2].contains("aa:bb:cc:11:22:33"))
        assertTrue(lines[2].endsWith(",WIFI"))
        assertTrue(lines[3].endsWith(",BLE"))
    }

    @Test
    fun `wigle csv escapes commas and quotes in ssid`() {
        val out = wigleCsv(listOf(det(ssid = "spooky, \"scary\" ssid")))
        assertTrue(out.contains("\"spooky, \"\"scary\"\" ssid\""))
    }

    // --- Detections JSONL -------------------------------------------------

    @Test
    fun `detectionsJsonl emits one valid JSON object per line`() {
        val out = detectionsJsonl(listOf(det(),
            det(mac = "22:22:22:22:22:22", family = "raven", protocol = "bluetooth_le")))
        val lines = out.lines().filter { it.isNotEmpty() }
        assertEquals(2, lines.size)
        val o1 = JSONObject(lines[0])
        assertEquals("aa:bb:cc:11:22:33", o1.optString("mac"))
        assertEquals("flock", o1.optString("family"))
        assertEquals("wifi_ssid_format", o1.optString("method"))
        val o2 = JSONObject(lines[1])
        assertEquals("raven", o2.optString("family"))
    }
}
