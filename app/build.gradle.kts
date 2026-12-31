plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "com.katydid.app"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.katydid.app"
        minSdk = 26
        targetSdk = 35
        versionCode = 88

        // MapLibre ships native .so files for four ABIs. x86 and x86_64 are
        // emulator-only for a phone app, and they were adding ~28 MB of
        // libmaplibre.so that no handset can execute. Dropped.
        //
        // armeabi-v7a stays: 32-bit ARM phones are still in use and this app
        // is for people who keep a phone for years.
        ndk {
            abiFilters += listOf("arm64-v8a", "armeabi-v7a")
        }
        // Raised with EVERY APK from now on. vc60 and vc61 both shipped as
        // 0.9.27, which made it impossible to tell from the phone which build
        // was installed - and the app showed no version at all.
        versionName = "0.9.54"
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
    }

    testOptions {
        unitTests {
            // Robolectric needs the real resources, and CameraIndex.parse uses
            // android.util.JsonReader - a stub in the plain android.jar that
            // would silently "parse" every file into an empty index and let a
            // broken parser pass its own test.
            isIncludeAndroidResources = true
        }
    }

    buildFeatures {
        compose = true
        // Generates BuildConfig.DEBUG, which is what gates the debug-only test
        // sighting out of a release build. AGP 8 defaults this to false, so
        // without it `BuildConfig` simply does not exist and the gate would be
        // a compile error rather than a silent hole - but it has to be asked
        // for explicitly all the same.
        buildConfig = true
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.ui)
    implementation(libs.androidx.ui.graphics)
    implementation(libs.androidx.ui.tooling.preview)
    implementation(libs.androidx.material3)
    implementation(libs.androidx.lifecycle.runtime.compose)
    // ProcessLifecycleOwner: whole-app foreground/background, so radio scanning
    // follows the process rather than one screen's composition.
    implementation(libs.androidx.lifecycle.process)
    implementation(libs.androidx.animation)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.osmdroid.android)
    // Stage 2A: the new map, behind the "New map (test)" switch. osmdroid
    // stays and is still the default - both maps ship in this build so the
    // two can be compared on one phone.
    implementation(libs.maplibre.android.sdk)

    // Test-only. These do not ship: testImplementation never reaches the APK,
    // which the permission diff against vc47 re-confirms on the binary.
    testImplementation(libs.junit)
    testImplementation(libs.robolectric)
}
