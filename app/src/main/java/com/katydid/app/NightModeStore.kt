package com.katydid.app

import android.content.Context
import android.content.SharedPreferences

/**
 * Remembers whether night mode is on, across app restarts.
 *
 * ## This is the app's only preference
 *
 * Katydid deliberately wrote nothing of its own: several files still say so,
 * and that claim was worth keeping, because an app that watches radios and
 * says "nothing is stored" should mean it. Charlie asked for night mode to
 * survive the app closing, so there is now exactly one stored value and this
 * is it.
 *
 * What it is: one boolean, "the user turned the red screen on". What it is
 * not, and must never become: anything observed. No device, no address, no
 * sighting, no location, no timestamp, no counter - nothing the scanner saw
 * goes in this file, and nothing in this file is of any interest to anyone who
 * reads it. [FollowMeLog] and [RadioDevices] keep their in-memory-only rule
 * unchanged; the comments there that say "the app writes no SharedPreferences"
 * have been corrected to say what is actually true rather than being quietly
 * left wrong.
 *
 * ## Why SharedPreferences and not DataStore
 *
 * One boolean, read once at startup, written on a tap. DataStore would add a
 * coroutines-flow dependency and an asynchronous first read, and an
 * asynchronous first read is precisely what produces the bright frame this
 * feature exists to avoid: the app would come up in day mode and flip to red a
 * moment later, every launch. [isEnabled] is a synchronous disk read on the
 * main thread, which is the documented, fast path for a committed preference
 * file and the reason the white flash does not happen.
 */
object NightModeStore {

    /** The file. Named for the app, not for the feature, so one file can serve. */
    const val FILE = "katydid_settings"

    /** The one key in it. */
    const val KEY_NIGHT_MODE = "night_mode"

    /**
     * Off on first run.
     *
     * A user who has never heard of night mode must not be handed a red screen
     * and left to work out how to undo it.
     */
    const val DEFAULT = false

    private fun prefs(context: Context): SharedPreferences =
        context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    /** The stored setting, or [DEFAULT] if nothing was ever stored. */
    fun isEnabled(context: Context): Boolean =
        prefs(context).getBoolean(KEY_NIGHT_MODE, DEFAULT)

    /**
     * Store [enabled].
     *
     * `apply`, not `commit`: the value is already live in the composition by
     * the time this runs, so blocking the frame on a disk write would cost a
     * dropped frame to change nothing the user can see. The write survives the
     * process being killed afterwards - `apply` persists through process death,
     * it is only the return value that is asynchronous.
     */
    fun setEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_NIGHT_MODE, enabled).apply()
    }
}
