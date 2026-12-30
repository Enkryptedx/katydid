package com.katydid.app

import android.app.NotificationManager
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.util.Locale

/**
 * The phone's own voice, used only when asked for.
 *
 * Needs no permission. It reaches no network either, and that is not left to
 * chance: knowing an offline voice *exists* is not the same as using one, so
 * one is chosen explicitly with [SpokenAlerts.chooseVoice], set with
 * `setVoice`, and checked that it stuck. Nothing is ever spoken otherwise -
 * the engine's own default could be a network voice.
 *
 * The engine is not started at launch. It starts when the switch is on or
 * Settings is open, because spinning up a speech engine for a feature nobody
 * turned on is work the phone should not be doing.
 *
 * Starting is asynchronous, so [status] is observable: Settings shows
 * "Checking for a voice" first, and then either the switch or the line
 * explaining there is no offline voice to use.
 */
class SpokenVoice(context: Context) {

    enum class Status {
        /** Not started: nothing has asked for a voice yet. */
        IDLE,

        /** Engine starting, or voices not yet listed. */
        CHECKING,

        /** An offline voice was chosen and accepted. */
        READY,

        /** Every voice needs the network or has not been downloaded. */
        NO_VOICE,
    }

    private val appContext = context.applicationContext
    private val audio = appContext.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
    private val notifications =
        appContext.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager

    /** Observable, because the answer arrives after the screen is drawn. */
    var status by mutableStateOf(Status.IDLE)
        private set

    /** The voice actually in use, for the record. */
    var chosenVoiceName by mutableStateOf<String?>(null)
        private set

    private var engine: TextToSpeech? = null

    /** True only once a voice that needs no network is set and confirmed. */
    val hasOfflineVoice: Boolean get() = status == Status.READY

    /**
     * The status the UI should show.
     *
     * Identical to [status] except on a debug build with the marker file in
     * place, where it reports READY so the voice section's switch and test
     * button can be looked at on a machine with no offline voice data. See
     * [DebugVoiceReady].
     */
    val shownStatus: Status
        get() = if (DebugVoiceReady.forced(appContext)) Status.READY else status

    /**
     * Navigation guidance, so the system ducks music under it rather than
     * pausing it. The same attributes go on the focus request and on the
     * speech itself; giving them different ones is how speech ends up at the
     * wrong volume or on the wrong stream.
     */
    private val attributes: AudioAttributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE)
        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
        .build()

    private val focusRequest: AudioFocusRequest =
        AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
            .setAudioAttributes(attributes)
            .build()

    /** Starts the engine if it is not already running. Safe to call repeatedly. */
    fun start() {
        if (engine != null) return
        status = Status.CHECKING
        engine = runCatching {
            TextToSpeech(appContext) { state ->
                if (state == TextToSpeech.SUCCESS) chooseAndSetVoice() else status = Status.NO_VOICE
            }
        }.getOrNull()
        if (engine == null) status = Status.NO_VOICE
    }

    private fun chooseAndSetVoice() {
        val tts = engine ?: return
        runCatching { tts.setAudioAttributes(attributes) }
        val language = Locale.getDefault().toLanguageTag()
        val candidates = runCatching {
            tts.voices.orEmpty().map { voice ->
                SpokenAlerts.VoiceChoice(
                    name = voice.name,
                    language = voice.locale?.toLanguageTag().orEmpty(),
                    networkRequired = voice.isNetworkConnectionRequired ||
                        TextToSpeech.Engine.KEY_FEATURE_NETWORK_SYNTHESIS in voice.features,
                    notInstalled = TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED in voice.features,
                )
            }
        }.getOrDefault(emptyList())

        val wanted = SpokenAlerts.chooseVoice(candidates, language)
        if (wanted == null) {
            status = Status.NO_VOICE
            chosenVoiceName = null
            return
        }
        val applied = runCatching {
            val match = tts.voices.orEmpty().firstOrNull { it.name == wanted.name }
            if (match != null) tts.setVoice(match) else TextToSpeech.ERROR
        }.getOrDefault(TextToSpeech.ERROR)
        // Setting a voice can fail quietly, so the result is checked rather
        // than assumed: the whole point is not to speak through a network voice.
        val stuck = applied == TextToSpeech.SUCCESS &&
            runCatching { tts.voice?.name == wanted.name }.getOrDefault(false)
        if (stuck) {
            chosenVoiceName = wanted.name
            status = Status.READY
        } else {
            chosenVoiceName = null
            status = Status.NO_VOICE
        }
    }

    /** Ringer off or on vibrate, or Do Not Disturb on. Either means say nothing. */
    fun silentOrDoNotDisturb(): Boolean {
        val ringer = audio?.ringerMode
        if (ringer != null && ringer != AudioManager.RINGER_MODE_NORMAL) return true
        val filter = runCatching { notifications?.currentInterruptionFilter }.getOrNull()
        return filter != null && filter != NotificationManager.INTERRUPTION_FILTER_ALL
    }

    /**
     * Says one short line, ducking anything playing. Does nothing unless an
     * offline voice was chosen and accepted.
     */
    fun say(line: String) {
        val tts = engine ?: return
        if (status != Status.READY) return
        val granted = runCatching { audio?.requestAudioFocus(focusRequest) }.getOrNull()
        if (granted != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) return
        tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) = Unit
            override fun onDone(utteranceId: String?) {
                runCatching { audio?.abandonAudioFocusRequest(focusRequest) }
            }

            @Deprecated("required by the platform")
            override fun onError(utteranceId: String?) {
                runCatching { audio?.abandonAudioFocusRequest(focusRequest) }
            }
        })
        runCatching { tts.speak(line, TextToSpeech.QUEUE_FLUSH, null, UTTERANCE_ID) }
    }

    /** Stops anything in progress and gives the engine back. */
    fun release() {
        val tts = engine
        engine = null
        status = Status.IDLE
        chosenVoiceName = null
        runCatching { tts?.stop() }
        runCatching { tts?.shutdown() }
        runCatching { audio?.abandonAudioFocusRequest(focusRequest) }
    }

    private companion object {
        const val UTTERANCE_ID = "katydid-alert"
    }
}
