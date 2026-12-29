package com.katydid.app

import java.util.Locale
import kotlin.math.roundToInt

/**
 * One place that turns metres into words, in the user's units.
 *
 * Feet and miles by default; meters and kilometers when Settings says so.
 * Every distance the app prints - the alert banner, the camera card, the
 * drone card, the Following report - goes through here, so a unit change
 * changes all of them at once and none can be missed.
 *
 * Rules: under 1,000 ft (300 m) whole feet / whole metres; above that,
 * miles / kilometres with one decimal, no decimal from 10 up. Heights and
 * radii follow the same rules.
 */
object Units {
    const val FEET_PER_METRE = 3.280839895
    const val METRES_PER_MILE = 1609.344

    /** The current choice, set once from Settings at start and on every change. */
    @Volatile
    var metric: Boolean = Settings.DEFAULT_METRIC

    /** "142 m" / "466 ft" / "1.2 km" / "0.8 mi" */
    fun distance(meters: Double, metric: Boolean = Units.metric): String =
        if (metric) {
            when {
                meters < 1000.0 -> "${meters.roundToInt()} m"
                meters < 10_000.0 -> String.format(Locale.US, "%.1f km", meters / 1000.0)
                else -> "${(meters / 1000.0).roundToInt()} km"
            }
        } else {
            val feet = meters * FEET_PER_METRE
            when {
                feet < 1000.0 -> "${feet.roundToInt()} ft"
                meters / METRES_PER_MILE < 10.0 -> String.format(Locale.US, "%.1f mi", meters / METRES_PER_MILE)
                else -> "${(meters / METRES_PER_MILE).roundToInt()} mi"
            }
        }

    /** "142 m from you" / "466 ft from you" */
    fun fromYou(meters: Double, metric: Boolean = Units.metric): String = "${distance(meters, metric)} from you"

    /** A whole-number radius: "3 km" / "2 mi". */
    fun radius(meters: Double, metric: Boolean = Units.metric): String =
        if (metric) "${(meters / 1000.0).roundToInt()} km" else "${(meters / METRES_PER_MILE).roundToInt()} mi"

    /** A height above something: "40 m" / "131 ft". */
    fun height(meters: Double, metric: Boolean = Units.metric): String =
        if (metric) "${meters.roundToInt()} m" else "${(meters * FEET_PER_METRE).roundToInt()} ft"

    /** The Settings labels. */
    const val LABEL_IMPERIAL = "Feet and miles"
    const val LABEL_METRIC = "Meters and kilometers"
}
