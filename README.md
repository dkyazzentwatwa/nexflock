# nexflock

nexflock is an Android app that tells you when surveillance gear might be
nearby. Cameras, police equipment, drones and tracking tags often send out
Wi-Fi or Bluetooth signals. The app listens for those signals and shows what it
recognises on a radar.

You don't need a rooted phone or any extra hardware.

**[Download nexflock.apk](nexflock.apk?raw=true)** (Android 6 or newer)

## What it can find

| Type | Examples | Keep in mind |
|---|---|---|
| Cameras and sensors | Flock and other license plate readers, Raven and ShotSpotter gunshot sensors | Many cameras send nothing at all |
| Police gear | Axon and other body and car cameras, routers in police vehicles, radios, radar, lightbars | Body camera matches are fairly good. The rest are weak hints |
| Drones | Drones that broadcast Remote ID | Shows where the drone and its pilot say they are |
| Trackers | AirTag, Tile, SmartTag, Google tags | Only alerts you if one seems to be following you |
| Smart glasses | Meta Ray-Ban, Snap, Vuzix | Can't tell whether they are recording |

## Install

1. Open this page on your Android phone.
2. Tap **Download nexflock.apk** above.
3. Open the downloaded file. Android will ask you to allow installs from your
   browser. Allow it, then tap **Install**.
4. Open nexflock, read the three short intro cards and allow the permissions it
   asks for.

The app isn't on the Play Store, so your phone may warn you before installing
it.

## Using it

Turn on Bluetooth, Wi-Fi and Location, then press **Start scanning**.

**The radar.** You're in the middle. Each dot sits where that signal was
strongest, so it gets more accurate as you walk around. It needs GPS, which
works best outdoors. Until GPS locks on, your finds are listed under the radar.

**Sounds.** Each type has its own chirp. To track something down, tap it and
choose **Home in**. The beeps speed up as you get closer. Turn your media volume
up, and check that Do Not Disturb isn't silencing it.

**Other tabs.** *Feed* lists everything found. *Learn* explains each type in
plain language. *More* has your past scans, export and settings.

Keep the screen on while scanning. The scan stops when the screen turns off.

## How sure is it?

Every find has one of three labels.

| Label | What it means | Chirps? |
|---|---|---|
| Strong | The signal is specific to that kind of equipment | Yes |
| Likely | A good match, such as the maker's hardware address | Yes |
| Possible | A hint only. Ordinary devices can match too | No |

Trackers are the exception. Lots of people carry them, so one only chirps after
it has been near you for at least 10 minutes while you travelled 300 meters or
more.

## What it can't do

- It can't hear police radio.
- It can't find anything that is switched off or not transmitting.
- Finding nothing doesn't mean nothing is there.
- A match is a clue, not proof. Don't confront anyone over it, and follow your
  local laws.

nexflock only listens. It never connects to the things it finds and never sends
them anything.

## Privacy

The app has no internet permission, so it can't upload your scans. They stay on
your phone until you export or share them.

An exported file can include the route you walked. Check before you send one to
anybody.

## Rooted mode (optional)

Most people can skip this. The normal mode, called Standard, works on any
phone. Rooted mode puts the Wi-Fi chip into monitor mode, so it also picks up
devices that are only searching for a network, and it saves packet captures.

It was built for the Nexus 5 running Kali NetHunter. To set it up:

1. Get the phone rooted with NetHunter and Nexmon. The
   [nexhunt install guide](https://github.com/dkyazzentwatwa/nexhunt/blob/main/docs/install-from-stock.md)
   walks through it from a factory phone.
2. On a computer with `adb`, download this project and
   [nexhunt](https://github.com/dkyazzentwatwa/nexhunt) into the same parent
   folder. nexflock uses some of nexhunt's code.
3. Plug in the phone and run this from the nexflock folder:

   ```bash
   ./deploy.sh
   ```

4. In the app, go to **More**, then **Settings**, and pick **Rooted**. Allow
   root when Magisk asks, then tap **Run preflight** to check the setup.

Rooted mode turns the phone's Wi-Fi off while it scans and turns it back on when
you stop. On the Nexus 5 it can't measure Wi-Fi signal strength, so **Home in**
doesn't work for Wi-Fi finds there. Use Standard mode for that.

## Tested on

- Nexus 5, Android 6.0.1, both modes
- Pixel XL, Android 10, not rooted

It hasn't been tested on Android 11 or newer. If something breaks on your phone,
please open an issue and say which phone and Android version you have.

## Build it yourself

You need the Android SDK and JDK 17 or newer. From the project folder:

```bash
cd android && ./gradlew assembleRelease
```

The app ends up in `android/app/build/outputs/apk/release/`. It is signed with
your own key, so uninstall the downloaded copy before installing yours.

To run the tests:

```bash
python3 -m unittest
```

```bash
cd android && ./gradlew testDebugUnitTest lintDebug
```

## Where the signatures come from

Every rule lives in [`catalog.json`](catalog.json). It draws on the
earlier flock-cube project, the IEEE hardware
address registry, Bluetooth SIG assigned numbers, the ASTM F3411 Remote ID
standard, and public field reports from RF Sentinel, alpr_detector, FlipDeFlock
and all-cameras-are-beacons.
