"""nexflock signature catalog: loads the rules in catalog.json and scores one
sighting against them.

The data lives in catalog.json; this file and Catalog.kt are two small
evaluators of it. test_nexflock.py writes catalog_golden.json and CatalogTest.kt
asserts the same rows, so the two cannot drift.
"""
import collections
import json
import os
import re

Match = collections.namedtuple(
    "Match",
    ("category", "family", "strength", "confidence", "evidence", "candidate",
     "method", "signature_ids", "label"))

_HERE = os.path.dirname(os.path.abspath(__file__))
_CATALOG_PATH = os.path.join(_HERE, "catalog.json")
_BASE_UUID = "-0000-1000-8000-00805f9b34fb"
_RANK = {"possible": 1, "likely": 2, "strong": 3}
_CONFIDENCE = {1: 40, 2: 65, 3: 85}
_EVIDENCE = {1: "candidate", 2: "medium", 3: "high"}


def load(path=None):
    with open(path or _CATALOG_PATH, "r") as fh:
        return json.load(fh)


_DATA = load()
VERSION = _DATA["version"]
HASH = _DATA["hash"]


def _hex(value):
    return value.replace(":", "").lower()


def _short_uuid(uuid):
    value = uuid.lower()
    if len(value) == 36 and value.startswith("0000") and value.endswith(_BASE_UUID):
        return value[4:8]
    return value


def _search(patterns, text):
    return bool(text) and any(re.search(p, text, re.IGNORECASE) for p in patterns)


def _prefix_hit(prefixes, mac):
    address = _hex(mac or "")
    if len(address) < 6:
        return False
    if int(address[:2], 16) & 0x01:          # group address, never a device
        return False
    return any(address.startswith(_hex(p)) for p in prefixes)


def _rule_matches(rule, s):
    if rule.get("transport") not in (None, s["transport"]):
        return False
    kind, values = rule["kind"], rule["values"]
    data = rule.get("data")
    if kind == "mac_prefix":
        return _prefix_hit(values, s["mac"])
    if kind == "wildcard_probe":
        return s["wildcard_probe"] and _prefix_hit(values, s["mac"])
    if kind == "ssid":
        return s["transport"] == "wifi" and _search(values, s["ssid"])
    if kind == "ble_name":
        return s["transport"] == "ble" and _search(values, s["name"])
    if kind == "company_id":
        return any(company in values and (not data or re.search(data, payload.lower()))
                   for company, payload in s["mfg"])
    if kind == "service_uuid":
        seen = {_short_uuid(u) for u in s["service_uuids"]}
        seen.update(_short_uuid(u) for u, _ in s["service_data"])
        return len(seen.intersection(values)) >= rule.get("min_matches", 1)
    if kind == "service_data":
        return any(_short_uuid(u) in values and (not data or re.search(data, payload.lower()))
                   for u, payload in s["service_data"])
    if kind == "payload_tag":
        blobs = [payload.lower() for _, payload in s["mfg"]]
        blobs += [payload.lower() for _, payload in s["service_data"]]
        for tag in values:
            forward = tag.encode("ascii").hex()
            backward = tag.encode("ascii")[::-1].hex()
            if tag.lower() in (s["name"] or "").lower():
                return True
            if any(forward in blob or backward in blob for blob in blobs):
                return True
        return False
    if kind == "vendor_ie":
        return any(ie.lower().startswith(v) for ie in s["vendor_ies"] for v in values)
    return False


def evaluate(transport, mac="", ssid="", name="", mfg=(), service_uuids=(),
             service_data=(), vendor_ies=(), wildcard_probe=False, rssi=-100):
    """Score one Wi-Fi or BLE sighting. Returns a Match, or None.

    mfg is a list of (company_id, data_hex); service_data of (uuid, data_hex).
    """
    sighting = {
        "transport": transport, "mac": mac, "ssid": ssid, "name": name,
        "mfg": mfg, "service_uuids": service_uuids, "service_data": service_data,
        "vendor_ies": vendor_ies, "wildcard_probe": wildcard_probe,
    }
    matched = [r for r in _DATA["rules"] if _rule_matches(r, sighting)]
    if not matched:
        return None
    best = max(matched, key=lambda r: _RANK[r["strength"]])   # first wins ties
    same = [r for r in matched if r["family"] == best["family"]]
    rank = _RANK[best["strength"]]
    if rank == 2 and len({r["kind"] for r in same if _RANK[r["strength"]] >= 2}) >= 2:
        rank = 3                             # two independent kinds of evidence
    confidence = _CONFIDENCE[rank]
    if rssi is not None and rssi > -50:
        confidence = min(100, confidence + 10)
    strength = next(k for k, v in _RANK.items() if v == rank)
    return Match(
        category=best["category"], family=best["family"], strength=strength,
        confidence=confidence, evidence=_EVIDENCE[rank], candidate=rank == 1,
        method="+".join(dict.fromkeys(r["kind"] for r in same)),
        signature_ids="+".join(r["id"] for r in same), label=best["label"])
