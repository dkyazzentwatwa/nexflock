"""nexflock signature catalog — loads catalog.json and exposes the matchers
and scoring policy used by the Wi-Fi backend and mirrored by Catalog.kt.

Data is single-sourced in catalog.json (versioned alongside this file); the
scoring math is ported verbatim from flock-cube/src/detector.cpp:
    processWifi   L424-470
    processBle    L481-570
Any change to catalog.json or to a scoring branch here MUST be mirrored in
android/app/src/main/java/com/cypher/nexflock/Catalog.kt or the cross-language
parity fixture (see test_writes_golden_for_kotlin in test_nexflock.py) will
fail.
"""
import collections
import json
import os
import re

WifiScoreResult = collections.namedtuple(
    "WifiScoreResult",
    ("confidence", "family", "method", "signature_ids", "candidate", "evidence"))

BleScoreResult = collections.namedtuple(
    "BleScoreResult",
    ("confidence", "family", "method", "signature_ids", "candidate", "evidence"))

_HERE = os.path.dirname(os.path.abspath(__file__))
_CATALOG_PATH = os.path.join(_HERE, "catalog.json")

# One process-wide load. catalog.json is small (~2 KB) and doesn't change at
# runtime, but we keep it lazy so unit tests can override _CATALOG_PATH before
# the first call.
_CACHE = None


def load(path=None):
    """Return the signature catalog dict from catalog.json (cached)."""
    global _CACHE
    if path is not None:
        with open(path, "r") as fh:
            return json.load(fh)
    if _CACHE is None:
        with open(_CATALOG_PATH, "r") as fh:
            _CACHE = json.load(fh)
    return _CACHE


# Constants for callers that want the version without loading the whole dict.
# Kept in sync with catalog.json at load time.
_META = load()
VERSION = _META["version"]
HASH = _META["hash"]

_SSID_FORMAT_RE = re.compile(_META["flock_ssid_regex"], re.IGNORECASE)


# --- matchers -----------------------------------------------------------------

def match_wifi_oui(mac_bytes):
    """True if mac_bytes' first three bytes match a known Flock/vendor OUI.

    Mirrors flock-cube/src/detector.cpp:426 — also rejects group/local MACs
    (bit 0 of the first byte set), so a broadcast/multicast address never
    scores as a Flock OUI even if the low bytes coincidentally match.
    """
    if not mac_bytes or len(mac_bytes) < 3:
        return False
    if mac_bytes[0] & 0x01:               # group/local — reject
        return False
    prefix = "%02x:%02x:%02x" % (mac_bytes[0], mac_bytes[1], mac_bytes[2])
    return prefix in {o.lower() for o in load()["wifi_ouis"]}


def match_wifi_oui_text(mac):
    """Same as match_wifi_oui but for the AA:BB:CC[:DD:EE:FF] text form."""
    if not mac or len(mac) < 8:
        return False
    prefix = mac[:8].lower()
    return prefix in {o.lower() for o in load()["wifi_ouis"]}


def is_flock_ssid_format(ssid):
    """True iff ssid matches ^flock-[0-9a-fA-F]{6}$ (case-insensitive prefix).

    catalog.cpp:125-137 — the strongest single Wi-Fi confirmation. Requires
    EXACTLY six hex characters after "flock-"; two or twelve don't count.
    """
    if not ssid:
        return False
    return bool(_SSID_FORMAT_RE.match(ssid))


def _contains_any(haystack, needles):
    if not haystack:
        return False
    lower = haystack.lower()
    return any(n.lower() in lower for n in needles)


def contains_flock_text(text):
    """catalog.cpp: matchFlockText — flockText tokens for Wi-Fi SSID/probe."""
    return _contains_any(text, load()["flock_text"])


def matches_flock_name(text):
    """catalog.cpp: matchFlockName — BLE advertised-name flock tokens."""
    return _contains_any(text, load()["flock_ble_names"])


def matches_axon_name(text):
    """catalog.cpp: matchAxonCandidate — axon/taser/fleet/body/outpost tokens."""
    return _contains_any(text, load()["axon_ble_names"])


def matches_other_name(text):
    """catalog.cpp: matchOtherCandidate — public-safety non-axon tokens."""
    return _contains_any(text, load()["other_ble_names"])


def count_raven_uuids(uuid_text):
    """Number of raven UUIDs found as substrings in uuid_text (case-insensitive).

    catalog.cpp:109-116 — the count is what tiers raven detections between
    Medium (1-2 hits) and High (3+ hits) in processBle.
    """
    if not uuid_text:
        return 0
    lower = uuid_text.lower()
    return sum(1 for u in load()["raven_uuids"] if u.lower() in lower)


def score_wifi(oui_hit, ssid, wildcard_probe, rssi=-100, method_hint=None):
    """Port of flock-cube/src/detector.cpp:processWifi (L424-470).

    Returns a WifiScoreResult. The caller (backend loop) is responsible for
    dropping records with confidence < 40 — same threshold as the flock-cube
    firmware's addDetection gate at detector.cpp:353.

    Args:
        oui_hit: transmitter address matches a known Flock OUI.
        ssid: the beacon/probe SSID string (may be None or "").
        wildcard_probe: a probe request with empty SSID from a Flock-OUI
            transmitter (the wildcard branch — stronger than a bare OUI hit).
        rssi: signed dBm; ">-50" adds +10 (capped at 100).
        method_hint: "addr1" | "addr3" to record which frame address the
            bare-OUI hit was on. Default "addr2" (the transmitter, where
            nearly all Flock hits land).
    """
    confidence = 0
    method = ""
    signature_ids = ""
    candidate = False   # zero-signal record: not a Flock candidate at all

    # Bare-OUI hit (weakest confirmed evidence — always candidate).
    if oui_hit:
        confidence = 40
        method = "wifi_oui_" + (method_hint or "addr2")
        signature_ids = "wifi.oui.flock"
        candidate = True

    # SSID branches override the bare-OUI values (higher precedence).
    if ssid:
        if is_flock_ssid_format(ssid):
            confidence = 65
            method = "wifi_ssid_format"
            signature_ids = "wifi.ssid.flock_format"
            candidate = False
        elif contains_flock_text(ssid):
            confidence = 50
            method = "wifi_ssid_keyword"
            signature_ids = "wifi.ssid.flock_keyword"
            candidate = True

    # Wildcard probe overrides SSID (a wildcard probe SSID *is* the empty
    # string, and having a Flock-OUI transmitter blast wildcards is strong).
    if wildcard_probe:
        confidence = 60
        method = "wifi_wildcard_probe"
        signature_ids = "wifi.probe.wildcard+wifi.oui.flock"
        candidate = False

    # RSSI bonus — strict > -50 per detector.cpp:465. Cap at 100.
    if rssi is not None and rssi > -50 and confidence > 0:
        confidence = min(100, confidence + 10)

    # Evidence tier follows detector.cpp:467 — candidate wins, then >=65 is
    # high, otherwise medium (which includes zero-confidence records).
    if candidate:
        evidence = "candidate"
    elif confidence >= 65:
        evidence = "high"
    else:
        evidence = "medium"

    return WifiScoreResult(
        confidence=confidence,
        family="flock",
        method=method,
        signature_ids=signature_ids,
        candidate=candidate,
        evidence=evidence,
    )


def score_ble(flock_oui=False, flock_name=False, numeric_name=False,
              manufacturer=False, tn_serial=False, raven_uuid_count=0,
              axon=False, other=False, rssi=-100):
    """Port of flock-cube/src/detector.cpp:processBle (L481-570).

    Accumulates confidence across independent BLE signals and applies the
    +20 multi-method bonus, +10 RSSI-strong bonus, and the load-bearing
    "Axon always candidate" clobber at the end (L548-554).

    Returns a BleScoreResult always; the caller drops records with
    confidence < 40 (same threshold as addDetection at detector.cpp:353).
    """
    confidence = 0
    family = "public-safety"
    candidate = True
    evidence = "candidate"
    methods = []
    ids = []

    if flock_oui:
        confidence += 40
        family = "flock"
        candidate = False
        evidence = "medium"
        methods.append("ble_flock_oui")
        ids.append("ble.oui.flock")
    if flock_name:
        confidence += 45
        family = "flock"
        candidate = False
        evidence = "medium"
        methods.append("ble_flock_name")
        ids.append("ble.name.flock")
    if numeric_name:
        # A numeric-only advertised name is a weak candidate signal.
        confidence += 15
        methods.append("ble_numeric_name")
        ids.append("ble.name.numeric_candidate")
    if manufacturer:
        confidence += 80 if tn_serial else 60
        family = "flock"
        candidate = False
        evidence = "high"
        methods.append("ble_manufacturer")
        ids.append("ble.manufacturer.tn_serial" if tn_serial
                   else "ble.manufacturer.0x09c8")
    if raven_uuid_count:
        confidence += 90 if raven_uuid_count >= 3 else 70
        family = "raven"
        candidate = False
        evidence = "high" if raven_uuid_count >= 3 else "medium"
        methods.append("ble_raven_uuid")
        ids.append("ble.uuid.raven")
    if axon:
        # The load-bearing invariant — this clobbers family/candidate/evidence
        # unconditionally, even if a Flock branch above set them.
        confidence = max(confidence, 45)
        family = "axon"
        candidate = True
        evidence = "candidate"
        methods.append("ble_axon_name_candidate")
        ids.append("ble.name.axon_candidate")
    elif other and family == "public-safety":
        confidence = max(confidence, 42)
        family = "public-safety"
        methods.append("ble_other_public_safety_candidate")
        ids.append("ble.name.public_safety_candidate")

    # +20 bonus when more than one method fired (the flock-cube firmware
    # detects this via `'+' in methods_string`; we count directly).
    if len(methods) > 1:
        confidence = min(100, confidence + 20)
    # +10 RSSI bonus (strict >).
    if rssi is not None and rssi > -50 and confidence > 0:
        confidence = min(100, confidence + 10)

    return BleScoreResult(
        confidence=confidence,
        family=family,
        method="+".join(methods),
        signature_ids="+".join(ids),
        candidate=candidate,
        evidence=evidence,
    )


def match_manufacturer(hex_text):
    """(hit: bool, tn_serial: bool). catalog.cpp:118-123.

    hex_text is the space-separated hex encoding of the BLE manufacturer
    field (e.g. "c8 09 aa bb"). Either byte ordering of the Flock company
    ID counts as a hit; the ASCII "TN" marker sets tnSerial=True which
    later scores +80 (vs +60) in processBle.
    """
    if not hex_text:
        return (False, False)
    lower = hex_text.lower()
    data = load()
    mfg = any(p.lower() in lower for p in data["manufacturer_flock_hex"])
    serial = any(p.lower() in lower for p in data["manufacturer_tn_serial_hex"])
    return (mfg or serial, serial)
