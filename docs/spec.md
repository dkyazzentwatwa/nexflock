# nexflock — design & event contract

## Purpose

Detect Flock Safety / Raven / Axon / other public-safety RF on the rooted
Nexus 5 fleet. Port of the ESP32-S3 [flock-cube](https://github.com/cypher/flock-cube),
using the same signature catalog and scoring model but with:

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

Single source of truth for the signature *data*. Both `catalog.py` (backend
scoring) and `Catalog.kt` (app BLE scoring) load it — the Python side reads
it from `/usr/local/bin/catalog.json` in the chroot, the Kotlin side from
`android/app/src/main/assets/catalog.json`. Values lifted verbatim from
`flock-cube/src/catalog.cpp`:

- **`wifi_ouis`** — 32 vendor OUIs. Only `b4:1e:52` is registered to Flock
  directly; the other 31 are shared contract-manufacturer blocks, which is
  why a bare-OUI hit scores 40 (candidate) rather than a confirmation.
- **`flock_ssid_regex`** — `^flock-[0-9a-fA-F]{6}$`. Strongest single Wi‑Fi
  confirmation; requires exactly six hex chars after the prefix (two or
  twelve don't count).
- **`flock_text`** / **`flock_ble_names`** / **`axon_ble_names`** /
  **`other_ble_names`** — case-insensitive substring tokens for beacon SSID
  keywords and BLE advertised names.
- **`raven_uuids`** — 8 BLE service UUIDs; 1–2 hits score 70, 3+ score 90.
- **`manufacturer_flock_hex`** — `c8 09` and `09 c8` (both byte orderings).
- **`manufacturer_tn_serial_hex`** — `54 4e` and `54:4e` (Flock TN serial
  marker; sets `tn_serial=True` and scores +80 instead of +60).
- **`entries`** — the 8-row signature table (id/family/tier/note/active)
  serialized into each session's manifest.

Version starts at `nexflock-1`; `derived_from` records the flock-cube
upstream version.

## Scoring policies

Ported verbatim from `flock-cube/src/detector.cpp`:

- **`score_wifi(oui_hit, ssid, wildcard_probe, rssi)`** — `processWifi`
  L424-470. Bare OUI = 40 (candidate); keyword SSID = 50 (candidate);
  exact SSID format = 65 (confirmed high); wildcard probe + OUI = 60
  (confirmed medium). `+10` for `rssi > -50`, capped at 100. Below 40 is
  dropped by the caller. Tier: candidate wins over confidence value.
- **`score_ble(**signals)`** — `processBle` L481-570. Accumulates: flock
  OUI +40, flock name +45, numeric name +15, manufacturer +60 (or +80 with
  TN serial), raven +70 (or +90 for 3+ UUIDs), axon `max(_, 45)`, other
  `max(_, 42)`. `+20` when more than one signal fires; `+10` for `rssi >
  -50`. **Axon branch runs last and clobbers `family="axon"`,
  `candidate=True`, `evidence="candidate"` unconditionally** — the
  load-bearing invariant.

## Backend `--json` command surface

| Command | Args | Streaming | Purpose |
|---|---|---|---|
| `preflight` | — | no | Nexhunt's checks + a `check{name:catalog_load}` reporting version/hash |
| `detect` | `--channels N [N ...]` (default `[1,6,11]`), `--dwell-ms N` (default 400) | yes | Wi‑Fi detection loop |
| `park` | `--channel N` (required), `--dwell-ms N` (default 400) | yes | Single-channel `detect` |
| `restore` | — | no | Restore Wi‑Fi to managed |

## NDJSON event contract

All events are lowercase, one JSON object per line, `event` key first.

| Event | Fields | When |
|---|---|---|
| `preflight_started` / `check` / `device_info` / `preflight_complete` | (nexhunt-standard) | preflight, delegated |
| `check` | `name: "catalog_load"`, `status: "ok"`, `detail: "nexflock-1 hash=nexflock-v1-passive"` | after preflight, our layer |
| `detect_started` | `channels: [int]`, `dwell_ms: int`, `phone_id: str`, `catalog_version: str`, `catalog_hash: str` | detect entry |
| `wifi_hit` | `mac`, `oui`, `ssid`, `channel`, `rssi`, `family`, `method`, `signature_ids`, `confidence: int (>=40)`, `evidence: "candidate"|"medium"|"high"`, `candidate: bool`, `seen_at: float` | per new/improved match |
| `detect_tick` | `elapsed: int`, `channel: int`, `aps_seen: int`, `hits: int`, `pcap_bytes: int` | once per hop cycle |
| `detect_complete` | `hits: int`, `pcap: str` (chroot path) | `finally`, before restore |
| `restore_complete` | `ok: bool`, `states: [...]`, `failure_reason: str`, `connected: bool` | `finally`, after complete |
| `error` | `code: str`, `message: str` | any exception path |

The Kotlin reducer aliases `park_*` on top of `detect_*` so `park` reuses
the `detect` code path without emitting a second event flavor.

## Nexbase feed writer

Every `wifi_hit` also appends nexbase-shaped NDJSON records to
`/sdcard/sandbox/feeds/nexflock-<phone_id>.ndjson`, matching the shapes
`nexbase.py:_store_records()` inserts:

- **`sighting`** (Wi‑Fi) — `{record, bssid, phone_id, app:"nexflock",
  signal, channel, seen_at, ssid, enc, pmf, times_seen[, lat, lon, acc]}`
- **`ble`** — `{record, address, phone_id, app:"nexflock", name, rssi,
  seen_at, times_seen[, company_id, service_uuids, lat, lon, acc]}`
- **`alert`** — `{record, dedup_key:"<family>:<mac_lower>",
  type:"flock_camera_detected", severity:"high"|"medium"|"low", bssid,
  ssid, channel, client, detail, evidence, count, first_seen, last_seen,
  phone_id}`
- **`timeline`** — `{record, ts, app:"nexflock", kind:"flock_detected",
  bssid, detail, phone_id}`

Backend writes minimal `[sighting, timeline]` (no GPS available); the
Android app writes `[sighting|ble, alert, timeline]` with GPS attached.
Both writes are safe under repeated ingestion — nexbase's child tables are
per-record and alerts are deduped by `dedup_key`.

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

`test_nexflock.py` — 72 tests split across:

- `TestCatalogData` (8) — `catalog.json` loads, correct version/hash/counts.
- `TestMatchers` (20) — OUI-by-bytes / OUI-by-text / SSID format / text
  contains / name matchers / raven UUID counting / manufacturer bytes.
- `TestWifiScoring` (8) — every branch of `processWifi` including RSSI
  boundary at exactly `-50` (no bonus).
- `TestBleScoring` (16) — every branch of `processBle` including the
  Axon-clobber invariant and the multi-signal +20 bump.
- `TestNexbaseFeed` (10) — severity mapping, record shapes for backend +
  app variants, dedup_key format, `append()` is append-not-truncate.
- `TestKotlinGolden` (1) — writes
  `android/app/src/test/resources/catalog_golden.json` for Phase 4's
  `CatalogTest.kt` to consume, self-checking every row before write.
- `TestJsonDispatch` (4) — preflight delegates + adds catalog check;
  park reduces to single-channel detect; SIGTERM installed and reset;
  restore delegates.
- `TestDetectStream` (4) — full event stream shape, below-threshold
  dropped, wildcard probe emits, feed writer appends 2 records per hit.

Radio behaviour is verified on the physical phone (Phase 3), not from
these unit tests. See `../CLAUDE.md` for the shared architecture.
