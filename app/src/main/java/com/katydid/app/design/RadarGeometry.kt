package com.katydid.app.design

import androidx.compose.ui.geometry.Offset
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/**
 * Where the radar puts each dot, and which dots a finger landed on.
 *
 * Pure, so the honesty rule is testable: the radius comes from signal
 * strength, the ANGLE comes from a hash of the id and means nothing. A tap
 * is matched by distance to the dot centre with a touch radius of at least
 * 48 dp (24 dp each side), the platform minimum, which on a 5.5 dp dot is
 * what makes the thing tappable at all; when two dots sit inside one touch
 * the caller is handed both and shows a chooser rather than guessing.
 */
object RadarGeometry {

    /** The platform minimum touch target, in dp. */
    const val MIN_TOUCH_DP = 48f

    data class Placed(val blip: RadarBlip, val centre: Offset)

    /** The angle the drawing uses: hash of the id, degrees. NOT a bearing. */
    fun angleDegrees(id: String): Float = (((id.hashCode() % 360) + 360) % 360).toFloat()

    /** 0..1 strength -> fraction of the radius, floored so a dot never sits on "you". */
    fun radiusFraction(strength: Float): Float = (1f - strength.coerceIn(0f, 1f)).coerceIn(0.20f, 0.94f)

    fun place(blips: List<RadarBlip>, centre: Offset, maxRadius: Float): List<Placed> =
        blips.map { blip ->
            val radians = Math.toRadians(angleDegrees(blip.id).toDouble())
            val fraction = radiusFraction(blip.strength)
            Placed(
                blip,
                Offset(
                    x = centre.x + (cos(radians) * maxRadius * fraction).toFloat(),
                    y = centre.y + (sin(radians) * maxRadius * fraction).toFloat(),
                ),
            )
        }

    /**
     * Dots within [touchRadiusPx] of [tap], nearest first. Empty when the tap
     * missed everything (including a tap on "you" at the centre).
     */
    fun hitTest(placed: List<Placed>, tap: Offset, touchRadiusPx: Float): List<RadarBlip> =
        placed
            .map { it to hypot(it.centre.x - tap.x, it.centre.y - tap.y) }
            .filter { (_, d) -> d <= touchRadiusPx }
            .sortedBy { (_, d) -> d }
            .map { (p, _) -> p.blip }
}
