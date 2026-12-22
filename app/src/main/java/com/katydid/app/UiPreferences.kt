package com.katydid.app

import android.content.Context

/**
 * The only persistent storage this app writes.
 *
 * ## What is stored
 *
 * Exactly one boolean: whether the "How this works" row on the Nearby screen
 * is expanded. It defaults to **true**, so a first-time user reads the
 * limitations once, and flips to false the moment they collapse it.
 *
 * ## What is deliberately not stored
 *
 * Everything else. No MAC or BSSID, no SSID, no advertised device name, no
 * RSSI, no signature match, no scan timestamp, no location, no fix history,
 * no camera the user tapped. Scan data lives only in the in-memory
 * [RadioDeviceStore], which is pruned continuously and dropped entirely when
 * the app leaves the foreground, and that is unchanged by this class.
 *
 * This file exists so there is exactly one place to audit that claim: if
 * anything other than [KEY_DISCLAIMER_EXPANDED] ever appears below, the
 * zero-retention promise has been broken and the diff will say so plainly.
 *
 * (osmdroid keeps its own unrelated preferences file for tile-cache
 * configuration; that is library configuration, not app data, and carries
 * nothing about the user.)
 */
class UiPreferences(context: Context) {

    private val prefs = context.applicationContext
        .getSharedPreferences(FILE_NAME, Context.MODE_PRIVATE)

    /** Expanded until the user collapses it; remembered across launches. */
    var disclaimerExpanded: Boolean
        get() = prefs.getBoolean(KEY_DISCLAIMER_EXPANDED, true)
        set(value) {
            prefs.edit().putBoolean(KEY_DISCLAIMER_EXPANDED, value).apply()
        }

    private companion object {
        const val FILE_NAME = "katydid_ui"

        /** The one and only key. See the class comment before adding another. */
        const val KEY_DISCLAIMER_EXPANDED = "disclaimer_expanded"
    }
}
