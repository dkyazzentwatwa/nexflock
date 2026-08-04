"""Unit tests for nexflock: catalog data + scoring parity with flock-cube +
NDJSON dispatch. Pure-function tests; no radio, no adb.

Structure follows wardriver/test_wardrive.py (mocked radio + _FakeProc) and
lifts the scoring fixture from flock-cube/tests/test_signature_fixtures.py
(re-implemented against catalog.py rather than the C++ source text).
"""
import contextlib
import io
import json
import os
import sys
import tempfile
import unittest

_HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, _HERE)
# nexhunt sits next to us in the dev tree; nexflock.py's own sys.path insert
# handles the on-device layout, but tests need it too so `import nexflock` works.
for _candidate in (_HERE, os.path.join(_HERE, "..", "nexhunt")):
    if os.path.isdir(_candidate) and _candidate not in sys.path:
        sys.path.insert(0, _candidate)


class TestCatalogData(unittest.TestCase):
    """catalog.json + catalog.load() shape and data-integrity."""

    def setUp(self):
        import catalog
        self.catalog = catalog
        self.data = catalog.load()

    def test_version_and_hash_present(self):
        self.assertEqual(self.data["version"], "nexflock-1")
        self.assertEqual(self.data["hash"], "nexflock-v1-passive")
        self.assertIn("derived_from", self.data)
        self.assertEqual(self.data["derived_from"]["project"], "flockcube")

    def test_module_exposes_version_hash_constants(self):
        # so callers can print `catalog.VERSION` without loading twice.
        self.assertEqual(self.catalog.VERSION, "nexflock-1")
        self.assertEqual(self.catalog.HASH, "nexflock-v1-passive")

    def test_wifi_oui_count_is_32(self):
        # kOuis in flock-cube/src/catalog.cpp:9-22 has exactly 32 entries:
        # 5x6 = 30 shared-vendor + 82:6b:f2 + b4:1e:52 (registered to Flock).
        self.assertEqual(len(self.data["wifi_ouis"]), 32)

    def test_b4_1e_52_present_as_flock_registered_oui(self):
        self.assertIn("b4:1e:52", self.data["wifi_ouis"])

    def test_raven_uuid_count_is_8(self):
        self.assertEqual(len(self.data["raven_uuids"]), 8)

    def test_manufacturer_bytes_both_orderings(self):
        self.assertIn("c8 09", self.data["manufacturer_flock_hex"])
        self.assertIn("09 c8", self.data["manufacturer_flock_hex"])
        # TN ASCII serial marker; two forms observed in the wild.
        self.assertIn("54 4e", self.data["manufacturer_tn_serial_hex"])
        self.assertIn("54:4e", self.data["manufacturer_tn_serial_hex"])

    def test_all_8_signature_entries_present(self):
        ids = {e["id"] for e in self.data["entries"]}
        self.assertEqual(ids, {
            "wifi.oui.flock",
            "wifi.ssid.flock_format",
            "wifi.probe.wildcard",
            "ble.name.flock",
            "ble.manufacturer.flock",
            "ble.uuid.raven",
            "ble.name.axon_candidate",
            "ble.name.public_safety_candidate",
        })

    def test_axon_entry_tier_is_candidate(self):
        axon = next(e for e in self.data["entries"]
                    if e["id"] == "ble.name.axon_candidate")
        self.assertEqual(axon["tier"], "candidate")
        self.assertEqual(axon["family"], "axon")


class TestWifiScoring(unittest.TestCase):
    """Ports flock-cube/src/detector.cpp:processWifi (lines 424-470) to Python
    and mirrors the fixture in flock-cube/tests/test_signature_fixtures.py."""

    def setUp(self):
        import catalog
        self.catalog = catalog

    # --- base branches (no RSSI bonus) -------------------------------------

    def test_bare_oui_hit_is_40_candidate_medium(self):
        # detector.cpp:428 — start value for OuiAddr2 without SSID/wildcard.
        r = self.catalog.score_wifi(oui_hit=True, ssid=None, wildcard_probe=False)
        self.assertEqual(r.confidence, 40)
        self.assertEqual(r.family, "flock")
        self.assertEqual(r.method, "wifi_oui_addr2")
        self.assertEqual(r.signature_ids, "wifi.oui.flock")
        self.assertTrue(r.candidate)          # bare OUI is always candidate
        self.assertEqual(r.evidence, "candidate")

    def test_no_signals_scores_zero(self):
        r = self.catalog.score_wifi(oui_hit=False, ssid=None, wildcard_probe=False)
        self.assertEqual(r.confidence, 0)
        self.assertFalse(r.candidate)         # nothing matched at all

    def test_ssid_keyword_only_is_50_candidate(self):
        # A keyword hit (contains "flock" but not the exact XXXXXX format)
        # -> confidence 50, method wifi_ssid_keyword, candidate=True.
        # detector.cpp:467 — candidate wins evidence tier over confidence >=65,
        # so a candidate scores "candidate" no matter the confidence value.
        r = self.catalog.score_wifi(oui_hit=False, ssid="myflockapp",
                                     wildcard_probe=False)
        self.assertEqual(r.confidence, 50)
        self.assertEqual(r.method, "wifi_ssid_keyword")
        self.assertEqual(r.signature_ids, "wifi.ssid.flock_keyword")
        self.assertTrue(r.candidate)
        self.assertEqual(r.evidence, "candidate")

    def test_ssid_exact_format_is_65_confirmed_high(self):
        r = self.catalog.score_wifi(oui_hit=False, ssid="flock-a1b2c3",
                                     wildcard_probe=False)
        self.assertEqual(r.confidence, 65)
        self.assertEqual(r.method, "wifi_ssid_format")
        self.assertEqual(r.signature_ids, "wifi.ssid.flock_format")
        self.assertFalse(r.candidate)         # exact format is a confirmation
        self.assertEqual(r.evidence, "high")

    def test_wildcard_probe_is_60_confirmed(self):
        # Empty SSID probe request + matching OUI -> the wildcard branch.
        r = self.catalog.score_wifi(oui_hit=True, ssid=None, wildcard_probe=True)
        self.assertEqual(r.confidence, 60)
        self.assertEqual(r.method, "wifi_wildcard_probe")
        self.assertEqual(r.signature_ids, "wifi.probe.wildcard+wifi.oui.flock")
        self.assertFalse(r.candidate)
        self.assertEqual(r.evidence, "medium")   # < 65

    # --- RSSI bonus and cap ------------------------------------------------

    def test_rssi_bonus_plus_10_when_gt_neg_50(self):
        # Bare OUI at strong signal -> 40 + 10 = 50.
        r = self.catalog.score_wifi(oui_hit=True, ssid=None,
                                     wildcard_probe=False, rssi=-40)
        self.assertEqual(r.confidence, 50)

    def test_rssi_bonus_caps_at_100(self):
        # Exact SSID at strong signal -> 65 + 10 = 75, still capped at 100.
        r = self.catalog.score_wifi(oui_hit=True, ssid="flock-a1b2c3",
                                     wildcard_probe=False, rssi=-30)
        self.assertLessEqual(r.confidence, 100)
        self.assertEqual(r.confidence, 75)

    def test_rssi_boundary_exactly_neg_50_no_bonus(self):
        # detector.cpp:465 — strict `>` -50, so -50 exactly is no bonus.
        r = self.catalog.score_wifi(oui_hit=True, ssid=None,
                                     wildcard_probe=False, rssi=-50)
        self.assertEqual(r.confidence, 40)


class TestBleScoring(unittest.TestCase):
    """Ports flock-cube/src/detector.cpp:processBle (lines 481-570).

    The BLE side is where the "Flock and Raven confirm, Axon stays candidate"
    invariant lives — Axon's branch runs LAST and re-clobbers family, evidence
    and candidate=True even when Flock/Raven branches earlier raised confidence.
    """

    def setUp(self):
        import catalog
        self.catalog = catalog

    def _score(self, **kwargs):
        return self.catalog.score_ble(**kwargs)

    # --- individual branches -----------------------------------------------

    def test_no_signals_scores_zero_public_safety_candidate(self):
        r = self._score()
        self.assertEqual(r.confidence, 0)
        # detector.cpp:483 — default family is "public-safety", candidate=True.
        self.assertEqual(r.family, "public-safety")
        self.assertTrue(r.candidate)

    def test_flock_oui_alone_is_40_medium_confirmed(self):
        r = self._score(flock_oui=True)
        self.assertEqual(r.confidence, 40)
        self.assertEqual(r.family, "flock")
        self.assertFalse(r.candidate)
        self.assertEqual(r.evidence, "medium")

    def test_flock_name_alone_is_45_medium(self):
        r = self._score(flock_name=True)
        self.assertEqual(r.confidence, 45)
        self.assertEqual(r.family, "flock")
        self.assertFalse(r.candidate)
        self.assertEqual(r.evidence, "medium")

    def test_manufacturer_no_tn_is_60_high(self):
        r = self._score(manufacturer=True)
        self.assertEqual(r.confidence, 60)
        self.assertEqual(r.family, "flock")
        self.assertFalse(r.candidate)
        self.assertEqual(r.evidence, "high")

    def test_manufacturer_tn_serial_is_80_high(self):
        r = self._score(manufacturer=True, tn_serial=True)
        self.assertEqual(r.confidence, 80)
        self.assertEqual(r.family, "flock")
        self.assertFalse(r.candidate)
        self.assertEqual(r.evidence, "high")

    def test_raven_one_uuid_is_70_medium(self):
        r = self._score(raven_uuid_count=1)
        self.assertEqual(r.confidence, 70)
        self.assertEqual(r.family, "raven")
        self.assertFalse(r.candidate)
        self.assertEqual(r.evidence, "medium")

    def test_raven_three_uuids_is_90_high(self):
        r = self._score(raven_uuid_count=3)
        self.assertEqual(r.confidence, 90)
        self.assertEqual(r.family, "raven")
        self.assertFalse(r.candidate)
        self.assertEqual(r.evidence, "high")

    def test_axon_alone_is_45_candidate(self):
        r = self._score(axon=True)
        self.assertEqual(r.confidence, 45)
        self.assertEqual(r.family, "axon")
        self.assertTrue(r.candidate)
        self.assertEqual(r.evidence, "candidate")

    def test_other_alone_lifts_to_42(self):
        # detector.cpp:557 — "other && family=='public-safety' -> max(conf,42)".
        r = self._score(other=True)
        self.assertEqual(r.confidence, 42)
        self.assertEqual(r.family, "public-safety")
        self.assertTrue(r.candidate)

    # --- multi-signal +20 bump ---------------------------------------------

    def test_multi_signal_bump_plus_20(self):
        # Two signals -> +20 for "multiple methods".
        # 40 (flock_oui) + 45 (flock_name) + 20 = 105 capped to 100.
        r = self._score(flock_oui=True, flock_name=True)
        self.assertEqual(r.confidence, 100)

    def test_multi_signal_bump_capped_at_100(self):
        # Manufacturer TN (80) + flock_name (45) + 20 = 145 -> 100.
        r = self._score(manufacturer=True, tn_serial=True, flock_name=True)
        self.assertEqual(r.confidence, 100)

    def test_single_signal_no_multi_bump(self):
        r = self._score(flock_name=True)
        self.assertEqual(r.confidence, 45)  # no +20 with one signal

    # --- the Axon-always-candidate invariant -------------------------------

    def test_axon_clobbers_family_even_after_flock(self):
        # Even if a device advertises both a Flock name AND an Axon name,
        # detector.cpp:548-554 sets family="axon", candidate=True
        # unconditionally at the end. This is the load-bearing invariant.
        r = self._score(flock_name=True, axon=True)
        self.assertEqual(r.family, "axon")
        self.assertTrue(r.candidate)
        self.assertEqual(r.evidence, "candidate")

    def test_axon_clobbers_family_even_after_raven(self):
        r = self._score(raven_uuid_count=3, axon=True)
        self.assertEqual(r.family, "axon")
        self.assertTrue(r.candidate)
        self.assertEqual(r.evidence, "candidate")

    # --- RSSI bump ---------------------------------------------------------

    def test_rssi_bump_plus_10_strong_signal(self):
        # Manufacturer (60) + RSSI bump (10) = 70.
        r = self._score(manufacturer=True, rssi=-40)
        self.assertEqual(r.confidence, 70)

    # --- drop threshold ----------------------------------------------------

    def test_below_40_confidence_marked_dropped(self):
        # No signals -> confidence 0, should be flagged as below the emit
        # threshold (the caller drops it, but the result carries a signal).
        r = self._score()
        self.assertLess(r.confidence, 40)


class TestMatchers(unittest.TestCase):
    """Substring/regex/byte matchers on the catalog. Mirrors
    flock-cube/src/catalog.cpp's matchWifiOui / isFlockSsidFormat /
    matchFlockText / matchFlockName / matchAxonCandidate / matchRavenUuid /
    matchManufacturer semantics.
    """

    def setUp(self):
        import catalog
        self.catalog = catalog

    # --- Wi-Fi OUI ---------------------------------------------------------

    def test_match_wifi_oui_by_bytes_hit(self):
        # b4:1e:52 is the Flock-registered OUI (kOuis last entry).
        mac = bytes.fromhex("b41e52aabbcc")
        self.assertTrue(self.catalog.match_wifi_oui(mac))

    def test_match_wifi_oui_by_bytes_miss(self):
        mac = bytes.fromhex("aabbcc112233")
        self.assertFalse(self.catalog.match_wifi_oui(mac))

    def test_match_wifi_oui_skips_group_local(self):
        # detector.cpp:426: `if (!mac || (mac[0] & 0x01)) return false;`
        # First byte 0x01 has bit 0 set (multicast) even though it "could" be
        # an OUI, we must reject.
        mac = bytes.fromhex("01cdef123456")
        self.assertFalse(self.catalog.match_wifi_oui(mac))

    def test_match_wifi_oui_none_and_short_input(self):
        self.assertFalse(self.catalog.match_wifi_oui(None))
        self.assertFalse(self.catalog.match_wifi_oui(b""))
        self.assertFalse(self.catalog.match_wifi_oui(b"\xb4\x1e"))  # 2 bytes

    def test_match_wifi_oui_by_text(self):
        # For the tshark path we sometimes have MAC as a string.
        self.assertTrue(self.catalog.match_wifi_oui_text("b4:1e:52:aa:bb:cc"))
        self.assertTrue(self.catalog.match_wifi_oui_text("B4:1E:52:AA:BB:CC"))
        self.assertFalse(self.catalog.match_wifi_oui_text("aa:bb:cc:11:22:33"))

    # --- SSID format (the strongest Wi-Fi confirmation) --------------------

    def test_is_flock_ssid_format_lowercase(self):
        self.assertTrue(self.catalog.is_flock_ssid_format("flock-a1b2c3"))

    def test_is_flock_ssid_format_case_insensitive_prefix(self):
        self.assertTrue(self.catalog.is_flock_ssid_format("Flock-a1b2c3"))
        self.assertTrue(self.catalog.is_flock_ssid_format("FLOCK-A1B2C3"))

    def test_is_flock_ssid_format_wrong_length_rejected(self):
        # catalog.cpp:132 — strlen(suffix) must be exactly 6.
        self.assertFalse(self.catalog.is_flock_ssid_format("flock-ab"))
        self.assertFalse(self.catalog.is_flock_ssid_format("flock-deadbeef1"))

    def test_is_flock_ssid_format_non_hex_rejected(self):
        # 'g' is not a hex digit.
        self.assertFalse(self.catalog.is_flock_ssid_format("flock-a1b2cg"))

    def test_is_flock_ssid_format_none_or_empty(self):
        self.assertFalse(self.catalog.is_flock_ssid_format(None))
        self.assertFalse(self.catalog.is_flock_ssid_format(""))

    # --- Text substring matchers -------------------------------------------

    def test_flock_text_contains_case_insensitive(self):
        # kFlockText tokens include "flock", "penguin", "pigvision" etc.
        self.assertTrue(self.catalog.contains_flock_text("Some FLOCK sighting"))
        self.assertTrue(self.catalog.contains_flock_text("penguinvision"))
        self.assertFalse(self.catalog.contains_flock_text("home wifi"))

    def test_flock_ble_name_matches_prefix_substring(self):
        # kFlockNames tokens: flock, fs-, penguin, etc.
        self.assertTrue(self.catalog.matches_flock_name("Flock-Beacon-1"))
        self.assertTrue(self.catalog.matches_flock_name("fs-battery"))
        self.assertFalse(self.catalog.matches_flock_name("Random BLE"))

    def test_axon_ble_name_matches(self):
        # kAxonNames tokens: axon, taser, fleet, body 3/4, outpost, lightpost.
        self.assertTrue(self.catalog.matches_axon_name("Axon Body 3"))
        self.assertTrue(self.catalog.matches_axon_name("outpost-01"))
        self.assertFalse(self.catalog.matches_axon_name("random ble"))

    def test_other_ble_name_matches(self):
        # kOtherNames: watchguard, wolfcom, reveal, bodycam, alpr, public safety
        self.assertTrue(self.catalog.matches_other_name("ALPR camera"))
        self.assertTrue(self.catalog.matches_other_name("public safety"))
        self.assertFalse(self.catalog.matches_other_name("random ble"))

    # --- Raven UUID counting -----------------------------------------------

    def test_raven_uuid_count_zero(self):
        # No raven UUIDs in an empty or non-matching UUID list.
        self.assertEqual(self.catalog.count_raven_uuids(""), 0)
        self.assertEqual(self.catalog.count_raven_uuids("0000abcd,0000ef01"), 0)

    def test_raven_uuid_count_one_and_three(self):
        # One raven UUID; three raven UUIDs; case-insensitive substring per
        # catalog.cpp's contains().
        self.assertEqual(self.catalog.count_raven_uuids("0000180a"), 1)
        self.assertEqual(
            self.catalog.count_raven_uuids("0000180a,00003100,00003200"), 3)
        self.assertEqual(
            self.catalog.count_raven_uuids("0000180A,00003100,00003200"), 3)

    # --- Manufacturer bytes (both orderings + TN serial marker) ------------

    def test_manufacturer_flock_bytes_hit_forward(self):
        hit, tn = self.catalog.match_manufacturer("c8 09 aa bb")
        self.assertTrue(hit)
        self.assertFalse(tn)

    def test_manufacturer_flock_bytes_hit_reversed(self):
        hit, tn = self.catalog.match_manufacturer("aa 09 c8 bb")
        self.assertTrue(hit)
        self.assertFalse(tn)

    def test_manufacturer_tn_serial_hit_sets_flag(self):
        # 0x54 0x4e is ASCII "TN" — sets tnSerial=True and scores +80 later.
        hit, tn = self.catalog.match_manufacturer("54 4e ff 00")
        self.assertTrue(hit)
        self.assertTrue(tn)

    def test_manufacturer_no_hit(self):
        hit, tn = self.catalog.match_manufacturer("ab cd ef 00")
        self.assertFalse(hit)
        self.assertFalse(tn)


class TestNexbaseFeed(unittest.TestCase):
    """feed.py — turns scored detections into nexbase-shaped NDJSON records
    that /sdcard/sandbox/feeds/nexflock-<phone>.ndjson accumulates. Nexbase's
    _parse_source() 'feed' branch ingests these on the next `index` run."""

    def setUp(self):
        import catalog
        import feed
        self.catalog = catalog
        self.feed = feed

    # --- severity mapping --------------------------------------------------

    def test_severity_axon_candidate_is_low(self):
        # Axon detection: family='axon', candidate=True, evidence='candidate'.
        r = self.catalog.score_ble(axon=True)
        self.assertEqual(self.feed.severity_for(r), "low")

    def test_severity_flock_high_evidence_is_high(self):
        # Manufacturer TN: evidence='high', candidate=False.
        r = self.catalog.score_ble(manufacturer=True, tn_serial=True)
        self.assertEqual(self.feed.severity_for(r), "high")

    def test_severity_flock_medium_confirmed_is_medium(self):
        # Flock name alone: evidence='medium', candidate=False.
        r = self.catalog.score_ble(flock_name=True)
        self.assertEqual(self.feed.severity_for(r), "medium")

    # --- record shapes -----------------------------------------------------

    def test_wifi_backend_variant_is_sighting_plus_timeline(self):
        # Backend has no GPS and no alert -> just sighting + timeline.
        wifi = self.catalog.score_wifi(oui_hit=False, ssid="flock-a1b2c3",
                                        wildcard_probe=False)
        records = self.feed.feed_records_for_wifi(
            wifi, mac="AA:BB:CC:11:22:33", phone_id="phone2",
            ssid="flock-a1b2c3", channel=6, rssi=-55, seen_at=1735689600.0,
            enc="WPA2", include_alert=False)
        kinds = [r["record"] for r in records]
        self.assertEqual(kinds, ["sighting", "timeline"])
        s = records[0]
        self.assertEqual(s["bssid"], "aa:bb:cc:11:22:33")   # lower-cased
        self.assertEqual(s["phone_id"], "phone2")
        self.assertEqual(s["app"], "nexflock")
        self.assertEqual(s["ssid"], "flock-a1b2c3")
        self.assertEqual(s["channel"], 6)
        self.assertNotIn("lat", s)  # backend variant has no GPS
        t = records[1]
        self.assertEqual(t["app"], "nexflock")
        self.assertEqual(t["kind"], "flock_detected")

    def test_wifi_app_variant_adds_geotag_and_alert(self):
        wifi = self.catalog.score_wifi(oui_hit=False, ssid="flock-a1b2c3",
                                        wildcard_probe=False)
        records = self.feed.feed_records_for_wifi(
            wifi, mac="AA:BB:CC:11:22:33", phone_id="phone2",
            ssid="flock-a1b2c3", channel=6, rssi=-55, seen_at=1735689600.0,
            enc="WPA2", lat=37.7749, lon=-122.4194, acc=8.0,
            include_alert=True)
        kinds = [r["record"] for r in records]
        self.assertEqual(kinds, ["sighting", "alert", "timeline"])
        self.assertAlmostEqual(records[0]["lat"], 37.7749)
        self.assertAlmostEqual(records[0]["lon"], -122.4194)
        a = records[1]
        self.assertEqual(a["dedup_key"], "flock:aa:bb:cc:11:22:33")
        self.assertEqual(a["severity"], "high")
        self.assertEqual(a["type"], "flock_camera_detected")
        self.assertEqual(a["bssid"], "aa:bb:cc:11:22:33")

    def test_ble_app_variant_shape(self):
        ble = self.catalog.score_ble(manufacturer=True, tn_serial=True)
        records = self.feed.feed_records_for_ble(
            ble, address="AA:BB:CC:DD:EE:FF", phone_id="phone2",
            name="FS ext battery", rssi=-40, seen_at=1735689600.0,
            company_id=2504, service_uuids="",
            lat=37.7749, lon=-122.4194, acc=8.0, include_alert=True)
        kinds = [r["record"] for r in records]
        self.assertEqual(kinds, ["ble", "alert", "timeline"])
        b = records[0]
        self.assertEqual(b["address"], "aa:bb:cc:dd:ee:ff")
        self.assertEqual(b["app"], "nexflock")
        self.assertEqual(b["name"], "FS ext battery")
        self.assertEqual(b["company_id"], 2504)
        a = records[1]
        self.assertEqual(a["dedup_key"], "flock:aa:bb:cc:dd:ee:ff")
        self.assertEqual(a["severity"], "high")   # tn_serial => high

    def test_ble_axon_alert_is_low_severity(self):
        ble = self.catalog.score_ble(axon=True)
        records = self.feed.feed_records_for_ble(
            ble, address="AA:BB:CC:DD:EE:FF", phone_id="phone2",
            name="Axon Body 3", rssi=-60, seen_at=1735689600.0,
            include_alert=True)
        alert = next(r for r in records if r["record"] == "alert")
        self.assertEqual(alert["severity"], "low")
        self.assertEqual(alert["dedup_key"], "axon:aa:bb:cc:dd:ee:ff")

    # --- path + append -----------------------------------------------------

    def test_feed_path_uses_phone_id(self):
        p = self.feed.feed_path("/sdcard", "phone2")
        self.assertEqual(p, "/sdcard/sandbox/feeds/nexflock-phone2.ndjson")

    def test_append_writes_valid_ndjson_and_creates_parent(self):
        with tempfile.TemporaryDirectory() as tmp:
            path = os.path.join(tmp, "a", "b", "nexflock-x.ndjson")
            self.feed.append(path, [
                {"record": "sighting", "bssid": "aa:bb:cc:dd:ee:ff"},
                {"record": "timeline", "ts": 1.0, "app": "nexflock"},
            ])
            self.assertTrue(os.path.exists(path))
            with open(path) as fh:
                lines = fh.read().splitlines()
            self.assertEqual(len(lines), 2)
            self.assertEqual(json.loads(lines[0])["bssid"], "aa:bb:cc:dd:ee:ff")
            self.assertEqual(json.loads(lines[1])["ts"], 1.0)

    def test_append_is_append_not_truncate(self):
        with tempfile.TemporaryDirectory() as tmp:
            path = os.path.join(tmp, "feed.ndjson")
            self.feed.append(path, [{"record": "sighting", "x": 1}])
            self.feed.append(path, [{"record": "sighting", "x": 2}])
            with open(path) as fh:
                lines = fh.read().splitlines()
            self.assertEqual(len(lines), 2)
            self.assertEqual(json.loads(lines[0])["x"], 1)
            self.assertEqual(json.loads(lines[1])["x"], 2)


class TestKotlinGolden(unittest.TestCase):
    """Writes a golden JSON of scoring inputs -> expected outputs at a
    well-known path. The Kotlin CatalogTest reads this file at test time,
    so any change to catalog.py or catalog.json forces both sides to
    reconcile. See android/app/src/test/resources/catalog_golden.json
    (created by Phase 4).
    """

    GOLDEN_PATH = os.path.join(
        _HERE, "android", "app", "src", "test", "resources",
        "catalog_golden.json")

    def test_writes_golden_for_kotlin(self):
        import catalog
        wifi_cases = [
            {"input": {"oui_hit": True, "ssid": None, "wildcard_probe": False,
                       "rssi": -100},
             "expected": {"confidence": 40, "family": "flock",
                          "method": "wifi_oui_addr2",
                          "signature_ids": "wifi.oui.flock",
                          "candidate": True, "evidence": "candidate"}},
            {"input": {"oui_hit": False, "ssid": "flock-a1b2c3",
                       "wildcard_probe": False, "rssi": -100},
             "expected": {"confidence": 65, "family": "flock",
                          "method": "wifi_ssid_format",
                          "signature_ids": "wifi.ssid.flock_format",
                          "candidate": False, "evidence": "high"}},
            {"input": {"oui_hit": False, "ssid": "myflockapp",
                       "wildcard_probe": False, "rssi": -100},
             "expected": {"confidence": 50, "family": "flock",
                          "method": "wifi_ssid_keyword",
                          "signature_ids": "wifi.ssid.flock_keyword",
                          "candidate": True, "evidence": "candidate"}},
            {"input": {"oui_hit": True, "ssid": None,
                       "wildcard_probe": True, "rssi": -100},
             "expected": {"confidence": 60, "family": "flock",
                          "method": "wifi_wildcard_probe",
                          "signature_ids": "wifi.probe.wildcard+wifi.oui.flock",
                          "candidate": False, "evidence": "medium"}},
            {"input": {"oui_hit": True, "ssid": None,
                       "wildcard_probe": False, "rssi": -40},
             "expected_confidence": 50},
        ]
        ble_cases = [
            {"input": {"flock_oui": True},
             "expected": {"confidence": 40, "family": "flock",
                          "candidate": False, "evidence": "medium"}},
            {"input": {"flock_name": True},
             "expected": {"confidence": 45, "family": "flock",
                          "candidate": False, "evidence": "medium"}},
            {"input": {"manufacturer": True},
             "expected": {"confidence": 60, "family": "flock",
                          "candidate": False, "evidence": "high"}},
            {"input": {"manufacturer": True, "tn_serial": True},
             "expected": {"confidence": 80, "family": "flock",
                          "candidate": False, "evidence": "high"}},
            {"input": {"raven_uuid_count": 1},
             "expected": {"confidence": 70, "family": "raven",
                          "candidate": False, "evidence": "medium"}},
            {"input": {"raven_uuid_count": 3},
             "expected": {"confidence": 90, "family": "raven",
                          "candidate": False, "evidence": "high"}},
            {"input": {"axon": True},
             "expected": {"confidence": 45, "family": "axon",
                          "candidate": True, "evidence": "candidate"}},
            {"input": {"other": True},
             "expected": {"confidence": 42, "family": "public-safety",
                          "candidate": True, "evidence": "candidate"}},
            {"input": {"flock_oui": True, "flock_name": True},
             "expected_confidence": 100},   # 40+45+20 -> cap
            {"input": {"flock_name": True, "axon": True},
             "expected": {"family": "axon", "candidate": True,
                          "evidence": "candidate"}},
        ]
        # Verify every case is currently accurate (self-check before writing).
        for c in wifi_cases:
            r = catalog.score_wifi(**c["input"])
            if "expected_confidence" in c:
                self.assertEqual(r.confidence, c["expected_confidence"], c)
                continue
            for k, v in c["expected"].items():
                self.assertEqual(getattr(r, k), v, "%s in %s" % (k, c))
        for c in ble_cases:
            r = catalog.score_ble(**c["input"])
            if "expected_confidence" in c:
                self.assertEqual(r.confidence, c["expected_confidence"], c)
                continue
            for k, v in c["expected"].items():
                self.assertEqual(getattr(r, k), v, "%s in %s" % (k, c))
        # Write. Create parent dir if missing (Phase 4 will populate it fully).
        os.makedirs(os.path.dirname(self.GOLDEN_PATH), exist_ok=True)
        with open(self.GOLDEN_PATH, "w") as fh:
            json.dump({
                "catalog_version": catalog.VERSION,
                "catalog_hash": catalog.HASH,
                "wifi": wifi_cases,
                "ble": ble_cases,
            }, fh, indent=2, sort_keys=True)


class _FakeProc:
    """Minimal drop-in for subprocess.Popen(tcpdump) used by detect(). Same
    shape wardriver/test_wardrive.py uses."""

    def __init__(self):
        self._alive = True

    def poll(self):
        return None if self._alive else 0

    def terminate(self):
        self._alive = False

    def kill(self):
        self._alive = False

    def wait(self, timeout=None):
        self._alive = False
        return 0


def _events(fn, *args, **kwargs):
    """Run `fn(*args, **kwargs)` while capturing stdout NDJSON."""
    buf = io.StringIO()
    with contextlib.redirect_stdout(buf):
        fn(*args, **kwargs)
    return [json.loads(line) for line in buf.getvalue().splitlines()
            if line.strip().startswith("{")]


class TestJsonDispatch(unittest.TestCase):
    """Command-surface tests: preflight / detect / park / restore dispatch,
    SIGTERM installation/reset, and delegation to nexhunt."""

    def setUp(self):
        import nexflock
        self.nexflock = nexflock

    def test_preflight_delegates_and_adds_catalog_check(self):
        from unittest import mock
        with mock.patch("nexhunt._json_preflight", return_value=0) as pf, \
             mock.patch("nexhunt._ensure_kali_path"):
            events = _events(self.nexflock.json_mode, ["preflight"])
        pf.assert_called_once()
        # Our layer adds one `check` event after nexhunt's delegated call, so
        # `catalog_load` shows the loaded version/hash.
        catalog_check = [e for e in events
                          if e.get("event") == "check"
                          and e.get("name") == "catalog_load"]
        self.assertEqual(len(catalog_check), 1)
        self.assertEqual(catalog_check[0]["status"], "ok")
        self.assertIn("nexflock-1", catalog_check[0]["detail"])

    def test_park_is_single_channel_detect(self):
        from unittest import mock
        with mock.patch.object(self.nexflock, "detect", return_value=0) as det, \
             mock.patch("nexhunt._ensure_kali_path"):
            rc = self.nexflock.json_mode(["park", "--channel", "6",
                                          "--dwell-ms", "400"])
        self.assertEqual(rc, 0)
        det.assert_called_once()
        args, kwargs = det.call_args
        # First positional is channels list; second is dwell_ms.
        self.assertEqual(args[0], [6])
        self.assertEqual(args[1], 400)

    def test_detect_installs_and_resets_sigterm(self):
        from unittest import mock
        import signal
        with mock.patch.object(self.nexflock, "detect", return_value=0), \
             mock.patch("nexhunt._ensure_kali_path"), \
             mock.patch("signal.signal") as sig:
            self.nexflock.json_mode(["detect", "--channels", "6"])
        # Two calls: install _sigterm_stops, then reset to SIG_DFL.
        installs = [c for c in sig.call_args_list
                     if c.args[0] == signal.SIGTERM]
        self.assertGreaterEqual(len(installs), 2)
        # Final SIGTERM state is SIG_DFL.
        last_sigterm = [c for c in sig.call_args_list
                         if c.args[0] == signal.SIGTERM][-1]
        self.assertEqual(last_sigterm.args[1], signal.SIG_DFL)

    def test_restore_delegates_to_nexhunt(self):
        from unittest import mock
        with mock.patch("nexhunt.restore_wifi",
                        return_value={"ok": True, "states": [],
                                        "failure_reason": ""}) as rw, \
             mock.patch("nexhunt._ensure_kali_path"):
            events = _events(self.nexflock.json_mode, ["restore"])
        rw.assert_called_once()
        restores = [e for e in events if e.get("event") == "restore_complete"]
        self.assertEqual(len(restores), 1)
        self.assertTrue(restores[0]["ok"])
        self.assertTrue(restores[0]["connected"])


class TestDetectStream(unittest.TestCase):
    """The streaming detect() loop with a mocked nexhunt stack."""

    def setUp(self):
        import nexflock
        self.nexflock = nexflock

    def _run(self, tshark_lines_by_filter, channels=None, on_hits=1):
        """Drive detect() with mocked radio, N hop-cycles, then stop.

        tshark_lines_by_filter is a dict from filter fragment ->
        list-of-strings (the lines _tshark would return).
        """
        import nexhunt
        from unittest import mock
        channels = channels or [6]
        proc = _FakeProc()
        iters = {"n": 0}
        sleeps_before_stop = on_hits * len(channels)

        def fake_sleep(_):
            iters["n"] += 1
            if iters["n"] > sleeps_before_stop:
                raise KeyboardInterrupt

        def fake_tshark(_pcap, display_filter, _fields):
            for key, lines in tshark_lines_by_filter.items():
                if key in display_filter:
                    return list(lines)
            return []

        tmp = tempfile.mkdtemp(prefix="nexflock_test_")
        session_dir = os.path.join(tmp, "session")
        sdcard_root = os.path.join(tmp, "sdcard")
        try:
            with mock.patch.object(self.nexflock, "SESSION_DIR", session_dir), \
                 mock.patch.object(self.nexflock, "SDCARD_ROOT", sdcard_root), \
                 mock.patch.object(nexhunt, "channel_supported",
                                     return_value=True), \
                 mock.patch.object(nexhunt, "ensure_monitor"), \
                 mock.patch.object(nexhunt, "set_channel"), \
                 mock.patch.object(nexhunt, "_pcap_ready", return_value=True), \
                 mock.patch.object(nexhunt, "convert"), \
                 mock.patch.object(nexhunt, "_tshark",
                                     side_effect=fake_tshark), \
                 mock.patch.object(nexhunt, "restore_wifi",
                                     return_value={"ok": True, "states": [],
                                                   "failure_reason": ""}), \
                 mock.patch("os.path.getsize", return_value=1024), \
                 mock.patch.object(self.nexflock.time, "sleep",
                                     side_effect=fake_sleep), \
                 mock.patch.object(self.nexflock, "_default_tcpdump",
                                     return_value=lambda: proc), \
                 mock.patch("nexflock.feed.append") as feed_append:
                events = _events(self.nexflock.detect, channels, 400)
            return events, feed_append
        finally:
            import shutil
            shutil.rmtree(tmp, ignore_errors=True)

    def test_stream_shape_started_hits_ticks_complete_restore(self):
        # One beacon line with a flock-format SSID -> one wifi_hit.
        # tshark output format matches TSHARK_AP_FIELDS: bssid, ssid_hex,
        # channel, signal, privacy, rsn_version.
        beacon = "aa:bb:cc:11:22:33\t666c6f636b2d613162326333\t6\t-55\t1\t1"
        events, _ = self._run({"0x0008": [beacon], "0x0004": []})
        names = [e["event"] for e in events]
        self.assertEqual(names[0], "detect_started")
        # Catalog version stamped on start.
        self.assertEqual(events[0]["catalog_version"], "nexflock-1")
        self.assertIn("wifi_hit", names)
        self.assertIn("detect_tick", names)
        self.assertIn("detect_complete", names)
        self.assertIn("restore_complete", names)
        hit = next(e for e in events if e["event"] == "wifi_hit")
        self.assertEqual(hit["mac"], "aa:bb:cc:11:22:33")
        self.assertEqual(hit["ssid"], "flock-a1b2c3")
        self.assertEqual(hit["family"], "flock")
        self.assertEqual(hit["method"], "wifi_ssid_format")
        self.assertGreaterEqual(hit["confidence"], 65)

    def test_below_threshold_not_emitted(self):
        # A random AP that matches no signature -> no wifi_hit.
        beacon = "aa:bb:cc:11:22:33\t636f66666565\t6\t-70\t1\t1"  # "coffee"
        events, _ = self._run({"0x0008": [beacon], "0x0004": []})
        hits = [e for e in events if e["event"] == "wifi_hit"]
        self.assertEqual(hits, [])

    def test_wildcard_probe_emits_hit(self):
        # PROBE_REQ_FIELDS: wlan.sa, wlan.ssid, radiotap.dbm_antsignal,
        # wlan.ds.current_channel. Empty SSID (second col empty) + Flock OUI
        # transmitter -> wildcard hit.
        probe = "b4:1e:52:aa:bb:cc\t\t-60\t6"
        events, _ = self._run({"0x0008": [], "0x0004": [probe]})
        hits = [e for e in events if e["event"] == "wifi_hit"]
        self.assertEqual(len(hits), 1)
        self.assertEqual(hits[0]["method"], "wifi_wildcard_probe")
        self.assertEqual(hits[0]["confidence"], 60)

    def test_sigterm_during_ensure_monitor_still_restores(self):
        # Regression: found on-device 2026-08-04 during Phase 3 smoke.
        # If SIGTERM lands while nexhunt.ensure_monitor's retry loop is
        # still trying to bring up monitor mode, KeyboardInterrupt propagates
        # out of ensure_monitor. Before the fix, that call sat *before* the
        # try/finally in detect(), so no restore ran and the phone's Wi-Fi
        # was stuck. The fix moves ensure_monitor inside the try block.
        import nexhunt
        from unittest import mock
        tmp = tempfile.mkdtemp(prefix="nexflock_test_")
        try:
            with mock.patch.object(self.nexflock, "SESSION_DIR",
                                     os.path.join(tmp, "session")), \
                 mock.patch.object(self.nexflock, "SDCARD_ROOT",
                                     os.path.join(tmp, "sdcard")), \
                 mock.patch.object(nexhunt, "channel_supported",
                                     return_value=True), \
                 mock.patch.object(nexhunt, "ensure_monitor",
                                     side_effect=KeyboardInterrupt), \
                 mock.patch.object(nexhunt, "restore_wifi",
                                     return_value={"ok": True, "states": [],
                                                   "failure_reason": ""}):
                events = _events(self.nexflock.detect, [6], 400)
        finally:
            import shutil
            shutil.rmtree(tmp, ignore_errors=True)
        names = [e["event"] for e in events]
        # detect_started fires before ensure_monitor.
        self.assertEqual(names[0], "detect_started")
        # Even though monitor bring-up was interrupted, restore MUST run.
        self.assertIn("detect_complete", names)
        self.assertIn("restore_complete", names)

    def test_feed_writer_appends_two_records_per_backend_hit(self):
        # Backend variant: sighting + timeline (no alert, no GPS).
        beacon = "aa:bb:cc:11:22:33\t666c6f636b2d613162326333\t6\t-55\t1\t1"
        _, feed_append = self._run({"0x0008": [beacon], "0x0004": []})
        # feed.append() called once per hit with 2 records.
        self.assertEqual(feed_append.call_count, 1)
        _path, records = feed_append.call_args.args
        kinds = [r["record"] for r in records]
        self.assertEqual(kinds, ["sighting", "timeline"])


if __name__ == "__main__":
    unittest.main()
