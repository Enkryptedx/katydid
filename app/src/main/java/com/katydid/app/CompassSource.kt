package com.katydid.app

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

/**
 * The phone's compass, for the sweep feature and nothing else.
 *
 * ## Why this needs no permission
 *
 * The rotation-vector, accelerometer and magnetometer sensors are
 * unprotected on Android. There is no runtime prompt and no manifest entry:
 * `ACTIVITY_RECOGNITION` guards step and activity sensors, and
 * `HIGH_SAMPLING_RATE_SENSORS` guards rates above 200 Hz, neither of which
 * this touches — [android.hardware.SensorManager.SENSOR_DELAY_GAME] is
 * roughly 50 Hz. So the sweep adds **no permission at all**, which is a
 * stronger claim than the brief asked for.
 *
 * ## Retention
 *
 * Zero. The heading is one float in composition state, the listener is
 * unregistered the moment the sweep stops or the screen closes, and nothing
 * here writes to a file, a database, SharedPreferences or the log. The
 * heading is never attached to a sighting, never persisted, and never leaves
 * the process — a compass bearing is a fact about which way the user is
 * facing, which is exactly the sort of thing this app does not keep.
 */

/**
 * One compass sample, plus the two reasons it might not be usable.
 *
 * Both refusals are surfaced in the UI rather than swallowed, because a
 * compass that is quietly wrong still draws a confident arrow — the single
 * worst failure mode this feature has.
 */
data class CompassReading(
    /** Degrees clockwise from magnetic north, or null when not readable. */
    val headingDeg: Float?,
    /**
     * The platform says the magnetometer is unreliable or low-accuracy.
     * Usually means it wants the figure-of-eight calibration wave, or that
     * there is a magnet, a speaker or a steel frame nearby.
     */
    val needsCalibration: Boolean,
    /**
     * The phone is too near flat for a heading to mean anything. Drives the
     * "hold it upright against your chest" prompt instead of a wrong bearing.
     */
    val tooFlat: Boolean,
    /** No usable compass hardware on this phone at all. */
    val unavailable: Boolean,
) {
    val usable: Boolean get() = headingDeg != null && !unavailable
}

private val COMPASS_NONE = CompassReading(
    headingDeg = null,
    needsCalibration = false,
    tooFlat = false,
    unavailable = false,
)

/**
 * Registers the compass while [active], and publishes a smoothed heading.
 *
 * Keyed on [active] so the sensors are only powered while a sweep is actually
 * running: the Locate screen is already holding a continuous BLE scan open,
 * and adding a 50 Hz sensor stream to the whole session for a feature used in
 * ten-second bursts would be a battery cost with nothing to show for it.
 */
@Composable
fun rememberCompass(active: Boolean): State<CompassReading> {
    val context = LocalContext.current
    val state = remember { mutableStateOf(COMPASS_NONE) }

    DisposableEffect(active, context) {
        if (!active) {
            state.value = COMPASS_NONE
            return@DisposableEffect onDispose { }
        }

        val manager = context.getSystemService(Context.SENSOR_SERVICE) as? SensorManager
        if (manager == null) {
            state.value = COMPASS_NONE.copy(unavailable = true)
            return@DisposableEffect onDispose { }
        }

        val rotationVector = manager.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)
        val accelerometer = manager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
        val magnetometer = manager.getDefaultSensor(Sensor.TYPE_MAGNETIC_FIELD)

        // Rotation vector is the fused, drift-corrected answer and is what we
        // want wherever it exists. The raw pair is the fallback for phones
        // without it; both are magnetic-north referenced, which is what the
        // eight compass words are read against.
        val useRotationVector = rotationVector != null
        if (!useRotationVector && (accelerometer == null || magnetometer == null)) {
            state.value = COMPASS_NONE.copy(unavailable = true)
            return@DisposableEffect onDispose { }
        }

        val smoother = HeadingSmoother()
        val matrix = FloatArray(9)
        val gravity = FloatArray(3)
        val geomagnetic = FloatArray(3)
        var haveGravity = false
        var haveGeomagnetic = false
        var lowAccuracy = false

        val listener = object : SensorEventListener {
            override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {
                // Only the magnetometer's accuracy matters here; the
                // accelerometer's is never the thing that makes a heading wrong.
                if (sensor?.type == Sensor.TYPE_MAGNETIC_FIELD ||
                    sensor?.type == Sensor.TYPE_ROTATION_VECTOR
                ) {
                    lowAccuracy = accuracy == SensorManager.SENSOR_STATUS_UNRELIABLE ||
                        accuracy == SensorManager.SENSOR_STATUS_ACCURACY_LOW
                }
            }

            override fun onSensorChanged(event: SensorEvent?) {
                event ?: return
                when (event.sensor.type) {
                    Sensor.TYPE_ROTATION_VECTOR -> {
                        SensorManager.getRotationMatrixFromVector(matrix, event.values)
                        publish()
                    }
                    Sensor.TYPE_ACCELEROMETER -> {
                        System.arraycopy(event.values, 0, gravity, 0, 3)
                        haveGravity = true
                        if (haveGeomagnetic &&
                            SensorManager.getRotationMatrix(matrix, null, gravity, geomagnetic)
                        ) {
                            publish()
                        }
                    }
                    Sensor.TYPE_MAGNETIC_FIELD -> {
                        System.arraycopy(event.values, 0, geomagnetic, 0, 3)
                        haveGeomagnetic = true
                        if (haveGravity &&
                            SensorManager.getRotationMatrix(matrix, null, gravity, geomagnetic)
                        ) {
                            publish()
                        }
                    }
                }
            }

            private fun publish() {
                val raw = headingFromRotationMatrix(matrix)
                if (raw == null) {
                    // Keep the last heading rather than blanking it, so a
                    // momentary tilt past the gate does not make the arrow
                    // flicker; the flag is what the UI reacts to.
                    state.value = state.value.copy(
                        tooFlat = true,
                        needsCalibration = lowAccuracy,
                        unavailable = false,
                    )
                    return
                }
                state.value = CompassReading(
                    headingDeg = smoother.offer(raw),
                    needsCalibration = lowAccuracy,
                    tooFlat = false,
                    unavailable = false,
                )
            }
        }

        if (useRotationVector) {
            manager.registerListener(listener, rotationVector, SensorManager.SENSOR_DELAY_GAME)
        } else {
            manager.registerListener(listener, accelerometer, SensorManager.SENSOR_DELAY_GAME)
            manager.registerListener(listener, magnetometer, SensorManager.SENSOR_DELAY_GAME)
        }

        onDispose {
            manager.unregisterListener(listener)
            state.value = COMPASS_NONE
        }
    }

    return state
}

/**
 * A circular low-pass on the heading.
 *
 * Averaged as a unit vector rather than as degrees, because degrees wrap: a
 * scalar average of 359 and 1 is 180, which would swing the arrow to the exact
 * opposite of where the user is facing every time they crossed north — and
 * north is not a special direction, so the bug would look like random
 * flailing rather than like a wrap error.
 *
 * The constant is light on purpose. This smooths the hand-shake out of the
 * arrow; it is emphatically not where the signal noise is dealt with, which is
 * [ProximitySmoother]'s job on the other axis.
 */
private class HeadingSmoother {
    private var sinAcc = 0.0
    private var cosAcc = 0.0
    private var started = false

    fun offer(headingDeg: Float): Float {
        val radians = Math.toRadians(headingDeg.toDouble())
        val s = sin(radians)
        val c = cos(radians)
        if (!started) {
            sinAcc = s
            cosAcc = c
            started = true
        } else {
            val alpha = Tuning.SWEEP_HEADING_ALPHA
            sinAcc += (s - sinAcc) * alpha
            cosAcc += (c - cosAcc) * alpha
        }
        return normalizeDeg(Math.toDegrees(atan2(sinAcc, cosAcc)).toFloat())
    }
}
