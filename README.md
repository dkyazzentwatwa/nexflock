# nexflock

Passive Flock Safety / public-safety camera detector for the rooted Nexus 5
(`hammerhead`) NetHunter fleet. Port of the ESP32-S3
[flock-cube](https://github.com/cypher/flock-cube) — same signature catalog
and scoring model, but running on the phone with independent Wi‑Fi and BLE
radios, real GPS, and full integration with the `/sandbox` suite.

**Passive receive only.** Monitors 2.4 GHz Wi‑Fi (promiscuous, via Nexmon
monitor mode + tcpdump) and BLE (app-side `BluetoothLeScanner`, passive
scan). Never associates, never transmits — so it runs on every hammerhead,
not just the injector. Monitor mode does interrupt this phone's Wi‑Fi while
active; Android reconnects on its own within a couple of minutes, or
instantly if you toggle Wi‑Fi in Quick Settings.

> Passive receive only — logs publicly-broadcast identifiers of Wi‑Fi and
> BLE devices around you. For authorized surveys; respect local law and
> privacy. **Axon and other public-safety names are candidate signatures
> only** — investigate, do not act on them alone.

## What it detects

- **Flock Safety** — 32 vendor OUIs (only `b4:1e:52` is registered to Flock
  directly; the rest are shared contract-manufacturer blocks so a bare-OUI
  hit is scored as a candidate, not a confirmation), the `Flock-XXXXXX`
  provisioning SSID format, keyword tokens in beacons/probes (`flock`,
  `flck`, `penguin`, `pigvision`, `flockos`, `fs ext battery`, …), BLE
  advertised names and manufacturer bytes (`c8 09` / `09 c8`, TN serial
  marker `54 4e` / `54:4e`).
- **Raven** — eight BLE service UUIDs; 3+ UUIDs on one device scores 90.
- **Axon** *(candidate)* — BLE names `axon`, `taser`, `fleet`, `body 3/4`,
  `outpost`, `lightpost`. **Always `candidate: true`** even if other
  signatures fire — see the flock-cube design note.
- **Other public-safety** *(candidate)* — `watchguard`, `wolfcom`,
  `reveal`, `bodycam`, `alpr`, `public safety`.

## What runs where

| Signal | Runs on | Reason |
|---|---|---|
| Wi‑Fi promiscuous capture + scoring | Kali chroot backend (`nhnexflock`) | Needs root + Nexmon; reuses the shared `nexhunt` primitives |
| Wi‑Fi wildcard probe detection | Kali chroot backend | Second tshark pass on the same snap |
| BLE passive scan + scoring | Android app | No prior art for BlueZ in the suite; `BluetoothLeScanner` is idiomatic and runs concurrent with monitor-mode Wi‑Fi (separate radios) |
| GPS geotagging | Android app | Platform `LocationManager`, no Play Services |
| Nexbase feed write | Both (per hit) | Backend writes minimal sighting+timeline; app adds geotagged alert |
| Session persistence + exports | Android app | `filesDir/sessions/session-*/…` (KML/GPX/JSONL/pcap) |

The backend can be driven headless via adb — the feed file still grows
without the app running, and `nexbase --json index` picks it up on the next
run.

## Build

```bash
# Backend (from this folder):
python3 -m unittest -v                       # 72 tests
./deploy.sh                                  # md5-verified push to the chroot

# Android app (Phase 4+ — not yet built):
# cd android && JAVA_HOME="/Applications/Android Studio.app/Contents/jbr/Contents/Home" \
#   ./gradlew test assembleDebug lintDebug
```

## Verify on-device

```bash
adb shell "su -c 'chroot /data/local/nhsystem/kali-armhf /usr/bin/python3 /usr/local/bin/nhnexflock --json preflight'"
```

Expect a stream ending in `preflight_complete{ok:true}` and a
`check{name:catalog_load,status:ok,detail:nexflock-1 hash=nexflock-v1-passive}`
line.

```bash
adb shell "su -c 'chroot /data/local/nhsystem/kali-armhf /usr/bin/python3 /usr/local/bin/nhnexflock --json detect --channels 6'"
```

Streams `detect_started` → per-hit `wifi_hit` → `detect_tick` (Ctrl-C or
`pkill -TERM -f 'nhnexflock --json detect'` to stop) → `detect_complete` →
`restore_complete`. Also grows
`/sdcard/sandbox/feeds/nexflock-<phone_id>.ndjson` as each hit lands.

## Nexbase integration

nexflock is the first sibling that feeds nexbase in real time (Phase 2 wires
the single-row addition to `nexbase.py:source_registry()` that makes the
feed file part of nexbase's discovery). Until then the feed grows but is
ignored; after Phase 2, `nexbase --json index` sees the new file, parses it
via the existing `"feed"` branch, and rows appear in `sightings`,
`ble_obs`, `alerts`, and `timeline`. Alerts are deduped by
`dedup_key = "<family>:<mac_lower>"` and severity is `high` for confirmed
strong evidence, `medium` for confirmed weaker, `low` for candidate.

## Status

- `compile-ready` — backend passes 71 unit tests off-device.
- `field-proven` — Phase 3 of the plan; not yet.

See `CLAUDE.md` for the Claude Code workflow, `docs/spec.md` for the full
event contract, and `/Users/cypher/.claude/plans/lets-make-a-full-jazzy-seahorse.md`
for the seven-phase execution plan.
