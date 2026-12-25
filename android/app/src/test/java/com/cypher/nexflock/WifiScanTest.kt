package com.cypher.nexflock

import com.cypher.nexflock.ui.state.GpsFix
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class WifiScanTest {

    private val catalog = Catalog.fromJson(File("src/main/assets/catalog.json").readText())

    @Test
    fun `frequency maps to channel on every band`() {
        assertEquals(1, WifiScan.channelOf(2412))
        assertEquals(11, WifiScan.channelOf(2462))
        assertEquals(14, WifiScan.channelOf(2484))
        assertEquals(36, WifiScan.channelOf(5180))
        assertEquals(1, WifiScan.channelOf(5955))
        assertEquals(0, WifiScan.channelOf(0))
    }

    @Test
    fun `Android's placeholder names are treated as no name`() {
        assertEquals("", WifiScan.cleanSsid(null))
        assertEquals("", WifiScan.cleanSsid("<unknown ssid>"))
        assertEquals("Flock-A1B2C3", WifiScan.cleanSsid("Flock-A1B2C3"))
    }

    @Test
    fun `a scanned Flock hotspot becomes a geotagged detection`() {
        val det = WifiScan.detect(catalog, "AA:BB:CC:DD:EE:FF", "Flock-A1B2C3", -60, 2437,
            emptyList(), nowMs = 5L, fix = GpsFix(1.0, 2.0, 3f, 0L))
        assertNotNull(det)
        assertEquals("Strong", det!!.strength)
        assertEquals("wifi_2_4ghz", det.protocol)
        assertEquals(6, det.channel)
        assertEquals("aa:bb:cc:dd:ee:ff", det.mac)
        assertEquals(1.0, det.lat!!, 1e-9)
    }

    @Test
    fun `an ordinary network is ignored`() {
        assertEquals(null, WifiScan.detect(catalog, "aa:bb:cc:dd:ee:ff", "Flock-Guest", -60,
            5180, emptyList(), nowMs = 5L, fix = null))
    }

    @Test
    fun `a drone's Wi-Fi element is decoded`() {
        // Location message: type 1, lat and lon at bytes 5..12, 40.0 and -105.0.
        val location = "10" + "00000000" + "0084d717" + "80456ac1" + "0".repeat(24)
        val det = WifiScan.detect(catalog, "aa:bb:cc:dd:ee:ff", "", -70, 5180,
            listOf("fa0bbc0d00f21901" + location), nowMs = 5L, fix = null)!!
        assertEquals("drone", det.category)
        assertEquals("wifi_5ghz", det.protocol)
        assertEquals(40.0, det.droneLat!!, 1e-6)
    }

    @Test
    fun `only results newer than the last one count`() {
        val fresh = FreshResults()
        fresh.reset(1_000L)
        assertFalse(fresh.isNew("a", 900L))        // cached from before the scan
        assertTrue(fresh.isNew("a", 1_100L))
        assertFalse(fresh.isNew("a", 1_100L))      // same beacon delivered again
        assertTrue(fresh.isNew("a", 1_200L))
    }
}
