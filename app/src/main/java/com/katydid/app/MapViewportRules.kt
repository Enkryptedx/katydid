package com.katydid.app

/**
 * The rules that must hold whichever map is on screen.
 *
 * These live outside both renderers on purpose. Every bug in this area has had
 * the same shape: a value published by only ONE map, consumed by code that
 * assumed it was always fresh. Keeping the rules here means the test suite can
 * reach them without a MapView, a Style or a renderer existing.
 */
internal object MapViewportRules {

    /**
     * The centre of the visible rectangle, or null when no map has reported
     * a viewport yet.
     *
     * Null is a real answer. It used to be collapsed to `0.0` at the call
     * site, which is open water in the Gulf of Guinea - so an unknown
     * viewport silently became a perfectly plausible place to save a map.
     */
    fun centre(bounds: MapBounds?): Pair<Double, Double>? {
        val box = bounds ?: return null
        return ((box.south + box.north) / 2.0) to ((box.west + box.east) / 2.0)
    }

    /** A save needs a known centre. Unknown means the button is not offered. */
    fun canSave(bounds: MapBounds?): Boolean = centre(bounds) != null

    /**
     * What the "in view" pill should say.
     *
     * **Null count renders nothing.** Not "0", not "No cameras in view" -
     * those are claims about the world, and the app does not know yet. The
     * false "No cameras in view" came from exactly this: the new map never
     * published bounds, so the count was unknown, and unknown was being
     * drawn as a confident zero.
     *
     * A real zero, from a viewport that WAS measured, is still reported.
     */
    fun inViewText(count: Int?, filtered: Boolean): String? {
        if (count == null) return null
        val suffix = if (filtered) " (filtered)" else ""
        return when (count) {
            0 -> "No cameras in view$suffix"
            1 -> "1 camera in view$suffix"
            else -> "%,d cameras in view$suffix".format(count)
        }
    }

    /**
     * Whether a viewport reported by one map should be trusted after the
     * other map has taken over.
     *
     * It should not. The rectangle describes a view nobody is looking at, and
     * carrying it across the switch is what made the pill describe the wrong
     * place. The answer is to drop it and wait for the showing map.
     */
    fun boundsSurviveMapSwitch(): Boolean = false
}
