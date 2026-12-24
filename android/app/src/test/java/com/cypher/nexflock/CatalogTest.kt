package com.cypher.nexflock

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Parity test: Catalog.kt must score every row of catalog_golden.json exactly as
 * catalog.py does. The golden file is written by test_nexflock.py, so run
 * `python3 -m unittest` in the repo root first.
 */
class CatalogTest {

    private fun catalog(): Catalog =
        Catalog.fromStream(File("src/main/assets/catalog.json").inputStream())

    private fun golden() =
        JSONObject(File("src/test/resources/catalog_golden.json").readText())

    private fun JSONArray?.strings(): List<String> =
        if (this == null) emptyList() else (0 until length()).map { getString(it) }

    private fun pairs(a: JSONArray?): List<JSONArray> =
        if (a == null) emptyList() else (0 until a.length()).map { a.getJSONArray(it) }

    private fun sighting(o: JSONObject) = Sighting(
        transport = o.getString("transport"),
        mac = o.optString("mac"),
        ssid = o.optString("ssid"),
        name = o.optString("name"),
        mfg = pairs(o.optJSONArray("mfg")).map { it.getInt(0) to it.getString(1) },
        serviceUuids = o.optJSONArray("service_uuids").strings(),
        serviceData = pairs(o.optJSONArray("service_data"))
            .map { it.getString(0) to it.getString(1) },
        vendorIes = o.optJSONArray("vendor_ies").strings(),
        wildcardProbe = o.optBoolean("wildcard_probe"),
        rssi = o.optInt("rssi", -100),
    )

    @Test
    fun `catalog loads with every category`() {
        val c = catalog()
        assertEquals("nexflock-2", c.version)
        assertEquals(setOf("police", "camera", "drone", "tracker", "glasses"),
            c.categories.map { it.id }.toSet())
        assertTrue(c.rules.size > 30)
    }

    @Test
    fun `every python golden row scores the same in kotlin`() {
        val c = catalog()
        val g = golden()
        assertEquals(c.version, g.getString("catalog_version"))
        assertEquals(c.hash, g.getString("catalog_hash"))
        val cases = g.getJSONArray("cases")
        for (i in 0 until cases.length()) {
            val case = cases.getJSONObject(i)
            val name = case.getString("name")
            val got = c.evaluate(sighting(case.getJSONObject("input")))
            if (case.isNull("expected")) {
                assertNull("$name → $got", got)
                continue
            }
            val e = case.getJSONObject("expected")
            checkNotNull(got) { "$name matched nothing" }
            assertEquals("$name category", e.getString("category"), got.category)
            assertEquals("$name family", e.getString("family"), got.family)
            assertEquals("$name strength", e.getString("strength"), got.strength)
            assertEquals("$name confidence", e.getInt("confidence"), got.confidence)
            assertEquals("$name ids", e.getString("signature_ids"), got.signatureIds)
        }
    }
}
