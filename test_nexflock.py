import contextlib
import io
import json
import os
import sys
import tempfile
import unittest

_HERE = os.path.dirname(os.path.abspath(__file__))
for _candidate in (_HERE, os.path.join(_HERE, "..", "nexhunt")):
    if os.path.isdir(_candidate) and _candidate not in sys.path:
        sys.path.insert(0, _candidate)

# --- shared scoring cases ------------------------------------------------------
# (name, sighting, expected). `expected` is None for "matches nothing". The same
# table is written to catalog_golden.json and asserted again by CatalogTest.kt.

_B = "0000%s-0000-1000-8000-00805f9b34fb"


def _hit(category, family, strength, confidence, *ids):
    return {"category": category, "family": family, "strength": strength,
            "confidence": confidence, "signature_ids": "+".join(ids)}


CASES = [
    # false alarms the v1 catalog raised
    ("device information service is not raven",
     {"transport": "ble", "service_uuids": [_B % "180a"]}, None),
    ("health thermometer and location services are not raven",
     {"transport": "ble", "service_uuids": [_B % "1809", _B % "1819"]}, None),
    ("flock bytes inside another maker's data",
     {"transport": "ble", "mfg": [[0x004C, "c80954 4e".replace(" ", "")]]}, None),
    ("TN bytes inside another maker's data",
     {"transport": "ble", "mfg": [[0x0006, "544e31323334"]]}, None),
    ("Flock-Guest network",
     {"transport": "wifi", "mac": "aa:bb:cc:11:22:33", "ssid": "Flock-Guest"}, None),
    ("word fleet in a name",
     {"transport": "ble", "name": "Fleet Farm Scale"}, None),
    ("word reveal in a name",
     {"transport": "ble", "name": "Reveal Speaker"}, None),
    ("ordinary gadget",
     {"transport": "ble", "name": "Coffee Beans",
      "service_uuids": [_B % "abcd"]}, None),
    ("multicast address never matches a prefix",
     {"transport": "wifi", "mac": "01:00:5e:00:00:01"}, None),

    # flock and raven
    ("flock ssid format",
     {"transport": "wifi", "mac": "aa:bb:cc:11:22:33", "ssid": "flock-a1b2c3"},
     _hit("camera", "flock", "strong", 85, "wifi.ssid.flock_format")),
    ("flock ssid format strong signal",
     {"transport": "wifi", "mac": "aa:bb:cc:11:22:33", "ssid": "Flock-A1B2C3",
      "rssi": -40},
     _hit("camera", "flock", "strong", 95, "wifi.ssid.flock_format")),
    ("flock registered block",
     {"transport": "wifi", "mac": "B4:1E:52:AA:BB:CC"},
     _hit("camera", "flock", "strong", 85, "mac.flock")),
    ("shared module block is only possible",
     {"transport": "wifi", "mac": "a4:cf:12:00:00:01"},
     _hit("camera", "flock", "possible", 40, "mac.flock_module")),
    ("wildcard probe from a module block",
     {"transport": "wifi", "mac": "a4:cf:12:00:00:01", "wildcard_probe": True},
     _hit("camera", "flock", "likely", 65,
          "mac.flock_module", "wifi.probe.wildcard")),
    ("flock manufacturer alone",
     {"transport": "ble", "mfg": [[0x09C8, "aabb"]]},
     _hit("camera", "flock", "likely", 65, "ble.company.flock")),
    ("flock manufacturer with TN serial",
     {"transport": "ble", "mfg": [[0x09C8, "544e3132333435"]]},
     _hit("camera", "flock", "strong", 85,
          "ble.company.flock", "ble.company.flock_serial")),
    ("two independent likely signals become strong",
     {"transport": "ble", "name": "FS-1a2b3c", "mfg": [[0x09C8, "aabb"]]},
     _hit("camera", "flock", "strong", 85,
          "ble.name.flock", "ble.name.flock_loose", "ble.company.flock")),
    ("loose flock name is only possible",
     {"transport": "ble", "name": "Flock-Beacon-1"},
     _hit("camera", "flock", "possible", 40, "ble.name.flock_loose")),
    ("one raven service",
     {"transport": "ble", "service_uuids": [_B % "3100"]},
     _hit("camera", "raven", "likely", 65, "ble.uuid.raven")),
    ("three raven services",
     {"transport": "ble",
      "service_uuids": [_B % "3100", _B % "3200", _B % "3300"]},
     _hit("camera", "raven", "strong", 85,
          "ble.uuid.raven", "ble.uuid.raven_multi")),
    ("shotspotter block",
     {"transport": "wifi", "mac": "d4:11:d6:00:00:01"},
     _hit("camera", "shotspotter", "likely", 65, "mac.shotspotter")),

    # police gear
    ("axon body-cam tag",
     {"transport": "ble", "service_data": [[_B % "fe6c", "425743444556494345"]]},
     _hit("police", "axon", "strong", 85, "ble.tag.bwc", "ble.uuid.axon")),
    ("axon address block",
     {"transport": "ble", "mac": "00:25:df:01:02:03"},
     _hit("police", "axon", "likely", 65, "mac.axon")),
    ("axon name only stays possible",
     {"transport": "ble", "name": "Axon Body 3"},
     _hit("police", "axon", "possible", 40, "ble.name.axon")),
    ("axon pairing network",
     {"transport": "wifi", "mac": "aa:bb:cc:11:22:33", "ssid": "AB3-X81234567"},
     _hit("police", "axon", "likely", 65, "wifi.ssid.axon")),
    ("vehicle router is only possible",
     {"transport": "wifi", "mac": "00:30:44:00:00:01", "ssid": "bus-wifi"},
     _hit("police", "vehicle-router", "possible", 40, "mac.vehicle_router")),
    ("radar block with a longer prefix",
     {"transport": "ble", "mac": "1c:82:59:d1:00:01"},
     _hit("police", "radar", "possible", 40, "mac.radar")),

    # drones
    ("bluetooth remote id",
     {"transport": "ble", "service_data": [[_B % "fffa", "0d0102"]]},
     _hit("drone", "remote-id", "strong", 85, "ble.remoteid")),
    ("wifi remote id",
     {"transport": "wifi", "mac": "aa:bb:cc:11:22:33",
      "vendor_ies": ["fa0bbc0d01f219"]},
     _hit("drone", "remote-id", "strong", 85, "wifi.remoteid")),

    # trackers
    ("separated airtag",
     {"transport": "ble", "mfg": [[0x004C, "12190011223344"]]},
     _hit("tracker", "airtag", "likely", 65, "ble.tracker.apple")),
    ("ordinary apple device",
     {"transport": "ble", "mfg": [[0x004C, "1005011c"]]}, None),
    ("google tag away from its owner",
     {"transport": "ble", "service_data": [[_B % "feaa", "41aabbcc"]]},
     _hit("tracker", "google-tag", "likely", 65, "ble.tracker.google")),
    ("samsung smarttag",
     {"transport": "ble", "service_uuids": [_B % "fd5a"]},
     _hit("tracker", "smarttag", "likely", 65, "ble.tracker.samsung")),
    ("tile",
     {"transport": "ble", "service_uuids": [_B % "feed"]},
     _hit("tracker", "tile", "likely", 65, "ble.tracker.tile")),

    # smart glasses
    ("ray-ban meta frames",
     {"transport": "ble", "mfg": [[0x0D53, "01"]]},
     _hit("glasses", "meta", "likely", 65, "ble.glasses.luxottica")),
    ("snap spectacles",
     {"transport": "ble", "mfg": [[0x03C2, "01"]]},
     _hit("glasses", "snap", "likely", 65, "ble.glasses.snap")),
    ("meta headset is only possible",
     {"transport": "ble", "mfg": [[0x058E, "01"]]},
     _hit("glasses", "meta", "possible", 40, "ble.glasses.meta_any")),
]


class TestCatalogData(unittest.TestCase):

    def setUp(self):
        import catalog
        self.catalog = catalog
        self.data = catalog.load()

    def test_version(self):
        self.assertEqual(self.catalog.VERSION, "nexflock-2")
        self.assertEqual(self.catalog.HASH, "nexflock-v2-rules")

    def test_every_rule_is_complete_and_unique(self):
        ids = [r["id"] for r in self.data["rules"]]
        self.assertEqual(len(ids), len(set(ids)))
        categories = {c["id"] for c in self.data["categories"]}
        self.assertEqual(categories,
                         {"police", "camera", "drone", "tracker", "glasses"})
        for rule in self.data["rules"]:
            for key in ("id", "category", "family", "kind", "values",
                        "strength", "label", "explain"):
                self.assertTrue(rule.get(key), "%s lacks %s" % (rule["id"], key))
            self.assertIn(rule["category"], categories)
            self.assertIn(rule["strength"], ("strong", "likely", "possible"))

    def test_app_asset_is_an_exact_copy(self):
        asset = os.path.join(_HERE, "android", "app", "src", "main", "assets",
                             "catalog.json")
        with open(asset) as a, open(os.path.join(_HERE, "catalog.json")) as b:
            self.assertEqual(a.read(), b.read())


class TestEvaluate(unittest.TestCase):

    def test_cases(self):
        import catalog
        for name, sighting, expected in CASES:
            with self.subTest(name):
                got = catalog.evaluate(**sighting)
                if expected is None:
                    self.assertIsNone(got)
                    continue
                self.assertIsNotNone(got)
                self.assertEqual(
                    {k: getattr(got, k) for k in expected}, expected)

    def test_possible_matches_are_candidates(self):
        import catalog
        weak = catalog.evaluate("ble", name="Axon Body 3")
        self.assertTrue(weak.candidate)
        self.assertEqual(weak.evidence, "candidate")
        strong = catalog.evaluate("wifi", ssid="flock-a1b2c3")
        self.assertFalse(strong.candidate)
        self.assertEqual(strong.evidence, "high")
        self.assertEqual(strong.method, "ssid")


class TestKotlinGolden(unittest.TestCase):

    GOLDEN_PATH = os.path.join(
        _HERE, "android", "app", "src", "test", "resources",
        "catalog_golden.json")

    def test_writes_golden_for_kotlin(self):
        import catalog
        cases = [{"name": n, "input": s, "expected": e} for n, s, e in CASES]
        with open(self.GOLDEN_PATH, "w") as fh:
            json.dump({"catalog_version": catalog.VERSION,
                       "catalog_hash": catalog.HASH, "cases": cases},
                      fh, indent=2, sort_keys=True)


class TestNexbaseFeed(unittest.TestCase):

    def _score(self, **sighting):
        import catalog
        return catalog.evaluate(**sighting)

    def _flock(self):
        return self._score(transport="wifi", ssid="flock-a1b2c3")

    def test_severity_follows_strength(self):
        import feed
        self.assertEqual(feed.severity_for(self._flock()), "high")
        self.assertEqual(feed.severity_for(self._score(
            transport="ble", mac="00:25:df:00:00:01")), "medium")
        self.assertEqual(feed.severity_for(self._score(
            transport="ble", name="Axon Body 3")), "low")

    def test_flock_keeps_its_alert_type_others_use_the_category(self):
        import feed
        self.assertEqual(feed.alert_type(self._flock()),
                         "flock_camera_detected")
        self.assertEqual(feed.alert_type(self._score(
            transport="wifi", ssid="AB3-1")), "police_detected")
        self.assertEqual(feed.alert_type(self._score(
            transport="wifi", vendor_ies=["fa0bbc0d01"])), "drone_detected")

    def test_personal_devices_never_reach_the_fleet_index(self):
        import feed
        tag = self._score(transport="ble", mfg=[[0x004C, "1219aa"]])
        self.assertEqual(feed.feed_records_for_ble(
            tag, address="aa:bb:cc:00:00:01", phone_id="p", name="",
            rssi=-60, seen_at=1.0), [])

    def test_wifi_backend_variant_is_sighting_plus_timeline(self):
        import feed
        records = feed.feed_records_for_wifi(
            self._flock(), mac="AA:BB:CC:11:22:33", phone_id="p1",
            ssid="flock-a1b2c3", channel=6, rssi=-55, seen_at=10.0)
        self.assertEqual([r["record"] for r in records],
                         ["sighting", "timeline"])
        self.assertEqual(records[0]["bssid"], "aa:bb:cc:11:22:33")
        self.assertEqual(records[1]["kind"], "flock_detected")

    def test_wifi_app_variant_adds_geotag_and_alert(self):
        import feed
        records = feed.feed_records_for_wifi(
            self._flock(), mac="aa:bb:cc:11:22:33", phone_id="p1",
            ssid="flock-a1b2c3", channel=6, rssi=-55, seen_at=10.0,
            lat=1.0, lon=2.0, acc=3.0, include_alert=True)
        self.assertEqual([r["record"] for r in records],
                         ["sighting", "alert", "timeline"])
        self.assertEqual(records[0]["lat"], 1.0)
        self.assertEqual(records[1]["dedup_key"], "flock:aa:bb:cc:11:22:33")

    def test_feed_path_uses_phone_id(self):
        import feed
        self.assertEqual(feed.feed_path("/sdcard", "p2"),
                         "/sdcard/sandbox/feeds/nexflock-p2.ndjson")

    def test_append_appends_valid_ndjson_and_creates_parent(self):
        import feed
        with tempfile.TemporaryDirectory() as tmp:
            path = os.path.join(tmp, "a", "b.ndjson")
            feed.append(path, [{"x": 1}])
            feed.append(path, [{"x": 2}])
            with open(path) as fh:
                self.assertEqual([json.loads(l)["x"] for l in fh], [1, 2])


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
        self.assertIn("nexflock-2", catalog_check[0]["detail"])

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


def _beacon_bytes(bssid, ies):
    header = bytes.fromhex("80000000" + "ff" * 6 + bssid * 2 + "0000")
    fixed = bytes(12)
    return header + fixed + ies


def _pcap(path, linktype, frames):
    import struct
    with open(path, "wb") as fh:
        fh.write(struct.pack("<IHHiIII", 0xA1B2C3D4, 2, 4, 0, 0, 65535, linktype))
        for frame in frames:
            fh.write(struct.pack("<IIII", 0, 0, len(frame), len(frame)))
            fh.write(frame)


class TestVendorIes(unittest.TestCase):
    """Wi-Fi Remote ID lives in a vendor element of the beacon."""

    IE = "fa0bbc0d01f219"

    def _frame(self):
        body = bytes.fromhex(self.IE)
        return _beacon_bytes("aabbcc112233",
                             b"\x00\x02hi" + bytes([221, len(body)]) + body)

    def _read(self, linktype, frame):
        import nexflock
        with tempfile.TemporaryDirectory() as tmp:
            path = os.path.join(tmp, "x.pcap")
            _pcap(path, linktype, [frame, frame])
            return nexflock.vendor_ies(path, ("fa0bbc0d",))

    def test_plain_80211(self):
        self.assertEqual(self._read(105, self._frame()),
                         {"aa:bb:cc:11:22:33": self.IE})

    def test_radiotap(self):
        radiotap = bytes.fromhex("0000080000000000")
        self.assertEqual(self._read(127, radiotap + self._frame()),
                         {"aa:bb:cc:11:22:33": self.IE})

    def test_torn_or_missing_file_is_empty(self):
        import nexflock
        self.assertEqual(nexflock.vendor_ies("/no/such.pcap", ("fa0bbc0d",)), {})
        self.assertEqual(self._read(105, self._frame()[:30]), {})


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
        self.assertEqual(events[0]["catalog_version"], "nexflock-2")
        self.assertIn("wifi_hit", names)
        self.assertIn("detect_tick", names)
        self.assertIn("detect_complete", names)
        self.assertIn("restore_complete", names)
        hit = next(e for e in events if e["event"] == "wifi_hit")
        self.assertEqual(hit["mac"], "aa:bb:cc:11:22:33")
        self.assertEqual(hit["ssid"], "flock-a1b2c3")
        self.assertEqual(hit["family"], "flock")
        self.assertEqual(hit["method"], "ssid")
        self.assertEqual(hit["category"], "camera")
        self.assertEqual(hit["strength"], "strong")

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
        self.assertIn("wildcard_probe", hits[0]["method"])
        self.assertEqual(hits[0]["strength"], "strong")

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

    def test_known_device_reports_fresh_signal_for_homing(self):
        beacon = "aa:bb:cc:11:22:33\t666c6f636b2d613162326333\t6\t-55\t1\t1"
        events, _ = self._run({"0x0008": [beacon], "0x0004": []}, on_hits=2)
        names = [e["event"] for e in events]
        self.assertEqual(names.count("wifi_hit"), 1)
        seen = [e for e in events if e["event"] == "wifi_seen"]
        self.assertEqual(seen[0]["mac"], "aa:bb:cc:11:22:33")
        self.assertEqual(seen[0]["rssi"], -55)
        self.assertEqual(seen[0]["family"], "flock")

    def test_frames_older_than_the_last_cycle_are_ignored(self):
        old = "aa:bb:cc:11:22:33\t666c6f636b2d613162326333\t6\t-55\t1\t1\t1000.0"
        events, _ = self._run({"0x0008": [old], "0x0004": []})
        self.assertEqual([e for e in events if e["event"] == "wifi_hit"], [])

    def test_remote_id_beacon_carries_its_payload(self):
        from unittest import mock
        beacon = "aa:bb:cc:11:22:33\t\t6\t-60\t0\t"
        with mock.patch.object(self.nexflock, "vendor_ies", return_value={
                "aa:bb:cc:11:22:33": "fa0bbc0d01f219"}):
            events, _ = self._run({"0x0008": [beacon], "0x0004": []})
        hit = next(e for e in events if e["event"] == "wifi_hit")
        self.assertEqual(hit["category"], "drone")
        self.assertEqual(hit["vendor_ie"], "fa0bbc0d01f219")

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
