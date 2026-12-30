package com.katydid.app

import android.content.Context
import java.io.File

/**
 * Forces [SpokenVoice.Status.READY] so the voice section can be seen. **Debug only.**
 *
 * ## Why this exists
 *
 * The emulator has no offline voice data at all - `tts_default_synth` and
 * `tts_default_locale` are both null - so the voice section can only ever
 * render its NO_VOICE branch there. The READY branch, which holds the switch
 * and the test button, could not be looked at on any machine available here,
 * and an unseen branch is an unchecked one. The Play-button layout fault lived
 * in exactly that kind of unlooked-at Row.
 *
 * ## Why `src/debug/`, not `BuildConfig.DEBUG`
 *
 * Same reasoning as [DebugTestTracker]: the release variant compiles
 * `src/release/.../DebugVoiceReady.kt`, which returns false and reads nothing.
 * Claiming a voice is ready when it is not would make the app offer to speak
 * and then stay silent, so the capability is kept out of the release source
 * set entirely rather than guarded by a constant someone could edit.
 *
 * Turn it on with:
 * `adb shell run-as com.katydid.app touch files/debug-voice-ready`
 */
object DebugVoiceReady {

    const val AVAILABLE = true

    private const val MARKER = "debug-voice-ready"

    /** True when the marker file is present in the app's own files dir. */
    fun forced(context: Context): Boolean =
        runCatching { File(context.applicationContext.filesDir, MARKER).exists() }
            .getOrDefault(false)
}
