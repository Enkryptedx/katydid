plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
}

/**
 * "Katydid Map Test" - a throwaway prototype, deliberately a SEPARATE MODULE.
 *
 * A product flavour would have been fewer files, but it would have meant
 * editing `app/build.gradle.kts`, and the brief is explicit that the real app
 * must not change. A separate module touches only `settings.gradle.kts`, so
 * `:app` is provably untouched - `git diff` on this branch shows no change to
 * anything under `app/`.
 *
 * Its own applicationId means it installs alongside the real Katydid and gets
 * its own `filesDir`, so it cannot read or damage saved areas, the camera
 * dataset cache, or the encrypted Following-me store.
 *
 * No Compose here on purpose. This prototype answers one question - does
 * MapLibre Native render a bundled PMTiles archive with no network - and a
 * plain View layout is the shortest path to that answer.
 */
android {
    namespace = "com.katydid.maptest"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.katydid.maptest"
        minSdk = 26
        targetSdk = 35
        versionCode = 1
        versionName = "0.1-prototype"

        /**
         * arm64-v8a only.
         *
         * MapLibre Native ships a large .so per ABI (armeabi-v7a, arm64-v8a,
         * x86, x86_64). A universal APK carries all four and most of the size
         * is native code the Pixel will never load. Restricting to arm64-v8a
         * cuts it to the one architecture the test device actually runs.
         *
         * This is a PROTOTYPE-ONLY choice: it makes the APK uninstallable on
         * 32-bit and emulator x86 images, which is fine for a build whose only
         * job is to be sideloaded onto one phone.
         */
        ndk {
            abiFilters += listOf("arm64-v8a")
        }
    }

    buildTypes {
        debug {
            isMinifyEnabled = false
        }
        release {
            isMinifyEnabled = false
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"

        /**
         * PROTOTYPE-ONLY workaround, scoped to :maptest.
         *
         * MapLibre Native 13.8.1 is compiled with Kotlin 2.2.0 metadata and
         * pulls kotlin-stdlib 2.2.10; this project is pinned to Kotlin 2.0.21.
         * The 2.0 compiler refuses to read 2.2 metadata:
         *
         *   "Module was compiled with an incompatible version of Kotlin.
         *    The binary version of its metadata is 2.2.0, expected version is
         *    2.0.0."
         *
         * The alternative - raising `kotlin` in libs.versions.toml - is
         * deliberately NOT taken: that file is shared with :app, so bumping it
         * would change how the real app compiles (and drag the Compose
         * compiler with it). The brief says the real app must not change, and
         * a shared toolchain bump is a change even when no app source moves.
         *
         * So the override lives here, affects only this throwaway module, and
         * is a reason this dependency is not ready for :app as things stand.
         */
        freeCompilerArgs += listOf("-Xskip-metadata-version-check")
    }

    /**
     * The bundled PMTiles archive must NOT be compressed into the APK.
     *
     * MapLibre reads it with byte-range reads against the asset
     * (`pmtiles://asset://...`). A deflated asset cannot be range-read - the
     * platform would have to inflate the whole 29 MB to answer every tile
     * request, which defeats the entire point and would likely just fail.
     */
    androidResources {
        noCompress += listOf("pmtiles")
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.maplibre.android.sdk)
}
