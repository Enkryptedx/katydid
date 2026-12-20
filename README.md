# Katydid

Android app. **V1, Stage 1** — scaffold only.

## What this is right now

One screen: a full-bleed green banner reading **Clear**. That is the whole app.

Deliberately *not* here yet (later stages): map, location, permissions,
networking, storage, analytics. The manifest declares **zero permissions**.

## Stack

- Kotlin 2.0.21 · Jetpack Compose (BOM 2024.10.01) · Material 3
- Android Gradle Plugin 8.7.3 · Gradle wrapper
- `compileSdk` / `targetSdk` 35, `minSdk` 26

## Licensing

Project code: **Apache-2.0** (see `LICENSE`).

All dependencies are permissive and GPL-free:

| Dependency | License |
| --- | --- |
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
