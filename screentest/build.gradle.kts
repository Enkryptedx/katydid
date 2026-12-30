plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "com.katydid.screentest"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.katydid.screentest"

        // 31, deliberately. Below API 31 a BLE scan needs the legacy
        // BLUETOOTH and BLUETOOTH_ADMIN permissions, and this app is meant to
        // carry only the permissions it genuinely uses. Everything it measures
        // - PendingIntent scans, foreground-service types, battery saver - is
        // modern-Android behaviour anyway, so an older floor would add
        // permissions to test conditions that no longer apply.
        minSdk = 31
        targetSdk = 35
        versionCode = 1
        versionName = "1"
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

    buildFeatures {
        compose = true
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
    implementation(libs.androidx.material3)
    implementation(libs.kotlinx.coroutines.android)

    testImplementation(libs.junit)
    testImplementation(libs.robolectric)
}
