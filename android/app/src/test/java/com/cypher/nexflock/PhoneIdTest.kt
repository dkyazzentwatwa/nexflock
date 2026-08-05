package com.cypher.nexflock

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Regression guard against the app-side and backend-side deriving different
 * phone_ids on the same device — which would split one device's feed into two
 * nexbase identities (see project memory `nexflock-nexbase-phone-id`).
 *
 * The cascade order below mirrors `nexflock.py:_phone_id()`'s primary source
 * (getprop persist.nethunter.phone_id). When getprop returns something, both
 * app and backend produce the same value — that is the property we can pin
 * down in a unit test. The later fallbacks diverge by design (backend uses
 * kernel hostname; app can't easily read that, so it falls back to
 * phone.json → ANDROID_ID → Build.SERIAL → "unknown").
 */
class PhoneIdTest {

    // --- primary source: getprop matches backend exactly -----------------

    @Test fun getprop_present_is_returned_verbatim_matching_backend() {
        // When persist.nethunter.phone_id is set (the common case on both
        // Nexus 5s in the fleet), the app returns exactly that string —
        // same as nexflock.py:_phone_id() step 1.
        assertEquals("phone2", PhoneId.resolveFromSources(
            getprop = "phone2",
            phoneJson = "nexus5",     // ignored — getprop wins
            androidId = "abc123",
            buildSerial = "MSM8974",
        ))
    }

    @Test fun getprop_wins_even_with_trailing_whitespace() {
        assertEquals("phone1", PhoneId.resolveFromSources(
            getprop = "  phone1  \n",
            phoneJson = null, androidId = null, buildSerial = null,
        ))
    }

    // --- documented workaround: phone.json ------------------------------

    @Test fun phone_json_used_when_getprop_empty() {
        assertEquals("nexus5", PhoneId.resolveFromSources(
            getprop = "",
            phoneJson = "nexus5",
            androidId = "abc123",
            buildSerial = "MSM8974",
        ))
    }

    @Test fun phone_json_used_when_getprop_null() {
        assertEquals("nexus5", PhoneId.resolveFromSources(
            getprop = null,
            phoneJson = "nexus5",
            androidId = null, buildSerial = null,
        ))
    }

    // --- Android-side fallbacks -----------------------------------------

    @Test fun android_id_used_when_getprop_and_json_empty() {
        assertEquals("abc123", PhoneId.resolveFromSources(
            getprop = "", phoneJson = "",
            androidId = "abc123", buildSerial = "MSM8974",
        ))
    }

    @Test fun build_serial_used_when_android_id_missing() {
        assertEquals("MSM8974", PhoneId.resolveFromSources(
            getprop = null, phoneJson = null,
            androidId = null, buildSerial = "MSM8974",
        ))
    }

    @Test fun unknown_when_all_sources_empty() {
        // Matches nexflock.py:_phone_id()'s final "unknown" fallback exactly.
        assertEquals("unknown", PhoneId.resolveFromSources(
            getprop = null, phoneJson = null, androidId = null, buildSerial = null,
        ))
        assertEquals("unknown", PhoneId.resolveFromSources(
            getprop = "", phoneJson = "", androidId = "", buildSerial = "",
        ))
    }

    // --- phone.json parser ----------------------------------------------

    @Test fun parses_valid_phone_json() {
        assertEquals("nexus5", PhoneId.parsePhoneJson(
            "{\"phone_id\":\"nexus5\",\"model\":\"Nexus 5\"}"))
    }

    @Test fun parse_returns_null_on_empty_phone_id_field() {
        assertNull(PhoneId.parsePhoneJson("{\"phone_id\":\"\"}"))
    }

    @Test fun parse_returns_null_on_missing_phone_id_field() {
        assertNull(PhoneId.parsePhoneJson("{\"model\":\"Nexus 5\"}"))
    }

    @Test fun parse_returns_null_on_malformed_json() {
        assertNull(PhoneId.parsePhoneJson("not json"))
        assertNull(PhoneId.parsePhoneJson(""))
    }

    // --- integration: writer uses the resolved id -----------------------

    @Test fun writer_feed_path_reflects_resolved_id() {
        // If the resolution ever drifted, the writer would write to the
        // "phone1" default and split with the backend's "phone2" file.
        val id = PhoneId.resolveFromSources(
            getprop = "phone2", phoneJson = null,
            androidId = null, buildSerial = null,
        )
        val writer = NexbaseFeedWriter(id)
        assertEquals("/sdcard/sandbox/feeds/nexflock-phone2.ndjson",
            writer.feedPath)
    }
}
