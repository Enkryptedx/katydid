package com.katydid.app

import android.app.Application

/**
 * Exists for one reason: to install the crash record handler before any
 * Activity, so an exception on any thread at any point in the process's life
 * is written down before Android tears the process away. See [CrashRecords].
 *
 * Not a component: `android:name` on `<application>` adds no activity,
 * service, receiver or provider, and no permission.
 */
class KatydidApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        CrashRecords.install(this)
    }
}
