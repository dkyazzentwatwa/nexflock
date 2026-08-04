# CLAUDE.md

This file provides guidance to Claude Code (claude.ai/code) when working with code in this repository.

nexflock is the **passive Flock Safety / public-safety camera detector** of the `/sandbox` Nexus 5 /
NetHunter suite (see `../CLAUDE.md` for the shared architecture). It's a port of the ESP32-S3
[flock-cube](https://github.com/cypher/flock-cube) — same signature catalog and scoring model, but on
the phone: independent Wi-Fi and BLE radios (no serialization), real GPS geotagging, screen, and the
whole suite's toolchain around it. **Passive RX only, transmits nothing** — runs on every hammerhead,
not just the injector.

## Depends on nexhunt at runtime

`nexflock.py` **imports `nexhunt`** (via the same two-candidate `sys.path` insert wardriver/nexwatch/
nexlens use) for the proven Nexmon primitives — `ensure_monitor`, `set_channel`, `restore_wifi`,
`_tshark`, `parse_aps`, `convert`, `_pcap_ready`, `_stop_proc`, `_json_preflight`, `_ensure_kali_path`,
`TSHARK_AP_FIELDS`, `DEFAULT_IFACE`, `NexhuntError`, `channel_supported`. `deploy.sh` ships
`nexhunt.py` into the chroot alongside `nhnexflock` or the import fails.

## First cross-sibling real-time integration in the suite

nexflock is the **first sibling to write into nexbase in real time**, not via lazy end-of-session
export. Every scored detection appends nexbase-shaped NDJSON records to
`/sdcard/sandbox/feeds/nexflock-<phone_id>.ndjson`; the Android app also triggers
`nexbase --json index` every ~60 s during a live session so hits land in the fleet SQLite index
within a debounce window. Phase 2 of the plan adds the single-row wire-up to
`sandbox/nexbase/nexbase.py:source_registry()` — until that lands, the feed file grows but nexbase
ignores it. `nexbase.py:_parse_source()` already handles the `"feed"` parser branch (line 877), no
schema change needed.

## Signature catalog — single source of truth

`catalog.json` is the authoritative data (31 32-hex OUIs verbatim from flock-cube — count of 32
verified on 2026-08-04; the initial "31" estimate was wrong by one). Both `catalog.py` (Python
scoring for Wi-Fi in the backend) and `Catalog.kt` (Kotlin scoring for BLE in the app) load it.
Scoring lives in code on each side because it's a handful of branches, but the data can't drift.
`test_nexflock.py::TestKotlinGolden::test_writes_golden_for_kotlin` writes
`android/app/src/test/resources/catalog_golden.json` at test time — the Kotlin `CatalogTest.kt`
reads it and asserts each row, so changing either side without reconciling fails the build.

## Backend (`nexflock.py` → installs as `/usr/local/bin/nhnexflock`)

Wi-Fi-only. `--json` commands:

- `preflight` — delegates to `nexhunt._json_preflight()`, then adds a `check{name:catalog_load,...}`
  event reporting the loaded catalog version + hash.
- `detect --channels 1 6 11 --dwell-ms 400` (streaming) — `detect_started{catalog_version,hash,
  phone_id}` → `wifi_hit{mac,ssid,family,method,signature_ids,confidence,evidence,candidate,rssi,
  channel,seen_at}` (new-or-improved only) → `detect_tick{elapsed,channel,aps_seen,hits,pcap_bytes}`
  → `detect_complete{hits,pcap}` → `restore_complete`. Every `wifi_hit` also appends
  `(sighting + timeline)` records to the nexbase feed. **SIGTERM → clean stop** (`_sigterm_stops`
  installed in `json_mode`, reset to `SIG_DFL` in `finally`).
- `park --channel 6` — single-channel variant that reuses `detect()`.
- `restore` — return the chip to managed.

Two tshark passes per hop cycle: `wlan.fc.type_subtype==0x0008` (beacons -> `parse_aps` -> score),
and `wlan.fc.type_subtype==0x0004` (probe requests) filtered to `wlan.ssid == ""` (wildcard) with
matching-OUI transmitter — the flock-cube wildcard branch (confidence 60).

Scoring policies live in `catalog.py:score_wifi` / `score_ble`, ported verbatim from
`flock-cube/src/detector.cpp:processWifi` (L424-470) and `processBle` (L481-570), including the
load-bearing **Axon-always-candidate** clobber (L548-554) and the `+20` multiple-methods /
`+10` RSSI-strong bonuses.

## Nexbase feed writer (`feed.py`)

Turns a `WifiScoreResult` / `BleScoreResult` into the raw NDJSON record shapes nexbase's
`_store_records` inserts (`sighting`, `ble`, `alert`, `timeline`). Two variants:

- **Backend variant** (`include_alert=False`) — sighting + timeline only. The Python backend has no
  GPS fix at emit time so it can't produce the geotagged alert row.
- **App variant** (`include_alert=True`) — sighting/ble + alert + timeline, with GPS. The Android
  app writes these on `upsertDetection`.

Alert severity map: `candidate=True` → `"low"`, evidence=`"high"` → `"high"`, otherwise `"medium"`.
`dedup_key = "<family>:<mac_lower>"` so nexbase folds repeat hits into the existing alert row.

## Android app (`android/`, `com.cypher.nexflock`) — Phase 4+

Not yet built (Phase 1 covers backend only). Same MVVM/NDJSON pattern as the suite:
`NexflockModels.kt` (`BackendCommand` constants + event parsing), the pure `reduceUi` reducer in
`ui/state`, `NexflockBridge` (su/chroot NDJSON), MVVM `NexflockViewModel`. The app **owns BLE**
(`BluetoothLeScanner` scored via a mirrored `Catalog.kt`) and **owns GPS** (platform
`LocationManager`, no Play Services). Also owns `NexbaseFeedWriter.kt` (writes the app variant of
the feed on every upsert) and `NexbaseIndexer` (debounced 60 s + one final `nexbase --json index`
on `detect_complete`). No transmit gating — the whole app is the safe path.

## Commands

```bash
python3 -m unittest -v                       # backend suite (71 tests)

# Deploy (from this folder):
./deploy.sh                                  # sole attached device
ANDROID_SERIAL=<serial> ./deploy.sh          # pick a device

# Verify on-device:
adb shell "su -c 'chroot /data/local/nhsystem/kali-armhf /usr/bin/python3 /usr/local/bin/nhnexflock --json preflight'"
# Expect: preflight_complete{ok:true} + check{name:catalog_load,detail:nexflock-1 ...}
```

Radio behaviour is verified on the physical phone, not from unit tests. See `docs/spec.md` for the
event contract and Phase 2 for the small nexbase-side wire-up.
