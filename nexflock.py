#!/usr/bin/env python3
"""nhnexflock - passive surveillance-gear detector backend for the Nexus 5.

Wi-Fi-only NDJSON bridge for the Nexflock app. Imports nexhunt for the proven
Nexmon radio primitives (ensure_monitor / set_channel / restore_wifi / _tshark
/ parse_aps / convert ...) and reimplements none of them. Runs the Wi-Fi half
of the signature catalog (catalog.py); the app runs the BLE half.
Emits scored wifi_hit events, wifi_seen updates for devices already found, and appends nexbase-shaped feed records to
/sdcard/sandbox/feeds/nexflock-<phone_id>.ndjson on every hit, so the fleet
index picks them up on the next `nexbase --json index` run.

Passive RX only; transmits nothing, so it runs on every hammerhead.

Launched inside the chroot like nexhunt:
    chroot <chroot> /usr/bin/python3 /usr/local/bin/nhnexflock --json <cmd>
"""
import argparse
import json
import os
import shutil
import signal
import struct
import subprocess
import sys
import tempfile
import time

# nexhunt supplies the Nexmon radio primitives. It sits next to us on the
# phone (/usr/local/bin/nexhunt.py in the chroot) or in ../nexhunt in the dev
# tree. Verbatim from wardrive.py:23-29 / nexlens.py — the suite convention.
_HERE = os.path.dirname(os.path.abspath(__file__))
for _candidate in (_HERE, os.path.join(_HERE, "..", "nexhunt")):
    if os.path.isdir(_candidate) and _candidate not in sys.path:
        sys.path.insert(0, _candidate)
import nexhunt   # noqa: E402  (path set up above)
import catalog   # noqa: E402  (local, ships alongside nhnexflock)
import feed      # noqa: E402  (local, ships alongside nhnexflock)

GETPROP = "/system/bin/getprop"
SDCARD_ROOT = "/sdcard"
SESSION_DIR = "/root/nexflock"
BEACON_FILTER = "wlan.fc.type_subtype==0x0008"      # beacons -> APs
PROBE_REQ_FILTER = "wlan.fc.type_subtype==0x0004"   # probe requests -> wildcards
# Match the shape parse_probe_reqs expects: sa, ssid_hex, signal, channel.
PROBE_REQ_FIELDS = [
    "-e", "wlan.sa", "-e", "wlan.ssid",
    "-e", "radiotap.dbm_antsignal", "-e", "wlan.ds.current_channel",
]
TIME_FIELD = ["-e", "frame.time_epoch"]             # appended to both passes
REMOTE_ID_IE = ("fa0bbc0d",)                        # ASTM F3411 vendor element


def _json_emit(payload):
    print(json.dumps(payload, sort_keys=True, default=str), flush=True)


def _phone_id():
    """Stable per-phone id for feed records. Reads
    persist.nethunter.phone_id (settable by the operator via setprop),
    falls back to the kernel hostname, then to 'unknown'."""
    try:
        out = subprocess.check_output(
            [GETPROP, "persist.nethunter.phone_id"], timeout=2).decode().strip()
        if out:
            return out
    except (subprocess.CalledProcessError, OSError, FileNotFoundError,
            subprocess.TimeoutExpired):
        pass
    try:
        node = os.uname().nodename
        if node:
            return node
    except OSError:
        pass
    return "unknown"


def _stop_proc(proc):
    if proc is None or proc.poll() is not None:
        return
    try:
        proc.terminate()
        proc.wait(timeout=5)
    except (subprocess.TimeoutExpired, OSError):
        try:
            proc.kill()
        except OSError:
            pass


def _restore(on_event):
    """Restore Wi-Fi and emit restore_complete. Never let restore crash the
    stream — mirrors wardrive._restore."""
    try:
        result = nexhunt.restore_wifi(verbose=False, record=False)
        on_event({"event": "restore_complete", **result,
                  "connected": result["ok"]})
    except Exception as error:                        # noqa: BLE001
        on_event({"event": "error", "code": "restore_failed",
                  "message": str(error)})


def _default_tcpdump(raw):
    """Return a launcher (call once to spawn tcpdump). Kept as a factory so
    tests can patch `_default_tcpdump` to return a _FakeProc factory."""
    def launch():
        return subprocess.Popen(
            ["tcpdump", "-i", nexhunt.DEFAULT_IFACE, "-U", "-Z", "root",
             "-w", raw],
            stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
    return launch


def detect(channels, dwell_ms=400, on_event=_json_emit, _popen=None):
    """Streaming Wi-Fi scan: park/hop `channels` at `dwell_ms`, tcpdump
    continuously, per-cycle score every fresh beacon + wildcard probe against
    the catalog, and emit `wifi_hit` for each new-or-improved detection.

    Emits detect_started -> wifi_hit* + detect_tick* -> detect_complete ->
    restore_complete. Every wifi_hit also appends (sighting + timeline) to
    the phone's nexbase feed file (best-effort).
    """
    channels = [c for c in channels if nexhunt.channel_supported(c)] or [1, 6, 11]
    dwell = max(dwell_ms, 50) / 1000.0
    phone_id = _phone_id()
    feed_file = feed.feed_path(SDCARD_ROOT, phone_id)
    on_event({"event": "detect_started", "channels": channels,
              "dwell_ms": dwell_ms, "phone_id": phone_id,
              "catalog_version": catalog.VERSION,
              "catalog_hash": catalog.HASH})
    os.makedirs(SESSION_DIR, exist_ok=True)
    session_pcap = os.path.join(
        SESSION_DIR, "nexflock_%d.pcap" % int(time.time()))
    scratch = tempfile.mkdtemp(prefix="nhnexflock_")
    raw = os.path.join(scratch, "cap.pcap")
    snap = os.path.join(scratch, "snap.pcap")
    proc = None
    hits, seen_aps, start = {}, set(), time.time()
    since = start - 1.0                   # only score frames newer than this
    try:
        # ensure_monitor is inside the try/finally so a SIGTERM during the
        # monitor bring-up retry loop still fires _restore. Real bug found
        # on-device: a short timeout in phase 3 caused SIGTERM to land in
        # _enable_monitor's time.sleep(), which propagated KeyboardInterrupt
        # out of detect() *before* the try block, skipping restore entirely.
        nexhunt.ensure_monitor(channels[0])
        launch = _popen or _default_tcpdump(raw)
        proc = launch()
        while True:
            cycle_start = time.time()
            for channel in channels:
                nexhunt.set_channel(channel)
                time.sleep(dwell)
            if nexhunt._pcap_ready(raw):
                converted = True
                try:
                    nexhunt.convert(raw, snap)
                except nexhunt.NexhuntError:
                    converted = False                 # torn tail; retry next cycle
                if converted:
                    fresh = {}
                    _process_beacons(snap, since, hits, fresh, seen_aps,
                                     on_event, phone_id, feed_file)
                    _process_probe_reqs(snap, since, hits, fresh, on_event,
                                        phone_id, feed_file)
                    for mac, seen in fresh.items():
                        on_event({"event": "wifi_seen", "mac": mac, **seen})
                    since = cycle_start - 1.0
            on_event({"event": "detect_tick",
                      "elapsed": int(time.time() - start),
                      "channel": channels[-1], "aps_seen": len(seen_aps),
                      "hits": len(hits),
                      "pcap_bytes": os.path.getsize(raw)
                                    if os.path.exists(raw) else 0})
    except KeyboardInterrupt:
        pass
    finally:
        _stop_proc(proc)
        try:
            if nexhunt._pcap_ready(raw):
                nexhunt.convert(raw, session_pcap)   # classic pcap for export
        except Exception:                             # noqa: BLE001
            pass
        shutil.rmtree(scratch, ignore_errors=True)
        on_event({"event": "detect_complete", "hits": len(hits),
                  "pcap": session_pcap})
        _restore(on_event)
    return 0


def vendor_ies(path, prefixes, since=0.0):
    """{transmitter_mac: ie_hex} for vendor elements starting with `prefixes`
    in the beacons of a classic pcap (plain 802.11 or radiotap)."""
    found = {}
    try:
        with open(path, "rb") as fh:
            header = fh.read(24)
            if len(header) < 24:
                return found
            order = "<" if header[:4] in (b"\xd4\xc3\xb2\xa1",
                                          b"\x4d\x3c\xb2\xa1") else ">"
            linktype = struct.unpack(order + "I", header[20:24])[0]
            while True:
                record = fh.read(16)
                if len(record) < 16:
                    return found
                seconds, _, length, _ = struct.unpack(order + "IIII", record)
                if seconds and seconds < int(since):
                    fh.seek(length, 1)
                    continue
                frame = fh.read(length)
                if linktype == 127 and len(frame) >= 4:      # radiotap
                    frame = frame[struct.unpack("<H", frame[2:4])[0]:]
                if len(frame) < 36 or frame[0] not in (0x80, 0x50):
                    continue
                offset = 36                    # header 24 + fixed fields 12
                while offset + 2 <= len(frame):
                    tag, size = frame[offset], frame[offset + 1]
                    body = frame[offset + 2:offset + 2 + size]
                    offset += 2 + size
                    if tag != 221 or len(body) != size:
                        continue
                    value = body.hex()
                    if value.startswith(prefixes):
                        mac = ":".join("%02x" % b for b in frame[10:16])
                        found[mac] = value
    except OSError:
        return found


def _is_recent(parts, index, since):
    """True unless the line's frame time is known and older than `since`."""
    try:
        return float(parts[index]) >= since
    except (IndexError, ValueError):
        return True


def _emit_hit(on_event, phone_id, feed_file, score, *, mac, ssid, channel,
              rssi, enc, ie=""):
    """Emit one wifi_hit NDJSON event and append the backend variant
    (sighting + timeline) to the nexbase feed. Best-effort feed write; a
    failed append never crashes the stream."""
    seen_at = time.time()
    event = {"event": "wifi_hit", "mac": mac, "oui": mac[:8],
             "ssid": ssid, "channel": channel, "rssi": rssi,
             "category": score.category, "family": score.family,
             "strength": score.strength, "label": score.label,
             "method": score.method, "signature_ids": score.signature_ids,
             "confidence": score.confidence, "evidence": score.evidence,
             "candidate": score.candidate, "seen_at": seen_at}
    if ie:
        event["vendor_ie"] = ie
    on_event(event)
    records = feed.feed_records_for_wifi(
        score, mac=mac, phone_id=phone_id, ssid=ssid, channel=channel,
        rssi=rssi, seen_at=seen_at, enc=enc, include_alert=False)
    if not records:
        return
    try:
        feed.append(feed_file, records)
    except (OSError, IOError):
        pass


def _report(hits, fresh, on_event, phone_id, feed_file, score, *, mac, ssid,
            channel, rssi, enc, ie=""):
    """A new or stronger match becomes wifi_hit; a known one is remembered in
    `fresh` so its current signal is sent as wifi_seen (drives homing)."""
    if score.confidence > hits.get(mac, (0, ""))[0]:
        hits[mac] = (score.confidence, score.family)
        _emit_hit(on_event, phone_id, feed_file, score, mac=mac, ssid=ssid,
                  channel=channel, rssi=rssi, enc=enc, ie=ie)
        return
    seen = {"rssi": rssi, "channel": channel, "family": hits[mac][1]}
    if ie:
        seen["vendor_ie"] = ie
    fresh[mac] = seen


def _process_beacons(snap, since, hits, fresh, seen_aps, on_event, phone_id,
                     feed_file):
    """Score every recent beacon in `snap` against the catalog."""
    lines = nexhunt._tshark(snap, BEACON_FILTER,
                            nexhunt.TSHARK_AP_FIELDS + TIME_FIELD)
    recent = [line for line in lines
              if _is_recent(line.rstrip("\n").split("\t"), 6, since)]
    ies = vendor_ies(snap, REMOTE_ID_IE, since)
    for bssid, info in nexhunt.parse_aps(recent).items():
        seen_aps.add(bssid)
        ssid = info.get("ssid") or ""
        if ssid == "<hidden>":
            ssid = ""
        rssi = info.get("signal", -100)
        ie = ies.get(bssid.lower(), "")
        score = catalog.evaluate("wifi", mac=bssid, ssid=ssid, rssi=rssi,
                                 vendor_ies=[ie] if ie else [])
        if score is None:
            continue
        _report(hits, fresh, on_event, phone_id, feed_file, score,
                mac=bssid, ssid=ssid, channel=info.get("channel", 0),
                rssi=rssi, enc=info.get("enc", ""), ie=ie)


def _process_probe_reqs(snap, since, hits, fresh, on_event, phone_id,
                        feed_file):
    """Score every recent wildcard probe (empty SSID)."""
    lines = nexhunt._tshark(snap, PROBE_REQ_FILTER,
                            PROBE_REQ_FIELDS + TIME_FIELD)
    seen_this_pass = set()
    for line in lines:
        parts = line.rstrip("\n").split("\t")
        if len(parts) < 2 or parts[1] or not _is_recent(parts, 4, since):
            continue
        sa = parts[0].lower()
        if sa in seen_this_pass:
            continue
        seen_this_pass.add(sa)
        rssi = int(parts[2]) if len(parts) > 2 and parts[2] else -100
        channel = int(parts[3]) if len(parts) > 3 and parts[3] else 0
        score = catalog.evaluate("wifi", mac=sa, wildcard_probe=True,
                                 rssi=rssi)
        if score is None:
            continue
        _report(hits, fresh, on_event, phone_id, feed_file, score,
                mac=sa, ssid="", channel=channel, rssi=rssi, enc="")


def _sigterm_stops(_signum, _frame):
    raise KeyboardInterrupt


def _parser():
    parser = argparse.ArgumentParser(prog="nhnexflock --json")
    sub = parser.add_subparsers(dest="command", required=True)
    sub.add_parser("preflight")
    det = sub.add_parser("detect")
    det.add_argument("--channels", nargs="+", type=int, default=[1, 6, 11])
    det.add_argument("--dwell-ms", type=int, default=400, dest="dwell_ms")
    park = sub.add_parser("park")
    park.add_argument("--channel", required=True, type=int)
    park.add_argument("--dwell-ms", type=int, default=400, dest="dwell_ms")
    sub.add_parser("restore")
    return parser


def json_mode(argv):
    nexhunt._ensure_kali_path()
    args = _parser().parse_args(argv)
    try:
        if args.command == "preflight":
            rc = nexhunt._json_preflight()            # nexhunt's own checks
            _json_emit({"event": "check", "name": "catalog_load",
                        "status": "ok",
                        "detail": "%s hash=%s" % (
                            catalog.VERSION, catalog.HASH)})
            return rc
        if args.command in ("detect", "park"):
            channels = ([args.channel] if args.command == "park"
                         else args.channels)
            signal.signal(signal.SIGTERM, _sigterm_stops)
            try:
                return detect(channels, args.dwell_ms)
            finally:
                signal.signal(signal.SIGTERM, signal.SIG_DFL)
        if args.command == "restore":
            _restore(_json_emit)
            return 0
    except (nexhunt.NexhuntError, OSError, ValueError) as error:
        _json_emit({"event": "error", "code": "operation_failed",
                    "message": str(error)})
        return 1
    return 1


USAGE = """nhnexflock - passive surveillance-gear detector (Nexus 5 / Kali chroot)

  python3 nhnexflock --json preflight
  python3 nhnexflock --json detect --channels 1 6 11 --dwell-ms 400
  python3 nhnexflock --json park --channel 6
  python3 nhnexflock --json restore

Passive RX only; imports nexhunt for the radio primitives. See docs/spec.md
for the full event contract.
"""


def main(argv=None):
    argv = list(sys.argv[1:] if argv is None else argv)
    if argv and argv[0] == "--json":
        return json_mode(argv[1:])
    print(USAGE)
    return 0


if __name__ == "__main__":
    sys.exit(main())
