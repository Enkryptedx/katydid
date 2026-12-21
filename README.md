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
| **Current (0.4.2 — marker/filter polish)** | **`dist/katydid-debug.apk`** |
| Stage 1 — green banner only | `dist/katydid-stage1-debug.apk` |
| Stage 2 — map + foreground location | `dist/katydid-stage2-debug.apk` |
| Stage 3 — camera proximity alerts | `dist/katydid-stage3-debug.apk` |
| Stage 4 — on-device matching | `dist/katydid-stage4-debug.apk` |

## Attribution

Map data © OpenStreetMap contributors — displayed in-app over the map, as the
[OSM attribution guidelines](https://osmfoundation.org/wiki/Licence/Attribution_Guidelines)
require.
