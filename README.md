# nexflock

See what is watching. nexflock listens for the Wi‑Fi and Bluetooth signals that
surveillance gear broadcasts, and shows it on a radar:

| Category | Examples | How reliable |
|---|---|---|
| Cameras and sensors | Flock, plate readers, Raven and ShotSpotter gunshot sensors | Good for gear that transmits; many cameras are silent |
| Police gear | Axon and other body/car cameras, vehicle routers, radios, radar, lightbars | Cameras fairly good; the rest are weak hints |
| Drones | Remote ID broadcasts, with the drone's and operator's position | Strong when the drone broadcasts Remote ID |
| Trackers | AirTag, Tile, SmartTag, Google tags | Alerts only when one moves with you |
| Smart glasses | Meta / Ray-Ban, Snap, Vuzix | Finds the glasses, not whether they are recording |

**It only listens.** It never connects to, transmits at, or interferes with
anything it finds. A match is a clue, not proof: do not confront anyone over it,
and follow your local law. It cannot hear police voice radio. "Nothing found"
does not mean nothing is there.

## Two modes

| | Standard (any Android 6+) | Rooted (NetHunter) |
|---|---|---|
| Bluetooth, GPS radar, sounds | yes | yes |
| Wi‑Fi | Android's network scan: access points only, about one scan per 30 s on Android 9+ | Monitor mode: beacons and probe requests, channel hopping, pcap |
| Exports (KML, GPX, JSON, WiGLE CSV) | share sheet | also `/sdcard/nexflock/exports/`, plus pcap |
| nexbase feed | no | yes |

Standard is the default and never runs `su`. Switch under **More → Settings**.
Rooted mode was built for the Nexus 5 (`hammerhead`) and turns the phone's
Wi‑Fi off while scanning.

## Using it

- **Radar:** press Start. You are in the middle; each blip is where that signal
  was loudest, so walk around to sharpen it. Toggle compass or north-up.
- **Sounds:** each category has its own chirp. Possible matches never chirp.
  Tap a target and **Home in** for beeps that speed up as you get closer.
- **Feed / Learn / More:** the list, plain-language explanations, past runs,
  export and settings.

Scanning stops when the screen is off, so the app keeps the screen on.

## Signatures

`catalog.json` is the single list of rules, read by both the backend
(`catalog.py`) and the app (`Catalog.kt`). Sources: the flock-cube catalog, the
IEEE OUI registry, Bluetooth SIG assigned numbers, ASTM F3411 Remote ID, and
public field reports (RF Sentinel, alpr_detector, FlipDeFlock,
all-cameras-are-beacons).

## Build

```bash
python3 -m unittest -v
```

```bash
cd android && JAVA_HOME=/opt/homebrew/opt/openjdk@21 ./gradlew testDebugUnitTest assembleDebug lintDebug
```

```bash
adb install -r android/app/build/outputs/apk/debug/app-debug.apk
```

For Rooted mode also push the backend into the NetHunter chroot:

```bash
./deploy.sh
```

```bash
adb shell "su -c 'chroot /data/local/nhsystem/kali-armhf /usr/bin/python3 /usr/local/bin/nhnexflock --json preflight'"
```

## Status

Checked on a Nexus 5 (Android 6.0.1), in both modes: scanning, the radar with
GPS and compass, target details, past runs, KML export with sharing, preflight,
and Wi-Fi coming back after a Rooted scan.

**Rooted mode on this Nexus 5 has no Wi-Fi signal strength.** Its monitor-mode
frames carry no radio header, so Wi-Fi targets cannot be homed in on and sit on
the radar where they were first heard. Bluetooth is unaffected, and Standard
mode reports Wi-Fi strength.

Not yet checked: the first-find chirps and vibration (no strong target was in
range), a real camera, body cam or drone, a phone without root, joining a
network again after a Rooted scan, and the GPX, JSON and CSV exports.
