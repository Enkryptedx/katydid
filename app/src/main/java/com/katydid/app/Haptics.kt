package com.katydid.app

import android.content.Context
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager

/**
 * Escalation-only haptics, plus the user-driven Locate tick.
 *
 * The VIBRATE permission is install-time/normal, so this costs the user no
 * runtime prompt. No effect here repeats of its own accord: every one is fired
 * with a repeat index of -1.
 *
 * The *alerts* additionally fire only when the alert level has risen. The one
 * exception to "only on escalation" is [pulseLocateTick], which is not an
 * alert at all: it is the hot/cold feedback the user explicitly asked for by
 * opening the Locate view, repeated by that screen's own loop for exactly as
 * long as the screen is open. Nothing in this object keeps it going.
 */
object Haptics {

    @Suppress("DEPRECATION")
    fun vibratorOf(context: Context): Vibrator? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            (context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager)
                ?.defaultVibrator
        } else {
            context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
        }

    /**
     * One short pulse entering AMBER, a stronger double pulse entering RED.
     * Any other level is silent.
     */
    fun pulseFor(vibrator: Vibrator?, level: AlertLevel) {
        val device = vibrator ?: return
        if (!device.hasVibrator()) return
        // The map's own alerts, named the same way the list in Settings names
        // them, so one count covers every buzz the app can make.
        when (level) {
            AlertLevel.AMBER -> note(BuzzPattern.CAMERA_AHEAD.name)
            AlertLevel.RED -> note(BuzzPattern.CAMERA_CLOSE.name)
            else -> Unit
        }

        val pattern: LongArray
        val amplitudes: IntArray
        when (level) {
            AlertLevel.AMBER -> {
                pattern = Tuning.AMBER_PATTERN
                amplitudes = Tuning.AMBER_AMPLITUDES
            }

            AlertLevel.RED -> {
                pattern = Tuning.RED_PATTERN
                amplitudes = Tuning.RED_AMPLITUDES
            }

            else -> return
        }

        fire(device, pattern, amplitudes)
    }

    /**
     * One buzz when a device matching a known surveillance signature is newly
     * seen nearby.
     *
     * Fired only for signature matches - never for an unknown device, because
     * buzzing at every passing phone and pair of earbuds would train the user
     * to ignore the buzz that matters.
     */
    /**
     * Plays one [BuzzPattern], or nothing at all when there is none.
     *
     * Null means a family that is listed silently; passing it here is the
     * normal case for weak gear, not an error.
     */
    fun play(vibrator: Vibrator?, pattern: BuzzPattern?) {
        val device = vibrator ?: return
        val shape = pattern ?: return
        if (!device.hasVibrator()) return
        note(shape.name)
        fire(device, shape.timings, shape.amplitudes)
    }

    /**
     * One line per buzz in debug builds, carrying the pattern name and
     * nothing else, so a drive can be counted from the log.
     */
    private fun note(name: String) {
        if (BuildConfig.DEBUG) android.util.Log.d(BUZZ_TAG, name)
    }

    const val BUZZ_TAG = "KatydidBuzz"

    fun pulseRadioDetection(vibrator: Vibrator?) {
        val device = vibrator ?: return
        if (!device.hasVibrator()) return
        fire(device, Tuning.RADIO_PATTERN, Tuning.RADIO_AMPLITUDES)
    }

    /**
     * One gentle tick of the Locate meter.
     *
     * Deliberately the weakest effect in the app: the Locate screen repeats it
     * continuously while the user hunts, and the information is carried by how
     * *often* it fires, not by how hard. A strong pattern here would be
     * unbearable within ten seconds and would also drown out the alert buzz it
     * must stay tellable apart from.
     */
    fun pulseLocateTick(vibrator: Vibrator?) {
        val device = vibrator ?: return
        if (!device.hasVibrator()) return
        fire(device, Tuning.LOCATE_TICK_PATTERN, Tuning.LOCATE_TICK_AMPLITUDES)
    }

    private fun fire(device: Vibrator, pattern: LongArray, amplitudes: IntArray) {
        // Devices without amplitude control ignore the intensities entirely, so
        // fall back to the plain timing pattern instead of losing the buzz.
        val effect = if (device.hasAmplitudeControl()) {
            VibrationEffect.createWaveform(pattern, amplitudes, -1)
        } else {
            VibrationEffect.createWaveform(pattern, -1)
        }
        runCatching { device.vibrate(effect) }
    }
}
