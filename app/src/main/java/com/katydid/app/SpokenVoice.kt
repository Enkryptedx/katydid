package com.katydid.app

import android.app.NotificationManager
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import java.util.Locale

/**
 * The phone's own voice, used only when asked for.
 *
 * Needs no permission and reaches no network: only voices already installed
 * are used, and any voice that would synthesise over the internet is refused
 * outright. Where the phone has none, [hasOfflineVoice] is false and Settings
 * says so instead of offering a switch that does nothing.
 *
 * While speaking it takes transient audio focus with ducking, so music drops
 * rather than stops. The engine is released when the screen goes away.
 */
class SpokenVoice(context: Context) {

    private val appContext = context.applicationContext
    private val audio = appContext.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
    private val notifications =
        appContext.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager

    @Volatile
    private var engine: TextToSpeech? = null

    @Volatile
    private var ready = false

    /** True once an offline voice has been found on this phone. */
    @Volatile
    var hasOfflineVoice = false
        private set

    private val focusRequest: AudioFocusRequest? =
        AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ASSISTANCE_ACCESSIBILITY)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build(),
            )
            .build()

    init {
        engine = runCatching {
            TextToSpeech(appContext) { status ->
                ready = status == TextToSpeech.SUCCESS
                if (ready) {
                    val tts = engine
                    runCatching { tts?.language = Locale.getDefault() }
                    // Offline only. A voice that needs the network is not a
                    // voice Katydid will use, whatever else it can do.
                    hasOfflineVoice = runCatching {
                        tts?.voices?.any { voice ->
                            !voice.isNetworkConnectionRequired &&
                                TextToSpeech.Engine.KEY_FEATURE_NETWORK_SYNTHESIS !in voice.features
                        } ?: false
                    }.getOrDefault(false)
                }
            }
        }.getOrNull()
    }

    /** Ringer off, or Do Not Disturb on. Either means say nothing. */
    fun silentOrDoNotDisturb(): Boolean {
        val ringer = audio?.ringerMode
        if (ringer != null && ringer != AudioManager.RINGER_MODE_NORMAL) return true
        val filter = runCatching { notifications?.currentInterruptionFilter }.getOrNull()
        return filter != null && filter != NotificationManager.INTERRUPTION_FILTER_ALL
    }

    /**
     * Says one short line, ducking anything playing. Does nothing at all when
     * the engine is not ready or the phone has no offline voice - the caller
     * has already decided it is allowed to speak.
     */
    fun say(line: String) {
        val tts = engine ?: return
        if (!ready || !hasOfflineVoice) return
        val request = focusRequest ?: return
        val granted = runCatching { audio?.requestAudioFocus(request) }.getOrNull()
        if (granted != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) return
        tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) = Unit
            override fun onDone(utteranceId: String?) {
                runCatching { audio?.abandonAudioFocusRequest(request) }
            }

            @Deprecated("required by the platform")
            override fun onError(utteranceId: String?) {
                runCatching { audio?.abandonAudioFocusRequest(request) }
            }
        })
        runCatching { tts.speak(line, TextToSpeech.QUEUE_FLUSH, null, UTTERANCE_ID) }
    }

    /** Stops anything in progress and releases the engine. */
    fun release() {
        val tts = engine
        engine = null
        ready = false
        runCatching { tts?.stop() }
        runCatching { tts?.shutdown() }
        focusRequest?.let { request -> runCatching { audio?.abandonAudioFocusRequest(request) } }
    }

    private companion object {
        const val UTTERANCE_ID = "katydid-alert"
    }
}
