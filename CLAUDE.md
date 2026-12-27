# CLAUDE.md

This file provides guidance to Claude Code (claude.ai/code) when working with code in this repository.

nexflock is the suite's **passive surveillance-gear detector**: cameras, police equipment, drones,
trackers and smart glasses, found by their Wi-Fi and Bluetooth broadcasts. It began as a port of the
ESP32-S3 flock-cube. **Listen only, transmits nothing.**

Unlike its siblings it also runs without root: **Standard** mode (default, any Android 6+) uses
Android's own Wi-Fi scan plus BLE and never runs `su`; **Rooted** mode adds the NetHunter monitor
backend. Keep every `su` call behind the Rooted check. Written for non-technical users, so UI text
is plain language.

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

`catalog.json` is a list of rules (`category, family, kind, values, strength, label, explain`).
`catalog.py` (Wi-Fi in the backend) and `Catalog.kt` (BLE and Standard-mode Wi-Fi) are twin
evaluators. `android/app/src/main/assets/catalog.json` must be an identical copy.
`TestKotlinGolden` writes `android/app/src/test/resources/catalog_golden.json`, which
`CatalogTest.kt` asserts row by row, so change both sides together.

Strength is strong / likely / possible. **Possible never chirps** — put anything that also matches
ordinary devices there (contract-manufacturer OUIs, loose name words, router and radio vendors).
Standard Bluetooth services such as `180a` are never signatures.

## Backend (`nexflock.py` → installs as `/usr/local/bin/nhnexflock`)

Wi-Fi only, Rooted mode. `--json` commands: `preflight`, `detect`, `park`, `restore`. Events are in
`docs/spec.md`; `wifi_hit` is new-or-stronger, `wifi_seen` refreshes a known target's signal.
**SIGTERM → clean stop** (`_sigterm_stops` installed in `json_mode`, reset to `SIG_DFL` in
`finally`). Two tshark passes per hop cycle (beacons, wildcard probe requests) plus a small pcap
parser for Remote ID vendor elements.

## Nexbase feed writer (`feed.py`, `NexflockFeedRecords.kt`)

Police, camera and drone hits only — trackers and glasses are personal devices and stay on the
phone. The backend writes sighting + timeline (no GPS); the app adds the geotagged alert, throttled
to once a minute per target unless confidence improves. Flock keeps `flock_camera_detected`, others
are `<category>_detected`. `dedup_key = "<family>:<mac_lower>"`.

## Android app (`android/`, `com.cypher.nexflock`)

`NexflockViewModel` owns the session in both modes. Sensors: `BlePipeline`, `GpsPipeline`,
`CompassPipeline`, and `WifiScanPipeline` (Standard) or `NexflockBridge` (Rooted). Pure, tested
logic: `ui/state/UiState.kt`, `AlertLogic`, `RadarGeometry`, `TrackerWatch`, `RemoteId`,
`WifiScan`, `FeedThrottle`, `RootCheck`. UI is four tabs (Radar, Feed, Learn, More) in the nexhunt
look: orange is the only brand color, category shows as icon and name.

The Nexus 5's monitor frames have no radiotap header, so Rooted-mode Wi-Fi arrives as
`rssi: -100` (`NO_SIGNAL`); never present that as a reading.

## Commands

```bash
python3 -m unittest -v                       # backend suite (28 tests)
(cd android && JAVA_HOME=/opt/homebrew/opt/openjdk@21 ./gradlew testDebugUnitTest assembleDebug lintDebug)

# Deploy (from this folder):
./deploy.sh                                  # sole attached device
ANDROID_SERIAL=<serial> ./deploy.sh          # pick a device

# Refresh the APK people download from GitHub (bump versionCode first):
(cd android && ./gradlew assembleRelease) && cp android/app/build/outputs/apk/release/app-release.apk nexflock.apk

# Verify on-device:
adb shell "su -c 'chroot /data/local/nhsystem/kali-armhf /usr/bin/python3 /usr/local/bin/nhnexflock --json preflight'"
# Expect: preflight_complete{ok:true} + check{name:catalog_load,detail:nexflock-2 ...}
```

Radio behaviour is verified on the physical phone, not from unit tests. See `docs/spec.md` for the
event contract.
