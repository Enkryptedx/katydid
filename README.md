# Katydid

An Android app that listens for tracking and surveillance gear near you, and shows mapped cameras on an offline map. No account. No root.

**Early test build: 0.9.54 (build 88).** It is signed with a test key, is not in any app store, and has not been independently audited. Most alerts have been tested only with simulated signals, not real equipment.

## What it does

- **Camera map:** 199,517 cameras, plate readers and gunshot detectors from OpenStreetMap, dated 2026-12-28, with alerts as you get close.
- **Offline maps:** download any state or DC once and keep it until you delete it. The map follows you and can turn as you drive.
- **Places:** 317,142 hospitals, pharmacies, gas stations, supermarkets, fire stations, police stations and public water taps across the US, kept inside the app. See the nearest ones with distance and direction, or show them on the map, with no internet.
- **Scan:** listens to Bluetooth and WiFi for trackers, body cameras, recording glasses, holster sensors, drones, and gear from makers of police radios, radar, plate readers and vehicle routers.
- **Deep scan:** looks for Bluetooth parts often used in card skimmers.
- **Alerts:** a different buzz for each kind, a "possible police vehicle" notice when several clues appear together, and optional speech if the phone has an offline English voice.
- **Following:** an encrypted, code-locked record of tags that keep showing up near you.
- **Locate:** helps you walk toward a device.

Every match is a possibility, not proof.

## What it cannot do

- Hear anything that is wired, switched off or not transmitting.
- See a camera that is already connected to a WiFi network.
- Hear police radar, police radio or cell signals.
- Hear most Flock cameras, which no longer send a signal a phone can pick up. Use the map for those.
- Listen while the screen is off or another app is open.
- Show a camera nobody has added to OpenStreetMap.
- Promise a place is open or still there. The list is dated 2026-12-31, and some places are missing, moved or closed.
- Give turn-by-turn directions. "Get directions" opens your own map app, which may use the internet.

Finding nothing does not mean nothing is there.

## Offline

The camera list and the places list are inside the app. State maps are files on your phone. GPS comes from satellites. Once your state is downloaded, the map, places, camera alerts and scanning need no internet.

## Privacy

Your location, the devices it hears and your records stay on your phone. There are no analytics, ads or accounts. If the app crashes, a short note stays on the phone and is never sent.

Only three things use the internet, and one switch blocks them all:

1. **The camera list** updates from GitHub by itself when the copy on the phone is more than seven days old. You can turn this off.
2. **State maps** download from GitHub when you tap.
3. **Save this area** downloads street images from the OpenStreetMap France map server when you tap.

Those servers can see your internet address and what was downloaded. A Following report leaves the phone only if you share it. "Get directions" hands your map app the place you picked, not your location.

## Permissions

| Permission | Why |
| --- | --- |
| Internet, network state | The three downloads above |
| Precise and approximate location | Your spot on the map, camera alerts, and WiFi scan results |
| Vibrate | Alert buzzes |
| Bluetooth scan (older Android: Bluetooth, Bluetooth admin) | Listening for Bluetooth devices |
| Nearby WiFi devices, WiFi state, change WiFi state | Listening for WiFi devices |

Android's build tools add one internal permission that gives the app no extra access. Katydid does not ask for background location.

## Get the test build

[katydid-0.9.54-vc88-debug.apk](https://github.com/Enkryptedx/katydid/blob/places-apk/dist/katydid-0.9.54-vc88-debug.apk). Needs Android 8 or newer. Uninstalling Katydid erases its maps and records.

## Build it yourself

Needs the Android SDK and JDK 17.

    ./gradlew :app:assembleDebug
    ./gradlew :app:test

## Credits

- Code: Apache-2.0. See [LICENSE](LICENSE).
- Camera and map data: © OpenStreetMap contributors, ODbL 1.0, [openstreetmap.org/copyright](https://www.openstreetmap.org/copyright)
- Places data: © OpenStreetMap contributors (ODbL 1.0), U.S. Geological Survey, and All The Places (CC0)
- State maps: Protomaps builds, with US Census Bureau state boundaries
- Older map: Natural Earth (public domain) and OpenStreetMap France tiles
- Map display: MapLibre Native (BSD-2-Clause), osmdroid (Apache-2.0)
- Fonts: Inter, Space Grotesk, Noto Sans (SIL Open Font License 1.1)
