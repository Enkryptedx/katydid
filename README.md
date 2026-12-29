# Katydid

Android app. **V1, Stage 2** — map + foreground location.

## What this is right now

One screen: the green **Clear** banner as a top band, with a full-screen
OpenStreetMap below it centered on your current location.

Deliberately *not* here yet (Stage 3): camera data, proximity alerts,
background location.

## Privacy posture

- **Foreground location only.** `ACCESS_BACKGROUND_LOCATION` is deliberately
  not declared. Location is read only while the app is in the foreground.
- **Zero retention.** No analytics, no telemetry, no crash reporting, no
  accounts. Nothing is written off-device.
- The only network traffic is **OpenStreetMap tile fetches** by osmdroid.
  Tiles are cached in app-private storage (`cacheDir`), so no external
  storage permission is needed.
- Standard permissions only — **no root required**, runs on stock phones.

| Permission | Why |
| --- | --- |
| `INTERNET`, `ACCESS_NETWORK_STATE` | fetch map tiles |
| `ACCESS_FINE_LOCATION`, `ACCESS_COARSE_LOCATION` | show your position on the map |

## Stack

- Kotlin 2.0.21 · Jetpack Compose (BOM 2024.10.01) · Material 3
- osmdroid 6.1.20 (OpenStreetMap, no API key, no account)
- Android Gradle Plugin 8.7.3 · Gradle wrapper
- `compileSdk` / `targetSdk` 35, `minSdk` 26

## Licensing

Project code: **Apache-2.0** (see `LICENSE`).

All dependencies are permissive and GPL-free:

| Dependency | License |
| --- | --- |
| osmdroid-android | Apache-2.0 |
| AndroidX (core-ktx, lifecycle, activity-compose, compose, material3) | Apache-2.0 |
| Kotlin stdlib / compiler plugin | Apache-2.0 |
| Android Gradle Plugin | Apache-2.0 |
| Gradle | Apache-2.0 |

## Build

```sh
export JAVA_HOME=/opt/homebrew/opt/openjdk@17/libexec/openjdk.jdk/Contents/Home
./gradlew assembleDebug
```

Output: `app/build/outputs/apk/debug/app-debug.apk`

Requires `local.properties` with `sdk.dir` pointing at the Android SDK
(git-ignored; machine-specific).

## Install on a device

```sh
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

The debug APK is signed with the local auto-generated debug keystore, so
sideloading needs "install from unknown sources" for whichever app delivers it.

## Prebuilt sideload APKs

Tracked in [`dist/`](dist/) for direct download.

**`dist/katydid-debug.apk` is always the current build** — the filename does
not change between versions, so the same link always serves the latest APK.
Check `versionName` with `aapt dump badging` if you need to know which build
you are holding.

| Build | File |
| --- | --- |
| **Current (0.7.3 — calmer radio alerts)** | **`dist/katydid-debug.apk`** |
| Stage 1 — green banner only | `dist/katydid-stage1-debug.apk` |
| Stage 2 — map + foreground location | `dist/katydid-stage2-debug.apk` |
| Stage 3 — camera proximity alerts | `dist/katydid-stage3-debug.apk` |
| Stage 4 — on-device matching | `dist/katydid-stage4-debug.apk` |

## Offline map imagery

**The map never fetches a tile while you use it.** Live tile fetching was the
last way the app could leak your location: a stream of tile requests is a
stream of coordinates, at street resolution, without the app ever "sending a
location". So background imagery comes from two layers, neither of which
touches the network while you pan or zoom:

1. **A coarse base bundled in the APK** — the whole world at overview zoom and
   the continental US to z8, rendered at build time from public-domain
   [Natural Earth](https://www.naturalearthdata.com/) data by
   [`tools/build-base-tiles/`](tools/build-base-tiles/). About 15 MB, always
   present, identical in every install.
2. **Areas you explicitly saved** — street-level tiles downloaded only when you
   tap **Save this area for offline use**, stored in app-private storage.

The map's tile provider is assembled with **no downloader module at all**
([`OfflineTileProvider.kt`](app/src/main/java/com/katydid/app/OfflineTileProvider.kt)),
so there is no code path from a map gesture to a socket. The only tile download
path is
[`SaveAreaDownloader.kt`](app/src/main/java/com/katydid/app/SaveAreaDownloader.kt),
reachable from that one button.

Zoom into somewhere you have not saved and the map upscales the coarse base and
offers to save the area — it never quietly fetches instead.

The tile source is one swappable constant, `MapTiles.TILE_URL_TEMPLATE`. See
the notes in [`MapTiles.kt`](app/src/main/java/com/katydid/app/MapTiles.kt) for
which sources were measured and why the current one was picked.

## Attribution

Map data © OpenStreetMap contributors — displayed in-app over the map, as the
[OSM attribution guidelines](https://osmfoundation.org/wiki/Licence/Attribution_Guidelines)
require. The bundled coarse base is rendered from Natural Earth, which is
public domain; it is credited in the same on-map strip.

### Offline state maps

The same text is on every release of the state archives
(`state-maps-<build>`) and in `tools/build-state-maps/README.md`:

Map data © OpenStreetMap contributors, available under the Open Database License (ODbL):
<https://www.openstreetmap.org/copyright> · <https://opendatacommons.org/licenses/odbl/1-0/>

Tiles built with [Protomaps](https://protomaps.com/) (basemap build, planetiler).
State and DC boundaries: **US Census Bureau** `cb_2023_us_state_500k` cartographic
boundary files (public domain).

