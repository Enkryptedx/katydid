package com.katydid.app

import android.content.Context
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager

/**
 * Escalation-only haptics.
 *
 * The VIBRATE permission is install-time/normal, so this costs the user no
 * runtime prompt. Nothing here loops or repeats: every effect is fired with a
 * repeat index of -1 and only when the alert level has risen.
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
    fun pulseRadioDetection(vibrator: Vibrator?) {
        val device = vibrator ?: return
        if (!device.hasVibrator()) return
        fire(device, Tuning.RADIO_PATTERN, Tuning.RADIO_AMPLITUDES)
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
