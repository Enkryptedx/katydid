package com.katydid.app

import android.content.Context

/**
 * Where the new map opens, and when it may move the camera on its own.
 *
 * The rule, the same as the old map's: open on the last known or first
 * location fix at street zoom, ONCE, and never pull the map away after the
 * user has moved it. If Locate is tapped before a fix exists, the map goes
 * there when the fix arrives. With location off, open where the map was
 * last left - a position stored only on this phone - or on the US.
 *
 * Pure, so every branch is tested without a map: cold start with a fix, a
 * late fix, no permission, and a user who pans before the fix lands.
 */
internal object MapStartRule {

    /** What the composable knows at the moment a fix (or the lack of one) is seen. */
    data class State(
        /** A fix exists (last known or fresh). */
        val hasFix: Boolean,
        /** The map has already been centred on a fix once this session. */
        val centredOnce: Boolean,
        /** The user has panned or zoomed the map themselves this session. */
        val userMoved: Boolean,
        /** Locate was tapped while no fix was available. */
        val locatePending: Boolean,
    )

    enum class Action {
        /** Animate to the fix at street zoom. */
        CENTRE_ON_FIX,
        /** Leave the camera where it is. */
        STAY,
    }

    fun onFix(state: State): Action = when {
        !state.hasFix -> Action.STAY
        // Locate was tapped before a fix: honour it now, even if they panned.
        state.locatePending -> Action.CENTRE_ON_FIX
        // The first fix centres the map once - unless the user got there first.
        !state.centredOnce && !state.userMoved -> Action.CENTRE_ON_FIX
        else -> Action.STAY
    }

    /**
     * Where to open before any fix: the position handed over from the other
     * map (a style swap or a memory-guard rebuild), else the one remembered
     * from last time, else the US. Null means "use the US center".
     */
    fun startPosition(handedOver: MapCameraPosition?, remembered: MapCameraPosition?): MapCameraPosition? =
        handedOver ?: remembered

    // ---- the remembered position: this phone only ----------------------------------
    //
    // Three numbers in the app's private preferences. They never leave the
    // phone (nothing reads this file but the map, and nothing uploads it),
    // so remembering where the map was left is allowed by the rule above.

    private const val FILE = "katydid_map_position"
    private const val KEY_LAT = "lat"
    private const val KEY_LON = "lon"
    private const val KEY_ZOOM = "zoom"

    fun remembered(context: Context): MapCameraPosition? {
        val p = context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)
        if (!p.contains(KEY_LAT)) return null
        return MapCameraPosition(
            latitude = java.lang.Double.longBitsToDouble(p.getLong(KEY_LAT, 0L)),
            longitude = java.lang.Double.longBitsToDouble(p.getLong(KEY_LON, 0L)),
            zoom = java.lang.Double.longBitsToDouble(p.getLong(KEY_ZOOM, 0L)),
        )
    }

    fun remember(context: Context, position: MapCameraPosition) {
        context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit()
            .putLong(KEY_LAT, java.lang.Double.doubleToRawLongBits(position.latitude))
            .putLong(KEY_LON, java.lang.Double.doubleToRawLongBits(position.longitude))
            .putLong(KEY_ZOOM, java.lang.Double.doubleToRawLongBits(position.zoom))
            .apply()
    }
}
