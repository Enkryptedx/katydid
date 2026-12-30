package com.katydid.app

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext

/**
 * The user's choices, on disk, in plain `SharedPreferences`.
 *
 * `filesDir`-backed and `MODE_PRIVATE`, so they survive a restart AND an
 * app update (an update keeps the app's private storage; only an uninstall
 * clears it). Every key has a default written here, next to the sentence
 * Settings shows for it, so the two cannot drift.
 *
 * ## What connects to the internet
 *
 * Found by reading every network call in the code (HttpURLConnection is the
 * only client; MapLibre's styles, fonts and sprites are `asset://`; osmdroid
 * has no downloader module; the Following report goes to the share sheet):
 *
 * 1. [KEY_AUTO_UPDATE_CAMERAS] - the camera list. Fetched from one fixed
 *    public URL on app start when the cached copy is missing or older than
 *    seven days, and when "Update" is tapped. The ONLY thing that connects
 *    without a tap. Default ON (today's behaviour).
 * 2. State maps - a whole state, from the public release page. Only when
 *    Download / Resume / Download all is tapped; WiFi only unless mobile
 *    data is allowed for that one download. No switch needed: it never
 *    connects by itself.
 * 3. Save this area - map tiles for the streets on screen, from
 *    OpenStreetMap France. Only when "Save" is tapped. Same.
 *
 * [KEY_OFFLINE_ONLY] - "Never use the internet" - blocks all three.
 */
object Settings {
    private const val FILE = "katydid_settings"

    const val KEY_AUTO_UPDATE_CAMERAS = "auto_update_cameras"
    const val KEY_OFFLINE_ONLY = "offline_only"
    const val KEY_MAP_STYLE_NEW = "map_style_new"
    const val KEY_METRIC = "metric_units"
    const val KEY_HEADING_UP = "map_heading_up"

    /** Whether Katydid may say alerts out loud. Off unless asked for. */
    const val KEY_SPEAK_ALERTS = "speak_alerts"

    /** Whether the first-start state-map offer has ever been shown. */
    const val KEY_STATE_OFFER_ASKED = "state_offer_asked"

    const val DEFAULT_AUTO_UPDATE_CAMERAS = true
    const val DEFAULT_OFFLINE_ONLY = false

    /** The new map is the normal map now; the old one is the fallback. */
    const val DEFAULT_MAP_STYLE_NEW = true

    /** Feet and miles unless the user asks for metres and kilometres. */
    const val DEFAULT_METRIC = false

    /** The map turns the way you are going; north-up is the choice. */
    const val DEFAULT_HEADING_UP = true

    private fun prefs(context: Context): SharedPreferences =
        context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    fun autoUpdateCameras(context: Context): Boolean = prefs(context).getBoolean(KEY_AUTO_UPDATE_CAMERAS, DEFAULT_AUTO_UPDATE_CAMERAS)
    fun offlineOnly(context: Context): Boolean = prefs(context).getBoolean(KEY_OFFLINE_ONLY, DEFAULT_OFFLINE_ONLY)
    fun mapStyleNew(context: Context): Boolean = prefs(context).getBoolean(KEY_MAP_STYLE_NEW, DEFAULT_MAP_STYLE_NEW)
    fun metric(context: Context): Boolean = prefs(context).getBoolean(KEY_METRIC, DEFAULT_METRIC)
    fun headingUp(context: Context): Boolean = prefs(context).getBoolean(KEY_HEADING_UP, DEFAULT_HEADING_UP)
    fun speakAlerts(context: Context): Boolean = prefs(context).getBoolean(KEY_SPEAK_ALERTS, false)
    fun stateOfferAsked(context: Context): Boolean = prefs(context).getBoolean(KEY_STATE_OFFER_ASKED, false)

    fun set(context: Context, key: String, value: Boolean) {
        prefs(context).edit().putBoolean(key, value).apply()
        if (key == KEY_OFFLINE_ONLY) {
            OfflineSwitch.on = value
            // Right away, not at the next start: anything mid-transfer stops.
            if (value) OfflineSwitch.cancelAll()
        }
    }

    /**
     * The one question every network call asks before opening a connection.
     * Pure over the two switches, so it is tested without a Context.
     */
    fun networkAllowed(offlineOnly: Boolean, featureSwitch: Boolean = true): Boolean = !offlineOnly && featureSwitch

    /** May the camera list refresh itself right now? */
    fun mayAutoUpdateCameras(context: Context): Boolean =
        networkAllowed(offlineOnly(context), autoUpdateCameras(context))

    /** May a tap-started download (state map, saved area, Update button) connect? */
    fun mayConnectOnTap(context: Context): Boolean = networkAllowed(offlineOnly(context))

    /** The sentence shown when "Never use the internet" blocks something. */
    const val BLOCKED_BY_OFFLINE = "\u201cNever use the internet\u201d is on in Settings, so nothing was downloaded."
}

/**
 * What a running download checks inside its loop, and what the master
 * switch flips the moment it is turned on.
 *
 * Reading the preference file on every 64 KB buffer would be wasteful, so
 * the loops read this volatile instead; [Settings.set] keeps it in step.
 * Turning the switch on also cancels every job registered in [running],
 * so a state map, a Download all queue, a Save this area and a camera list
 * update all stop at once, keeping whatever is on disk for Resume.
 */
object OfflineSwitch {
    @Volatile
    var on: Boolean = false

    /** Jobs a flip of the switch cancels. Each downloader registers while it runs. */
    private val running = java.util.concurrent.CopyOnWriteArraySet<kotlinx.coroutines.Job>()

    fun register(job: kotlinx.coroutines.Job) {
        running += job
        job.invokeOnCompletion { running -= job }
    }

    /** The one sentence every loop throws when it notices the switch. */
    const val STOPPED = "Stopped: \u201cNever use the internet\u201d was turned on. What was saved is kept."

    /** Called from inside a download loop; stops it right there. */
    fun checkInLoop() {
        if (on) throw StoppedBySwitch()
    }

    class StoppedBySwitch : kotlinx.coroutines.CancellationException(STOPPED)

    internal fun cancelAll() {
        for (j in running.toList()) j.cancel(StoppedBySwitch())
    }

    /** Loaded once at start so the flag matches the saved setting. */
    fun load(context: Context) { on = Settings.offlineOnly(context) }
}

/** Observable copy of [Settings] for the UI; writes go straight to disk. */
class SettingsState internal constructor(private val context: Context) {
    var autoUpdateCameras by mutableStateOf(Settings.autoUpdateCameras(context))
        private set
    var offlineOnly by mutableStateOf(Settings.offlineOnly(context))
        private set
    var mapStyleNew by mutableStateOf(Settings.mapStyleNew(context))
        private set
    var metric by mutableStateOf(Settings.metric(context))
        private set
    var headingUp by mutableStateOf(Settings.headingUp(context))
        private set
    var speakAlerts by mutableStateOf(Settings.speakAlerts(context))
        private set
    var stateOfferAsked by mutableStateOf(Settings.stateOfferAsked(context))
        private set

    fun updateAutoUpdateCameras(v: Boolean) { autoUpdateCameras = v; Settings.set(context, Settings.KEY_AUTO_UPDATE_CAMERAS, v) }
    fun updateOfflineOnly(v: Boolean) { offlineOnly = v; Settings.set(context, Settings.KEY_OFFLINE_ONLY, v) }
    fun updateMapStyleNew(v: Boolean) { mapStyleNew = v; Settings.set(context, Settings.KEY_MAP_STYLE_NEW, v) }
    fun updateMetric(v: Boolean) { metric = v; Settings.set(context, Settings.KEY_METRIC, v) }
    fun updateHeadingUp(v: Boolean) { headingUp = v; Settings.set(context, Settings.KEY_HEADING_UP, v) }
    fun updateSpeakAlerts(v: Boolean) { speakAlerts = v; Settings.set(context, Settings.KEY_SPEAK_ALERTS, v) }

    /** Marked the moment the offer is shown, so "Not now" is never asked twice. */
    fun markStateOfferAsked() {
        stateOfferAsked = true
        Settings.set(context, Settings.KEY_STATE_OFFER_ASKED, true)
    }
}

@Composable
fun rememberSettings(): SettingsState {
    val context = LocalContext.current.applicationContext
    return remember { OfflineSwitch.load(context); SettingsState(context) }
}
