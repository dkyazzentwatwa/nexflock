# nexflock — design & event contract

## Purpose

Detect surveillance gear (cameras, police equipment, drones, trackers, smart
glasses) by its Wi-Fi and Bluetooth broadcasts. Any Android phone runs
Standard mode; a rooted Nexus 5 runs Rooted mode, described below. Began as a port of the ESP32-S3 [flock-cube](https://github.com/cypher/flock-cube),
with:

- Independent Wi‑Fi (BCM4339 Nexmon monitor) and BLE (Broadcom BT stack)
  radios — no serialization (flock-cube must pause Wi‑Fi 2.2 s out of every
  9 s for BLE).
- Real GPS geotagging (platform `LocationManager`, no Play Services).
- Full integration with the `/sandbox` suite — imports `nexhunt` for the
  Nexmon primitives, writes into `nexbase` in real time.

## Architecture

```
                                +------------------------+
    2.4 GHz Wi-Fi RX  ─────>    | nhnexflock (chroot)    | ── wifi_hit ──┐
    (Nexmon monitor)            |  · imports nexhunt     |               |
                                |  · applies catalog.py  | ── feed ──┐   |
                                +------------------------+           |   |
                                                                     v   v
    BLE advertisements ────>    +------------------------+    +-------------+
    (BluetoothLeScanner,        | NexflockViewModel      |    | nexbase feed|
     app-side, passive)         |  · applies Catalog.kt  |    | /sdcard/... |
                                |  · attaches GPS fix    |    +------+------+
                                |  · upsertDetection     |           |
                                +-----------+------------+           |
                                            |                        |
                    +-----------------------+------------+           v
                    v                                    v    +-------------+
             +------+------+                    +--------+--+  | nexbase     |
             | UiState     | ── reduceUi ────>  | screens   |  | index (~60s)|
             +-------------+                    +-----------+  +-------------+
                                                                     |
                                                                     v
                                                              index.sqlite
                                                              (fleet rollup)
```

## Signature catalog (`catalog.json`)

A list of rules, plus the category text the Learn tab shows. `catalog.py` and
`Catalog.kt` are two small evaluators over it; `android/app/src/main/assets/`
holds an identical copy (a test fails if they differ).

Rule fields: `id, category, family, kind, values, strength, label, explain`,
optionally `data` (regex over the payload hex), `min_matches`, `transport`.

Kinds: `mac_prefix`, `wildcard_probe`, `ssid`, `ble_name`, `company_id`,
`service_uuid`, `service_data`, `payload_tag`, `vendor_ie`.

## Scoring

| Strength | Confidence | `evidence` | Chirps |
|---|---|---|---|
| strong | 85 | `high` | yes |
| likely | 65 | `medium` | yes |
| possible | 40 | `candidate` (`candidate: true`) | no |

`+10` when RSSI is above -50. Two independent kinds at likely or better in one
family make it strong. The strongest matching rule names the family.

## Backend `--json` command surface

| Command | Args | Streaming | Purpose |
|---|---|---|---|
| `preflight` | — | no | Nexhunt's checks + a `check{name:catalog_load}` reporting version/hash |
| `detect` | `--channels N [N ...]` (default `[1,6,11]`), `--dwell-ms N` (default 400) | yes | Wi‑Fi detection loop |
| `park` | `--channel N` (required), `--dwell-ms N` (default 400) | yes | Single-channel `detect` |
| `restore` | — | no | Restore Wi‑Fi to managed |

## NDJSON event contract (Rooted mode)

One JSON object per line.

| Event | Fields | When |
|---|---|---|
| `preflight_started` / `check` / `device_info` / `preflight_complete` | nexhunt standard | preflight |
| `check` | `name: "catalog_load"`, `detail: "nexflock-2 hash=nexflock-v2-rules"` | preflight |
| `detect_started` | `channels`, `dwell_ms`, `phone_id`, `catalog_version`, `catalog_hash` | detect entry |
| `wifi_hit` | `mac, oui, ssid, channel, rssi, category, family, strength, label, method, signature_ids, confidence, evidence, candidate, seen_at`, `vendor_ie?` | new or stronger match |
| `wifi_seen` | `mac, rssi, channel, family`, `vendor_ie?` | a known match heard again (drives homing) |
| `detect_tick` | `elapsed, channel, aps_seen, hits, pcap_bytes` | once per hop cycle |
| `detect_complete` | `hits, pcap` | before restore |
| `restore_complete` | `ok, states, failure_reason, connected` | after restore |
| `error` | `code, message` | any exception path |

`park` delegates to `detect`, so it emits the same events. `vendor_ie` is the
hex of a Remote ID vendor element, decoded only by the app (`RemoteId.kt`).

## Nexbase feed (Rooted mode, police / camera / drone only)

Trackers and smart glasses are other people's personal devices and are never
written. Records go to `/sdcard/sandbox/feeds/nexflock-<phone_id>.ndjson`:

- backend: `sighting` + `timeline` (no GPS);
- app: `sighting` or `ble` + `alert` + `timeline`, with GPS, at most once a
  minute per target unless its confidence improves.

Alert `type` is `flock_camera_detected` for the Flock family, otherwise
`<category>_detected`; timeline `kind` follows the same split. `dedup_key` is
`<family>:<mac_lower>`; severity is `high` / `medium` / `low` for strong /
likely / possible.

## App session

The app owns start, stop and save in both modes.

| Piece | Standard | Rooted |
|---|---|---|
| Wi-Fi | `WifiScanPipeline` → `WifiScan.detect` | `NexflockBridge` → `wifi_hit` / `wifi_seen` |
| Bluetooth | `BlePipeline` → `BleScoring` | same |
| Position, heading | `GpsPipeline`, `CompassPipeline` | same |
| Stop | save immediately | SIGTERM, save on `detect_complete`, sensors off on `restore_complete` |

`AlertLogic` decides chirps, homing beep rate and "signal lost". `TrackerWatch`
says a tag is following after 10 minutes and 300 m. `RadarGeometry` places
targets where they were heard loudest, or at a drone's reported position.

## SIGTERM / restore choreography

Streaming commands install `_sigterm_stops` (raises `KeyboardInterrupt`)
before entering `detect()`, and reset to `SIG_DFL` in `finally`. `detect()`
itself puts the whole loop in `try/except KeyboardInterrupt/finally` that:

1. Stops `tcpdump` (`_stop_proc` — terminate then kill).
2. Converts the raw pcap to a classic pcap at `SESSION_DIR/nexflock_<ts>.pcap`.
3. Removes the scratch dir.
4. Emits `detect_complete`.
5. Calls `_restore(on_event)` → `nexhunt.restore_wifi(verbose=False,
   record=False)` → emits `restore_complete`.

A second SIGTERM during restore does not abort restore because the outer
`json_mode` `finally` reset `SIGTERM = SIG_DFL` before restore runs.

## Testing

`python3 -m unittest` (28 tests) covers the catalog, evaluator, feed, JSON
dispatch, the pcap vendor-element parser and the detect stream. It writes
`catalog_golden.json`, which the Kotlin `CatalogTest` checks row by row.
`./gradlew testDebugUnitTest` (115 tests) covers the pure app logic.

Radio behaviour, sound, compass and drawing are verified on a physical phone.
See `../CLAUDE.md` for the shared architecture.
