package com.cypher.nexflock

import com.cypher.nexflock.ui.state.GpsFix
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class BleScoringTest {

    private val catalog: Catalog =
        Catalog.fromStream(File("src/main/assets/catalog.json").inputStream())

    private fun uuid(short: String) = "0000$short-0000-1000-8000-00805f9b34fb"

    private fun classify(
        name: String = "", uuids: List<String> = emptyList(),
        serviceData: List<Pair<String, String>> = emptyList(),
        mfg: List<Pair<Int, String>> = emptyList(), fix: GpsFix? = null,
    ) = BleScoring.classify(
        catalog = catalog, address = "11:22:33:44:55:66", name = name,
        serviceUuids = uuids, serviceData = serviceData, mfg = mfg,
        rssi = -60, nowMs = 1_000L, fix = fix)

    @Test
    fun `raven hit carries category label and live signal`() {
        val d = (classify(uuids = listOf(uuid("3100"))) as BleScoring.Classified.Hit).detection
        assertEquals("camera", d.category)
        assertEquals("raven", d.family)
        assertEquals("Raven gunshot sensor", d.label)
        assertEquals(-60, d.lastRssi)
        assertEquals("Likely", d.strength)
        assertFalse(d.candidate)
    }

    @Test
    fun `ordinary device information service is only an unknown`() {
        val r = classify(uuids = listOf(uuid("180a")))
        assertTrue(r is BleScoring.Classified.Miss)
    }

    @Test
    fun `drone hit decodes the reported position`() {
        val message = "10" + "00".repeat(4) + RemoteIdTest.le(377_700_000) +
            RemoteIdTest.le(-1_224_100_000) + "00".repeat(12)
        val d = (classify(serviceData = listOf(uuid("fffa") to "0d01$message"))
            as BleScoring.Classified.Hit).detection
        assertEquals("drone", d.category)
        assertEquals(37.77, d.droneLat!!, 1e-6)
        assertEquals(-122.41, d.droneLon!!, 1e-6)
    }

    @Test
    fun `hit carries geotag when a fix is provided`() {
        val fix = GpsFix(lat = 37.7749, lon = -122.4194, accuracy = 8f, time = 0L)
        val d = (classify(name = "FS Ext Battery", fix = fix)
            as BleScoring.Classified.Hit).detection
        assertEquals(37.7749, d.lat!!, 1e-6)
        assertEquals(-122.4194, d.lon!!, 1e-6)
    }
}
