# nexflock — Android ⇄ backend event contract (handoff)

nexflock is the `/sandbox` suite's passive Flock Safety / public-safety camera
detector: a Compose + Material 3 front-end (`com.cypher.nexflock`) over a
Python NDJSON backend (`/usr/local/bin/nhnexflock`, `nexflock.py`), launched
through root as:

```
su -c "chroot /data/local/nhsystem/kali-armhf /usr/bin/python3 /usr/local/bin/nhnexflock --json <cmd>"
```

**Passive RX only, transmits nothing.** No injection, no deauth, no active
scan — the whole app is the safe path, so there's no Advanced-mode gate for
transmit and no authorized-use confirm on Detect. Runs on every hammerhead,
not just the injector.

`nexflock.py` **imports `nexhunt`** for the proven Nexmon primitives
(`ensure_monitor`, `set_channel`, `restore_wifi`, `_tshark`, `convert`,
`parse_aps`, `_pcap_ready`, `_stop_proc`, `_json_preflight`, `_ensure_kali_path`,
`TSHARK_AP_FIELDS`, `DEFAULT_IFACE`, `NexhuntError`, `channel_supported`).
`deploy.sh` ships `nexhunt.py` into the chroot alongside `nhnexflock` or the
import fails.

## The four-place contract

Every backend event/command is wired in **all four** places or the app silently
drops it:

1. **Backend** — `nexflock.py` `--json` handlers (`preflight`, `detect`,
   `park`, `restore`), all installed via `json_mode()`.
2. **`NexflockBridge.kt`** — runs the `su`/`chroot` process, splits NDJSON,
   and stops a run with `signalStop()` = `pkill -TERM -f 'nhnexflock --json detect'`
   AND `... park` (chained so a running detect and a running park both die).
3. **`NexflockModels.kt`** — `BackendEvent` + `BackendEventParser`, the
   `ShellCommand` single-quote escaper, `BackendCommand` constants
   (`CHROOT=/data/local/nhsystem/kali-armhf`, `PYTHON=/usr/bin/python3`,
   `BACKEND=/usr/local/bin/nhnexflock`, `NEXBASE=/usr/local/bin/nexbase`).
4. **`ui/state/UiState.kt`** — the pure `reduceUi(state, event)` fold →
   `StateFlow<UiState>` (via `NexflockViewModel`).

The ViewModel also owns app-side pipelines the backend has no visibility of:
BLE scoring (`BlePipeline` + `BleScoring` + `Catalog`), GPS geotagging
(`GpsPipeline` — platform `LocationManager`, no Play Services), and the
real-time nexbase feed writer (`NexbaseFeedWriter` — writes the app variant
of the feed on every `upsertDetection`; `NexbaseIndexer` triggers a debounced
`nexbase --json index` ~60 s during a live session and one final flush on
`detect_complete`).

## Command surface

| Command | Streaming? | Purpose |
|---|---|---|
| `preflight` | no | delegates to `nexhunt._json_preflight()` + adds `check{name:catalog_load,...}` |
| `detect --channels 1 6 11 --dwell-ms 400` | **yes** | monitor-mode hop, per-cycle score every fresh beacon + wildcard probe |
| `park --channel 6 --dwell-ms 400` | **yes** | single-channel variant that delegates to `detect()` — **never emits `park_*`, always `detect_*`** |
| `restore` | no | return the chip to managed |

`park`'s wire format is `detect_*` events + `state.parkChannel != null` — the
ViewModel's `startPark()` sets `parkChannel` before dispatch, and the reducer
preserves that field across `detect_started` so the UI label reads "Parked
on ch N" instead of the hop line. There are **no** `park_started` /
`park_tick` / `park_complete` events; do not add reducer branches for them.

## Event shapes (one JSON object per stdout line)

**preflight** — `preflight_started` → `check{name,status,detail}` × (nexhunt's
device checks + `catalog_load`) → `device_info{...}` → `preflight_complete{ok}`.
Adds one `check{name:catalog_load, detail:"<version> (<hash>)"}` so the app can
show the loaded catalog identity.

**detect** — `detect_started{channels, dwell_ms, phone_id, catalog_version,
catalog_hash}` → `wifi_hit{mac, ssid, family, method, signature_ids, confidence,
evidence, candidate, rssi, channel, seen_at}` (new-or-improved only) →
`detect_tick{elapsed, channel, aps_seen, hits, pcap_bytes}` →
`detect_complete{hits, pcap}` → `restore_complete{connected, ok, states[],
failure_reason}`. Every `wifi_hit` also appends `(sighting + timeline)`
records to `/sdcard/sandbox/feeds/nexflock-<phone_id>.ndjson`.

**park** — identical to `detect` on the wire (see above).

**errors** — `error{code, message}`; `code=restore_failed` on a nexhunt
`restore_wifi` exception; otherwise generic.

## `phone_id` contract (app must agree with backend)

The nexbase feed file is per-phone (`/sdcard/sandbox/feeds/nexflock-<phone_id>.ndjson`),
so the app-side writer (BLE hits + geotagged alerts) and the backend (Wi-Fi
hits) MUST resolve the same string or one device splits into two nexbase
identities. See `PhoneId.kt` for the resolution cascade — primary source
matches `nexflock.py:_phone_id()` verbatim (`getprop persist.nethunter.phone_id`
over `su`). `PhoneIdTest` pins the cascade against future drift.

## Stop / cleanup path

A streaming `detect`/`park` is stopped by `signalStop()` → two chained
`pkill -TERM -f 'nhnexflock --json detect|park'`. The backend traps
`SIGTERM` (installed in `json_mode`, reset to `SIG_DFL` in `finally`),
which unwinds `detect()` into its `finally` and calls `nexhunt.restore_wifi`
before emitting `restore_complete`. `Process.destroy()` on the `su` wrapper
does not reliably reach the chrooted child, so SIGTERM is the primary
mechanism; `bridge.stop()` is a backstop.

`ViewModel.onCleared()` also fires `signalStop()` when `running || stopping`,
so a mid-scan Activity teardown still triggers the restore path — otherwise
the chip would stay in monitor mode with Wi-Fi disassociated (radio-restore
invariant).

`restore_complete` is what tells the app the session is definitively over
(defensive against the Magisk `su -c` pipe not closing when the chrooted
child exits, which can wedge the bridge's reader thread). The reducer resets
`running/stopping/busy` on that event; the ViewModel then destroys the outer
su process to unblock the reader.

## Radio state is exclusive

Monitor mode disassociates Wi-Fi, so monitor and normal connectivity can
never both be live. Every code path that enters monitor mode must guarantee
`restore_wifi` runs on exit — the backend does this in `finally` /
`atexit` / SIGTERM traps. The Nexus 5 BCM4339 is **2.4 GHz only**; the
2.4 GHz `channel_supported` check drops any 5 GHz channel silently.

`ensure_monitor` sits **inside** `detect`'s try/finally (not before) so a
SIGTERM during the monitor bring-up retry loop still triggers `_restore`.
On-device bug from 2026-08-04 — do not move it out.

## Exports

Exports write to `/sdcard/nexflock/exports/` via `su`. Nexus 5 API-23's
`WRITE_EXTERNAL_STORAGE` reads granted but the process lacks the `sdcard_rw`
gid, so app-side `FileWriter` fails EACCES on this ROM. `ExportWriter` uses
`su cat >` for text (KML/GPX/JSONL/CSV) and `su cp` for the pcap.

## Nexbase real-time integration

nexflock is the first sibling to write into nexbase in **real time**, not via
lazy end-of-session export. `NexbaseFeedWriter` appends the app variant of
the feed (sighting/ble + alert + timeline) on every `upsertDetection`;
`NexbaseIndexer` runs a debounced `nexbase --json index` every 60 s during
a live session and one final flush on `detect_complete`. `NexbaseSyncPill`
surfaces the sync state on the Live and Sessions screens.

The alert `dedup_key` format is `"<family>:<mac_lower>"` so nexbase folds
repeat hits of the same camera into a single alert row. Severity map:
`candidate=True → "low"`, `evidence="high" → "high"`, else `"medium"`.

## Signature catalog — single source of truth

`catalog.json` is the authoritative data (32 32-hex OUIs verbatim from
flock-cube). Both `catalog.py` (Python scoring for Wi-Fi in the backend) and
`Catalog.kt` (Kotlin scoring for BLE in the app) load it. Scoring lives in
code on each side because it's a handful of branches, but the data can't
drift — `test_nexflock.py::TestKotlinGolden::test_writes_golden_for_kotlin`
writes `android/app/src/test/resources/catalog_golden.json` at test time; the
Kotlin `CatalogTest` reads it and asserts each row.

## Build / deploy

```bash
# Backend (from nexflock/)
python3 -m unittest -v                # 72 tests
./deploy.sh                           # adb push to chroot, md5-verified

# App (from nexflock/android/)
JAVA_HOME="/Applications/Android Studio.app/Contents/jbr/Contents/Home" \
  ./gradlew test assembleDebug lintDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

## Proof split — report these SEPARATELY, never imply one from another

A green `unittest` run or a green Gradle build proves **pure-function logic
only**. It proves nothing about the BCM4339 firmware.

- **Build proof** — `./gradlew test assembleDebug lintDebug` green.
- **Unit-test proof (off-device)** — `python3 -m unittest` (72 tests) green;
  JVM tests (`UiStateTest`, `BackendModelsTest`, `NexbaseIndexerTest`,
  `NexflockFeedRecordsTest`, `BleScoringTest`, `CatalogTest`,
  `SessionStoreExportsTest`, `PhoneIdTest`) green.
- **Physical-radio proof** — verified on the physical phone: preflight OK,
  monitor mode entered on ch 1/6/11 hop, `wifi_hit` streamed on real Flock
  test SSID, `restore_complete{connected:true}` after stop. Do not claim
  radio behaviour from unit tests alone.
