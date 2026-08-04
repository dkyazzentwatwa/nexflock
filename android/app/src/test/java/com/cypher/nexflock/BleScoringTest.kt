package com.cypher.nexflock

import com.cypher.nexflock.ui.state.GpsFix
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class BleScoringTest {

    private fun catalog(): Catalog =
        Catalog.fromStream(File("src/main/assets/catalog.json").inputStream())

    // --- Hits -------------------------------------------------------------

    @Test
    fun `flock name in advert is a confirmed Hit`() {
        val r = BleScoring.classify(
            catalog = catalog(),
            address = "11:22:33:44:55:66",
            name = "Flock-Beacon-1",
            serviceUuids = "",
            manufacturerHex = "",
            rssi = -60, nowMs = 1_000L,
        ) as BleScoring.Classified.Hit
        val d = r.detection
        assertEquals("bluetooth_le", d.protocol)
        assertEquals("flock", d.family)
        assertFalse(d.candidate)
        assertEquals("medium", d.evidence)
        assertEquals(45, d.confidence)
    }

    @Test
    fun `flock manufacturer + tn serial is a High Hit at 100 after multi-signal bump`() {
        // Manufacturer 0x09c8 alone = 60. Adding "TN" serial marker upgrades
        // to +80 and sets tnSerial. Plus a flock name = another signal, so
        // +20 multi-method: 80 + 45 + 20 = 145 → capped at 100.
        val r = BleScoring.classify(
            catalog = catalog(),
            address = "aa:bb:cc:dd:ee:ff",
            name = "FS ext battery",     // flock_name
            serviceUuids = "",
            manufacturerHex = "c8 09 54 4e 00",   // 09c8 + "TN"
            rssi = -40, nowMs = 2_000L,
        ) as BleScoring.Classified.Hit
        val d = r.detection
        assertEquals("flock", d.family)
        assertEquals(100, d.confidence)
        assertEquals("high", d.evidence)
        assertFalse(d.candidate)
    }

    @Test
    fun `raven 3 UUIDs → High raven Hit at 90`() {
        val r = BleScoring.classify(
            catalog = catalog(),
            address = "11:22:33:44:55:66",
            name = "",
            serviceUuids = "0000180a,00003100,00003200",
            manufacturerHex = "",
            rssi = -70, nowMs = 3_000L,
        ) as BleScoring.Classified.Hit
        assertEquals("raven", r.detection.family)
        assertEquals(90, r.detection.confidence)
        assertEquals("high", r.detection.evidence)
    }

    @Test
    fun `axon name is always Candidate even with a Flock signal alongside`() {
        val r = BleScoring.classify(
            catalog = catalog(),
            address = "11:22:33:44:55:66",
            name = "Axon Body 3 + flock keyword",
            serviceUuids = "",
            manufacturerHex = "",
            rssi = -60, nowMs = 4_000L,
        ) as BleScoring.Classified.Hit
        // Axon-clobber invariant: family=axon, candidate=true regardless.
        assertEquals("axon", r.detection.family)
        assertTrue(r.detection.candidate)
        assertEquals("candidate", r.detection.evidence)
    }

    // --- Miss + Unknown ---------------------------------------------------

    @Test
    fun `random advert becomes Unknown when nothing matches`() {
        val r = BleScoring.classify(
            catalog = catalog(),
            address = "11:22:33:44:55:66",
            name = "Coffee Beans",
            serviceUuids = "0000abcd,0000cafe",
            manufacturerHex = "",
            rssi = -80, nowMs = 5_000L,
        ) as BleScoring.Classified.Miss
        assertEquals("11:22:33:44:55:66", r.unknown.address)
        assertEquals("Coffee Beans", r.unknown.name)
        assertEquals(-80, r.unknown.rssi)
    }

    // --- GPS attach -------------------------------------------------------

    @Test
    fun `hit carries geotag when a fix is provided`() {
        val fix = GpsFix(lat = 37.7749, lon = -122.4194, accuracy = 8f, time = 0L)
        val r = BleScoring.classify(
            catalog = catalog(),
            address = "11:22:33:44:55:66",
            name = "Flock",
            serviceUuids = "",
            manufacturerHex = "",
            rssi = -50, nowMs = 6_000L,
            fix = fix,
        ) as BleScoring.Classified.Hit
        assertEquals(37.7749, r.detection.lat!!, 1e-6)
        assertEquals(-122.4194, r.detection.lon!!, 1e-6)
        assertEquals(8f, r.detection.accuracy!!, 1e-6f)
    }

    // --- Helpers ----------------------------------------------------------

    @Test
    fun `uuidsToString lowercases and comma-joins`() {
        assertEquals("0000180a,00003100",
            BleScoring.uuidsToString(listOf("0000180A", "00003100")))
    }

    @Test
    fun `manufacturerToHex encodes company id in little-endian and appends payload`() {
        // Flock company id 0x09c8 → little-endian "c8 09"; payload bytes appended.
        assertEquals("c8 09 54 4e",
            BleScoring.manufacturerToHex(0x09c8, byteArrayOf(0x54, 0x4e)))
    }

    @Test
    fun `manufacturerToHex handles null and empty payload`() {
        assertEquals("c8 09", BleScoring.manufacturerToHex(0x09c8, null))
        assertEquals("c8 09", BleScoring.manufacturerToHex(0x09c8, byteArrayOf()))
    }
}
