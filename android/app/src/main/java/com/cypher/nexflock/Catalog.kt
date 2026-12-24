package com.cypher.nexflock

import org.json.JSONArray
import org.json.JSONObject
import java.io.InputStream

/** One Wi-Fi or Bluetooth observation, before scoring. Hex strings are lowercase. */
data class Sighting(
    val transport: String,                  // "wifi" | "ble"
    val mac: String = "",
    val ssid: String = "",
    val name: String = "",
    val mfg: List<Pair<Int, String>> = emptyList(),            // companyId, data
    val serviceUuids: List<String> = emptyList(),
    val serviceData: List<Pair<String, String>> = emptyList(), // uuid, data
    val vendorIes: List<String> = emptyList(),
    val wildcardProbe: Boolean = false,
    val rssi: Int = -100,
)

data class Match(
    val category: String,
    val family: String,
    val strength: String,                   // "possible" | "likely" | "strong"
    val confidence: Int,
    val evidence: String,
    val candidate: Boolean,
    val method: String,
    val signatureIds: String,
    val label: String,
)

/**
 * Kotlin evaluator for catalog.json, the twin of catalog.py. Parity is checked
 * against catalog_golden.json by CatalogTest.
 */
class Catalog(json: JSONObject) {
    val version: String = json.optString("version")
    val hash: String = json.optString("hash")
    val sources: List<String> = json.optJSONArray("sources").strings()

    data class Category(val id: String, val title: String, val what: String, val not: String)

    data class Rule(
        val id: String, val category: String, val family: String, val kind: String,
        val values: List<String>, val strength: String, val label: String,
        val explain: String, val data: Regex?, val minMatches: Int, val transport: String?,
    )

    val categories: List<Category> = json.optJSONArray("categories").objects().map {
        Category(it.getString("id"), it.getString("title"), it.getString("what"), it.getString("not"))
    }

    val rules: List<Rule> = json.optJSONArray("rules").objects().map {
        Rule(
            id = it.getString("id"), category = it.getString("category"),
            family = it.getString("family"), kind = it.getString("kind"),
            values = it.optJSONArray("values").strings(),
            strength = it.getString("strength"), label = it.getString("label"),
            explain = it.getString("explain"),
            data = it.optString("data").takeIf { d -> d.isNotEmpty() }?.let(::Regex),
            minMatches = it.optInt("min_matches", 1),
            transport = it.optString("transport").takeIf { t -> t.isNotEmpty() },
        )
    }

    // Compiled once: Bluetooth adverts arrive many times a second.
    private val patterns: Map<String, List<Regex>> = rules
        .filter { it.kind == "ssid" || it.kind == "ble_name" }
        .associate { r -> r.id to r.values.map { Regex(it, RegexOption.IGNORE_CASE) } }

    private val prefixes: Map<String, List<String>> = rules
        .filter { it.kind == "mac_prefix" || it.kind == "wildcard_probe" }
        .associate { r -> r.id to r.values.map(::hexMac) }

    private val companies: Map<String, Set<Int>> = rules
        .filter { it.kind == "company_id" }
        .associate { r -> r.id to r.values.map { it.toInt() }.toSet() }

    fun ruleFor(signatureIds: String): Rule? {
        val ids = signatureIds.split("+").toSet()
        return rules.filter { it.id in ids }.maxByOrNull { rank(it.strength) }
    }

    fun evaluate(s: Sighting): Match? {
        val matched = rules.filter { matches(it, s) }
        if (matched.isEmpty()) return null
        var best = matched[0]
        for (r in matched) if (rank(r.strength) > rank(best.strength)) best = r
        val same = matched.filter { it.family == best.family }
        var rank = rank(best.strength)
        if (rank == 2 && same.filter { rank(it.strength) >= 2 }.map { it.kind }.toSet().size >= 2) {
            rank = 3                        // two independent kinds of evidence
        }
        var confidence = when (rank) { 3 -> 85; 2 -> 65; else -> 40 }
        if (s.rssi > -50) confidence = minOf(100, confidence + 10)
        return Match(
            category = best.category, family = best.family,
            strength = when (rank) { 3 -> "strong"; 2 -> "likely"; else -> "possible" },
            confidence = confidence,
            evidence = when (rank) { 3 -> "high"; 2 -> "medium"; else -> "candidate" },
            candidate = rank == 1,
            method = same.map { it.kind }.distinct().joinToString("+"),
            signatureIds = same.joinToString("+") { it.id },
            label = best.label,
        )
    }

    private fun matches(rule: Rule, s: Sighting): Boolean {
        if (rule.transport != null && rule.transport != s.transport) return false
        return when (rule.kind) {
            "mac_prefix" -> prefixHit(rule, s.mac)
            "wildcard_probe" -> s.wildcardProbe && prefixHit(rule, s.mac)
            "ssid" -> s.transport == "wifi" && search(rule, s.ssid)
            "ble_name" -> s.transport == "ble" && search(rule, s.name)
            "company_id" -> s.mfg.any { (company, data) ->
                company in companies.getValue(rule.id) && dataOk(rule, data)
            }
            "service_uuid" -> {
                val seen = (s.serviceUuids + s.serviceData.map { it.first }).map(::shortUuid).toSet()
                seen.count { it in rule.values } >= rule.minMatches
            }
            "service_data" -> s.serviceData.any { (uuid, data) ->
                shortUuid(uuid) in rule.values && dataOk(rule, data)
            }
            "payload_tag" -> rule.values.any { tag -> hasTag(s, tag) }
            "vendor_ie" -> s.vendorIes.any { ie -> rule.values.any { ie.lowercase().startsWith(it) } }
            else -> false
        }
    }

    private fun dataOk(rule: Rule, data: String): Boolean =
        rule.data?.containsMatchIn(data.lowercase()) ?: true

    private fun search(rule: Rule, text: String): Boolean =
        text.isNotEmpty() && patterns.getValue(rule.id).any { it.containsMatchIn(text) }

    private fun prefixHit(rule: Rule, mac: String): Boolean {
        val address = hexMac(mac)
        if (address.length < 6) return false
        val first = address.substring(0, 2).toIntOrNull(16) ?: return false
        if (first and 0x01 != 0) return false            // group address
        return prefixes.getValue(rule.id).any { address.startsWith(it) }
    }

    private fun hasTag(s: Sighting, tag: String): Boolean {
        if (s.name.contains(tag, ignoreCase = true)) return true
        val bytes = tag.toByteArray(Charsets.US_ASCII)
        val forward = bytes.joinToString("") { "%02x".format(it) }
        val backward = bytes.reversed().joinToString("") { "%02x".format(it) }
        val blobs = s.mfg.map { it.second } + s.serviceData.map { it.second }
        return blobs.any { it.lowercase().let { b -> forward in b || backward in b } }
    }

    companion object {
        private const val BASE_UUID = "-0000-1000-8000-00805f9b34fb"

        fun rank(strength: String): Int = when (strength) {
            "strong" -> 3
            "likely" -> 2
            else -> 1
        }

        private fun hexMac(value: String) = value.replace(":", "").lowercase()

        fun shortUuid(uuid: String): String {
            val v = uuid.lowercase()
            return if (v.length == 36 && v.startsWith("0000") && v.endsWith(BASE_UUID))
                v.substring(4, 8) else v
        }

        fun fromJson(text: String): Catalog = Catalog(JSONObject(text))

        fun fromStream(input: InputStream): Catalog =
            input.bufferedReader().use { fromJson(it.readText()) }
    }
}

private fun JSONArray?.strings(): List<String> =
    if (this == null) emptyList() else (0 until length()).map { get(it).toString() }

private fun JSONArray?.objects(): List<JSONObject> =
    if (this == null) emptyList() else (0 until length()).map { getJSONObject(it) }
