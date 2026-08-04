#!/usr/bin/env python3
"""nhnexflock - passive Flock Safety camera detector backend for the Nexus 5.

Wi-Fi-only NDJSON bridge for the Nexflock app. Imports nexhunt for the proven
Nexmon radio primitives (ensure_monitor / set_channel / restore_wifi / _tshark
/ parse_aps / convert ...) and reimplements none of them. Runs the Wi-Fi half
of the flock-cube signature catalog (catalog.py); the app runs the BLE half.
Emits scored wifi_hit events and appends nexbase-shaped feed records to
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
                    _process_beacons(
                        snap, hits, seen_aps, on_event, phone_id, feed_file)
                    _process_probe_reqs(
                        snap, hits, on_event, phone_id, feed_file)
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


def _emit_hit(on_event, phone_id, feed_file, score, *, mac, ssid, channel,
              rssi, enc):
    """Emit one wifi_hit NDJSON event and append the backend variant
    (sighting + timeline) to the nexbase feed. Best-effort feed write; a
    failed append never crashes the stream."""
    seen_at = time.time()
    on_event({"event": "wifi_hit", "mac": mac, "oui": mac[:8],
              "ssid": ssid, "channel": channel, "rssi": rssi,
              "family": score.family, "method": score.method,
              "signature_ids": score.signature_ids,
              "confidence": score.confidence, "evidence": score.evidence,
              "candidate": score.candidate, "seen_at": seen_at})
    records = feed.feed_records_for_wifi(
        score, mac=mac, phone_id=phone_id, ssid=ssid, channel=channel,
        rssi=rssi, seen_at=seen_at, enc=enc, include_alert=False)
    try:
        feed.append(feed_file, records)
    except (OSError, IOError):
        pass


def _process_beacons(snap, hits, seen_aps, on_event, phone_id, feed_file):
    """Score every beacon in `snap` against the catalog; emit any new or
    confidence-improved hit."""
    parsed = nexhunt.parse_aps(
        nexhunt._tshark(snap, BEACON_FILTER, nexhunt.TSHARK_AP_FIELDS))
    for bssid, info in parsed.items():
        seen_aps.add(bssid)
        ssid = info.get("ssid") or ""
        rssi = info.get("signal", -100)
        channel = info.get("channel", 0)
        enc = info.get("enc", "")
        oui_hit = catalog.match_wifi_oui_text(bssid)
        score = catalog.score_wifi(oui_hit=oui_hit, ssid=ssid,
                                    wildcard_probe=False, rssi=rssi)
        if score.confidence < 40:
            continue
        if score.confidence <= hits.get(bssid, 0):
            continue                                  # not new, not stronger
        hits[bssid] = score.confidence
        _emit_hit(on_event, phone_id, feed_file, score,
                  mac=bssid, ssid=ssid, channel=channel, rssi=rssi, enc=enc)


def _process_probe_reqs(snap, hits, on_event, phone_id, feed_file):
    """Score every wildcard probe (empty SSID + matching-OUI transmitter)."""
    lines = nexhunt._tshark(snap, PROBE_REQ_FILTER, PROBE_REQ_FIELDS)
    seen_this_pass = set()
    for line in lines:
        parts = line.rstrip("\n").split("\t")
        if len(parts) < 2:
            continue
        sa = parts[0].lower()
        ssid_hex = parts[1]
        if ssid_hex:                                  # not wildcard
            continue
        if not catalog.match_wifi_oui_text(sa):
            continue
        if sa in seen_this_pass:
            continue
        seen_this_pass.add(sa)
        rssi = int(parts[2]) if len(parts) > 2 and parts[2] else -100
        channel = int(parts[3]) if len(parts) > 3 and parts[3] else 0
        score = catalog.score_wifi(oui_hit=True, ssid=None,
                                    wildcard_probe=True, rssi=rssi)
        if score.confidence <= hits.get(sa, 0):
            continue
        hits[sa] = score.confidence
        _emit_hit(on_event, phone_id, feed_file, score,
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


USAGE = """nhnexflock - passive Flock Safety camera detector (Nexus 5 / Kali chroot)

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
