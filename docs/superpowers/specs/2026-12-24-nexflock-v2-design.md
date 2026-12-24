# nexflock v2: a surveillance-gear detector anyone can use

## Context
nexflock only finds Flock/Raven/Axon-style signatures, needs a rooted Nexus 5 for Wi-Fi, and
looks different from the newly restyled nexhunt. You want it to:
- look like nexhunt,
- have a GPS radar and beeping,
- cover police gear, cameras/sensors, drones, trackers and smart glasses,
- be usable by non-technical people on any Android phone, with a Rooted / Standard switch.

It stays receive-only. No transmitting, no connecting to anything found.

## Two modes (picked in Settings)
| | Standard (any Android) | Rooted (NetHunter) |
|---|---|---|
| Bluetooth, GPS radar, beeps | yes | yes |
| Wi-Fi | Android's own network scan (slower; Android limits how often) | monitor mode: probe requests, channel hopping, pcap |
| Exports | share sheet | also `/sdcard`, nexbase feed |

Standard is the default. If an `su` binary exists, the first run offers Rooted. The app never
triggers a root prompt unless Rooted is chosen.

## Phases (each ends with tests passing and a commit)

### 1. Fix false alarms, make the catalog data-driven (before any beeping)
Current bugs in `catalog.json` / `catalog.py` / `Catalog.kt`:
- `180a`, `1809`, `1819` are ordinary Bluetooth services but count as Raven. Keep only `3100`-`3500`.
- `c8 09` and `54 4e` match anywhere in any manufacturer data. Require company ID `0x09C8`, and `TN` only inside it.
- Loose name words (`fleet`, `reveal`, `flock`) match innocent devices. Anchor them or make them weak.
- Some Flock OUIs belong to Espressif, Samsung or Sony hardware. Make them weak.

Catalog v2 is a list of rules: `id, category, kind, value, strength, label, plain_explanation`.
Kinds: MAC prefix, SSID pattern, BLE name, company ID, service UUID, service-data tag, Wi-Fi vendor IE.
Strengths: **Strong / Likely / Possible**. Possible shows on screen and never beeps.
`catalog.py` and `Catalog.kt` each become a small rule evaluator. Keep the golden-fixture parity
test, and copy `catalog.json` into `android/app/src/main/assets/` with a test that they match.

### 2. New categories (mostly rules)
- **Police gear:** Axon OUIs `00:25:DF`, `D8:1F:65`, the `BWCDEVICE` tag, company ID `0x034D`, `AB2-/AB3-/AB4-` SSIDs, Utility, Digital Ally, WatchGuard Video. Vehicle routers, radios, radar and lightbar prefixes are all Possible.
- **Cameras and sensors:** Flock (SSID must be exactly `Flock-` + 6 hex to be Strong), other plate-reader vendors, Raven, ShotSpotter.
- **Drones:** Remote ID, service `0xFFFA` / Wi-Fi IE `FA:0B:BC`. New `RemoteId.kt` decodes drone and operator position. The backend passes the raw bytes through so there is one decoder.
- **Trackers:** AirTag, Tile, SmartTag, Google tags. They alert only when one appears to be following you (seen over 10+ minutes and 300+ m). Address rotation means this can miss some.
- **Smart glasses:** Meta/Luxottica and Snap company IDs.

Identifiers come from the IEEE and Bluetooth registries and public field reports (RF Sentinel,
alpr_detector, FlipDeFlock, all-cameras-are-beacons). Re-check each against its source when
adding it. No GPL code is copied, and the sources are credited in the app.

Behavior change: "Axon is always a candidate" stays for name-only matches. The Axon tag and
OUIs now rank higher.

### 3. nexhunt look, simpler navigation
- Port nexhunt's `ui/theme/{Color,Theme,Type}.kt`, `Wordmark`, spine `SectionCard` and `SectionHeader` from the current uncommitted working tree of `../nexhunt`, plus the orange launcher tint.
- Orange is the only brand color. Category is shown by icon and name, strength by brightness and a word.
- Six tabs become four: **Radar · Feed · Learn · More** (More holds past runs, export, settings, signatures). The Live screen merges into Radar.

### 4. Radar and sound
- `RadarGeometry.kt` (pure, tested): distance and bearing from you to where each target was heard loudest.
- `RadarScreen.kt`: range rings, auto zoom, compass heading-up or north-up, track trail, tap a blip for details. Drones show their reported position.
- Add `lastRssi` to `Detection`. The existing merge keeps only the maximum, which cannot drive homing.
- `Alerter.kt`: a distinct chirp and vibration per category on first find; tap **Home in** to get beeps that speed up with signal strength and a "signal lost" tone. Mute button. Screen stays on while scanning.

### 5. Standard mode
- `WifiScanPipeline.kt` (`WifiManager` scan results) beside the existing `BlePipeline` and `GpsPipeline`.
- The app owns session start, stop and save. Today it depends on the backend's `detect_complete` in `NexflockViewModel`.
- Exports go to app storage plus share sheet; `su` paths run only in Rooted mode.
- Manifest: drop `neverForLocation` on `BLUETOOTH_SCAN` (it can filter beacons), add `VIBRATE` and Wi-Fi state permissions.

### 6. Plain language
- A three-card intro and a Learn tab: what each thing is, how sure the app is, what it does not mean.
- Honest limits in the app: it cannot hear police voice radio, many cameras stay silent, "nothing found" is not "nothing there", and drones or routers are not necessarily police.

Nexbase gets only police gear, cameras, sensors and drones. Trackers and glasses are personal
devices and stay on the phone. Alert types become `<category>_detected`, with the Flock type unchanged.

## Not in this round
Background scanning with the screen off, Play Store release, share cards for social media,
software-defined radio.

## Also update
`README.md`, `CLAUDE.md`, `docs/spec.md`, the authorized-use wording, and save this design to `docs/superpowers/specs/`.

## Verification
- `python3 -m unittest -v` and `cd android && ./gradlew testDebugUnitTest assembleDebug`.
- False-alarm tests: a `180a` device, random manufacturer bytes and `Flock-Guest` produce no alert.
- On the Nexus 5 (Rooted): `./deploy.sh`, preflight, scan, stop, confirm Wi-Fi is restored.
- On a non-rooted phone (Standard): full run with no root prompt, then export through the share sheet.
- Live targets from a second phone: a hotspot named `Flock-A1B2C3`, and nRF Connect advertising `0x3100` and the Axon company ID. Check the chirp, the radar blip and homing speeding up as you approach.
- Walk outside to check blip direction against the real location. Drone, AirTag and glasses rules are covered by byte-level unit tests unless you have the hardware.
