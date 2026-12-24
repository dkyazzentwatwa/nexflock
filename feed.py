"""Nexbase feed writer — turns nexflock's scored detections into the raw
NDJSON records that nexbase's `_parse_source()` 'feed' branch ingests.

Two callers write into the same
    /sdcard/sandbox/feeds/nexflock-<phone_id>.ndjson
file:

  * The Python backend (nexflock.py) — on every emitted `wifi_hit`, appends a
    minimal (sighting + timeline) pair. No GPS, no alert (the backend has no
    fix and would emit weaker evidence than the app).
  * The Android app (NexbaseFeedWriter.kt) — on every upsertDetection,
    appends a full (sighting/ble + alert + timeline) trio with the phone's
    current GPS fix attached.

Both writers are idempotent-safe: nexbase's child-table rows (`sightings`,
`ble_obs`, `alerts`, `timeline`) are per-record, and alerts are deduped by
`dedup_key = "<family>:<mac_lower>"` — so double-writes of the same detection
grow the raw child tables (which the rollup collapses correctly) but keep the
alert row count truthful.

Record shapes match the `_store_records()` branches at nexbase.py:890-956.
"""
import json
import os


FEED_APP_NAME = "nexflock"
FLOCK_ALERT_TYPE = "flock_camera_detected"
# Trackers and smart glasses are other people's personal devices: they stay on
# the phone and never enter the fleet index.
FEED_CATEGORIES = ("police", "camera", "drone")


def feed_path(sdcard_root, phone_id):
    """The canonical path for this phone's nexflock feed file."""
    return os.path.join(
        sdcard_root, "sandbox", "feeds", "nexflock-%s.ndjson" % phone_id)


def alert_type(score):
    """Flock keeps the type nexbase already knows; others use the category."""
    if score.family == "flock":
        return FLOCK_ALERT_TYPE
    return "%s_detected" % score.category


def _shareable(score):
    return score.category in FEED_CATEGORIES


def severity_for(score):
    """Strong -> high, Likely -> medium, Possible -> low."""
    if score.candidate:
        return "low"
    if score.evidence == "high":
        return "high"
    return "medium"


def _norm_mac(mac):
    """Lowercase MAC — matches nexbase's key normalization (case-insensitive
    lookup on bssid throughout)."""
    return (mac or "").lower()


def _dedup_key(score, mac):
    return "%s:%s" % (score.family, _norm_mac(mac))


def _alert_record(score, *, mac, phone_id, ssid, channel, seen_at,
                   client=None, detail_extra=None):
    detail_parts = ["method=%s" % score.method, "confidence=%d" % score.confidence,
                     "family=%s" % score.family]
    if detail_extra:
        detail_parts.append(detail_extra)
    return {
        "record": "alert",
        "dedup_key": _dedup_key(score, mac),
        "type": alert_type(score),
        "severity": severity_for(score),
        "bssid": _norm_mac(mac),
        "ssid": ssid or "",
        "channel": channel,
        "client": client,
        "detail": " ".join(detail_parts),
        "evidence": {
            "signature_ids": score.signature_ids,
            "candidate": score.candidate,
            "evidence_tier": score.evidence,
        },
        "count": 1,
        "first_seen": seen_at,
        "last_seen": seen_at,
        "phone_id": phone_id,
    }


def _timeline_record(score, *, mac, phone_id, seen_at, protocol_note):
    detail = "%s (%s, confidence=%d)" % (
        score.family.capitalize(), score.method, score.confidence)
    return {
        "record": "timeline",
        "ts": seen_at,
        "app": FEED_APP_NAME,
        "kind": "flock_detected" if score.family == "flock"
                else "%s_detected" % score.category,
        "bssid": _norm_mac(mac),
        "detail": detail,
        "phone_id": phone_id,
    }


def feed_records_for_wifi(score, *, mac, phone_id, ssid, channel, rssi,
                           seen_at, enc=None, pmf=None,
                           lat=None, lon=None, acc=None,
                           include_alert=False):
    """Nexbase records for one Wi-Fi hit. Returns 2 records (backend) or 3
    (app, with alert). Empty list for categories that stay on the phone."""
    if not _shareable(score):
        return []
    sighting = {
        "record": "sighting",
        "bssid": _norm_mac(mac),
        "phone_id": phone_id,
        "app": FEED_APP_NAME,
        "signal": rssi,
        "channel": channel,
        "seen_at": seen_at,
        "ssid": ssid or "",
        "enc": enc or "",
        "pmf": bool(pmf) if pmf is not None else False,
        "times_seen": 1,
    }
    if lat is not None and lon is not None:
        sighting["lat"] = lat
        sighting["lon"] = lon
        if acc is not None:
            sighting["acc"] = acc
    records = [sighting]
    if include_alert:
        records.append(_alert_record(score, mac=mac, phone_id=phone_id,
                                       ssid=ssid, channel=channel,
                                       seen_at=seen_at))
    records.append(_timeline_record(score, mac=mac, phone_id=phone_id,
                                     seen_at=seen_at, protocol_note="wifi"))
    return records


def feed_records_for_ble(score, *, address, phone_id, name, rssi, seen_at,
                          company_id=None, service_uuids=None,
                          lat=None, lon=None, acc=None, include_alert=True):
    """Nexbase records for one BLE hit. Returns 2 records (no alert) or 3.
    Empty list for categories that stay on the phone."""
    if not _shareable(score):
        return []
    ble = {
        "record": "ble",
        "address": _norm_mac(address),
        "phone_id": phone_id,
        "app": FEED_APP_NAME,
        "name": name or "",
        "rssi": rssi,
        "seen_at": seen_at,
        "times_seen": 1,
    }
    if company_id is not None:
        ble["company_id"] = company_id
    if service_uuids is not None:
        ble["service_uuids"] = service_uuids
    if lat is not None and lon is not None:
        ble["lat"] = lat
        ble["lon"] = lon
        if acc is not None:
            ble["acc"] = acc
    records = [ble]
    if include_alert:
        records.append(_alert_record(
            score, mac=address, phone_id=phone_id,
            ssid=None, channel=0, seen_at=seen_at,
            detail_extra="name=%s" % (name or "")))
    records.append(_timeline_record(score, mac=address, phone_id=phone_id,
                                     seen_at=seen_at, protocol_note="ble"))
    return records


def append(path, records):
    """Append `records` to `path` as one JSON line each. Creates the parent
    directory if missing. Best-effort — the caller decides how to handle
    IOError."""
    parent = os.path.dirname(path)
    if parent:
        os.makedirs(parent, exist_ok=True)
    with open(path, "a") as fh:
        for record in records:
            fh.write(json.dumps(record, sort_keys=True, default=str))
            fh.write("\n")
