package com.cypher.nexflock

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Parity test — asserts Catalog.kt loads assets/catalog.json cleanly and that
 * every scoring row from Python's catalog_golden.json matches Kotlin's
 * scoreBle output. Golden file is written by
 * nexflock/test_nexflock.py::TestKotlinGolden::test_writes_golden_for_kotlin
 * (run `cd nexflock && python3 -m unittest` before this test).
 */
class CatalogTest {

    private fun assetsCatalog(): Catalog {
        // Gradle sets cwd to `app/` for unit tests. Path is relative from there.
        val f = File("src/main/assets/catalog.json")
        assertTrue("Missing $f — did you copy catalog.json into assets?",
            f.exists())
        return Catalog.fromStream(f.inputStream())
    }

    private fun goldenJson(): JSONObject {
        val f = File("src/test/resources/catalog_golden.json")
        assertTrue("Missing $f — regenerate with `cd nexflock && python3 -m unittest`",
            f.exists())
        return JSONObject(f.readText())
    }

    // --- data-integrity mirror of Python's TestCatalogData ----------------

    @Test
    fun `assets catalog loads with expected version and hash`() {
        val c = assetsCatalog()
        assertEquals("nexflock-1", c.version)
        assertEquals("nexflock-v1-passive", c.hash)
    }

    @Test
    fun `entries table has the 8 canonical signature ids`() {
        val ids = assetsCatalog().entries.map { it.id }.toSet()
        assertEquals(setOf(
            "wifi.oui.flock",
            "wifi.ssid.flock_format",
            "wifi.probe.wildcard",
            "ble.name.flock",
            "ble.manufacturer.flock",
            "ble.uuid.raven",
            "ble.name.axon_candidate",
            "ble.name.public_safety_candidate",
        ), ids)
    }

    @Test
    fun `axon entry stays candidate`() {
        val axon = assetsCatalog().entries.first { it.id == "ble.name.axon_candidate" }
        assertEquals("candidate", axon.tier)
        assertEquals("axon", axon.family)
    }

    // --- matchers ---------------------------------------------------------

    @Test
    fun `matchWifiOui hits the flock-registered oui b4-1e-52`() {
        val c = assetsCatalog()
        val mac = byteArrayOf(0xb4.toByte(), 0x1e, 0x52, 0xaa.toByte(), 0xbb.toByte(), 0xcc.toByte())
        assertTrue(c.matchWifiOui(mac))
        assertTrue(c.matchWifiOuiText("B4:1E:52:AA:BB:CC"))
    }

    @Test
    fun `matchWifiOui rejects group-local addresses`() {
        val c = assetsCatalog()
        val mac = byteArrayOf(0x01, 0xcd.toByte(), 0xef.toByte(), 0x12, 0x34, 0x56)
        assertFalse(c.matchWifiOui(mac))
    }

    @Test
    fun `raven uuid count is case-insensitive`() {
        val c = assetsCatalog()
        assertEquals(3, c.countRavenUuids("0000180A,00003100,00003200"))
        assertEquals(0, c.countRavenUuids(""))
    }

    @Test
    fun `manufacturer tn serial flag flips correctly`() {
        val c = assetsCatalog()
        val (hitA, tnA) = c.matchManufacturer("c8 09 aa bb")
        assertTrue(hitA); assertFalse(tnA)
        val (hitB, tnB) = c.matchManufacturer("54 4e ff")
        assertTrue(hitB); assertTrue(tnB)
    }

    // --- cross-language parity via golden JSON ---------------------------

    @Test
    fun `ble scoring matches every python golden row`() {
        val c = assetsCatalog()
        val g = goldenJson()
        // The Python golden file also stamps catalog_version + catalog_hash
        // so if either side drifts, this fires the loudest.
        assertEquals("golden was written against a different catalog",
            c.version, g.getString("catalog_version"))
        assertEquals("golden was written against a different catalog hash",
            c.hash, g.getString("catalog_hash"))

        val cases = g.getJSONArray("ble")
        for (i in 0 until cases.length()) {
            val case = cases.getJSONObject(i)
            val input = case.getJSONObject("input")
            val r = c.scoreBle(
                flockOui = input.optBoolean("flock_oui", false),
                flockName = input.optBoolean("flock_name", false),
                numericName = input.optBoolean("numeric_name", false),
                manufacturer = input.optBoolean("manufacturer", false),
                tnSerial = input.optBoolean("tn_serial", false),
                ravenUuidCount = input.optInt("raven_uuid_count", 0),
                axon = input.optBoolean("axon", false),
                other = input.optBoolean("other", false),
                rssi = input.optInt("rssi", -100),
            )
            if (case.has("expected_confidence")) {
                assertEquals("row $i: $case → $r",
                    case.getInt("expected_confidence"), r.confidence)
                continue
            }
            val expected = case.getJSONObject("expected")
            if (expected.has("confidence")) {
                assertEquals("row $i confidence", expected.getInt("confidence"), r.confidence)
            }
            if (expected.has("family")) {
                assertEquals("row $i family", expected.getString("family"), r.family)
            }
            if (expected.has("candidate")) {
                assertEquals("row $i candidate", expected.getBoolean("candidate"), r.candidate)
            }
            if (expected.has("evidence")) {
                assertEquals("row $i evidence", expected.getString("evidence"), r.evidence)
            }
        }
    }

    @Test
    fun `axon always clobbers family even after flock or raven`() {
        // Load-bearing invariant — asserted directly on Kotlin, not just via
        // golden, so a regression is unambiguous.
        val c = assetsCatalog()
        val r1 = c.scoreBle(flockName = true, axon = true)
        assertEquals("axon", r1.family)
        assertTrue(r1.candidate)
        val r2 = c.scoreBle(ravenUuidCount = 3, axon = true)
        assertEquals("axon", r2.family)
        assertTrue(r2.candidate)
    }
}
