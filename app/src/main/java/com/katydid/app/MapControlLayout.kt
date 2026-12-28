package com.katydid.app

/**
 * Where the floating map controls go, so that none of them can cover another.
 *
 * ## The bug this exists for
 *
 * On vc65, with the red camera warning showing, the map got shorter and the
 * "No street detail saved here" prompt covered the `+` zoom button.
 *
 * The cause was a mix of anchors. The zoom column was `CenterEnd` - vertically
 * centred in the map - while the save prompt was `BottomCenter` and the locate
 * button `BottomEnd`. Centring is the problem: the warnings live in the fixed
 * block above the map and the map itself is `weight(1f)`, so every warning
 * shown makes the map shorter and drags the vertical centre down towards the
 * bottom-docked controls until they meet. Two warnings - a camera verdict and a
 * radio alert, which are shown ALONGSIDE each other by design - move it twice
 * as far.
 *
 * It was also worse than Charlie saw. The save prompt was full width
 * (`start = 16, end = 16` with a `weight(1f)` child), so it covered the locate
 * button at EVERY map height, not just a short one - that one was simply
 * invisible because the prompt only appears when the user is zoomed in with
 * nothing saved.
 *
 * ## The rule
 *
 * Two independent guarantees, so neither relies on the other holding:
 *
 * 1. **Horizontal separation.** The right-hand control column and the save
 *    prompt never share any x range. The prompt stops [GAP_DP] short of the
 *    column, so no map height can bring them into contact and the prompt's own
 *    height stops mattering at all - it can grow or wrap freely.
 * 2. **One bottom anchor.** Every control in the column is placed at a fixed
 *    distance from the map's BOTTOM edge, never centred. A fixed stack cannot
 *    close up on itself when the container shrinks.
 *
 * When the map is too short for a slot, the control in it is dropped rather
 * than moved or allowed to overlap. Dropping order is least-important-first,
 * which is why zoom sits at the bottom of the stack and the locate button above
 * it: a map without a zoom control is barely a map, while locate is recoverable
 * by panning.
 *
 * Distances are measured in dp UP from the bottom edge, so "bottom" and "top"
 * below are both heights above that edge and `top > bottom`.
 *
 * Kept as a pure object next to [MapViewportRules], and for the same reason:
 * the test suite can sweep every map height without a MapView, a renderer or a
 * device existing. There is no phone attached to prove this on.
 */
internal object MapControlLayout {

    /** Inset from the left and right edges of the map. */
    const val EDGE_DP = 16f

    /** Breathing room between two controls, horizontally or vertically. */
    const val GAP_DP = 8f

    /** A [androidx.compose.material3.SmallFloatingActionButton] is 40dp square. */
    const val BUTTON_DP = 40f

    /**
     * Vertical space kept free at the bottom for the OpenStreetMap credit.
     *
     * The attribution is a licence requirement while map imagery is on screen,
     * so it is the one thing here that may never be dropped or covered. It sits
     * bottom-left with 4dp of padding; 24dp clears its strip without leaving a
     * visible gap.
     */
    const val ATTRIBUTION_CLEARANCE_DP = 24f

    /** Space left above the topmost control so it is not flush to the map edge. */
    const val TOP_MARGIN_DP = 8f

    /**
     * A control's rectangle, in dp, with y measured UP from the map's bottom
     * edge and x measured right from its left edge.
     */
    data class Rect(
        val left: Float,
        val right: Float,
        val bottom: Float,
        val top: Float,
    ) {
        /** True when this rectangle shares any area with [other]. */
        fun overlaps(other: Rect): Boolean =
            left < other.right && other.left < right &&
                bottom < other.top && other.bottom < top
    }

    /**
     * The placed controls. A null rectangle means the control is not shown at
     * this map height, which is always preferred to showing it on top of
     * something else.
     */
    data class Controls(
        val zoomIn: Rect?,
        val zoomOut: Rect?,
        val locate: Rect?,
        val savePrompt: Rect?,
    ) {
        /** Every control actually on screen, for invariant checks. */
        fun visible(): List<Rect> = listOfNotNull(zoomIn, zoomOut, locate, savePrompt)
    }

    // ---- vertical slots, measured up from the bottom edge --------------------
    //
    // Zoom lowest because it is the control a map cannot do without, so it is
    // the last to be dropped as the map shrinks.

    /** `-` zoom out: the lowest slot. */
    private const val ZOOM_OUT_BOTTOM = ATTRIBUTION_CLEARANCE_DP
    private const val ZOOM_OUT_TOP = ZOOM_OUT_BOTTOM + BUTTON_DP

    /** `+` zoom in, directly above zoom out - the conventional order. */
    private const val ZOOM_IN_BOTTOM = ZOOM_OUT_TOP + GAP_DP
    private const val ZOOM_IN_TOP = ZOOM_IN_BOTTOM + BUTTON_DP

    /** Locate me, above the zoom pair. First to go when height runs out. */
    private const val LOCATE_BOTTOM = ZOOM_IN_TOP + GAP_DP
    private const val LOCATE_TOP = LOCATE_BOTTOM + BUTTON_DP

    /**
     * The save prompt sits beside the column, not above it, so its height is
     * irrelevant to overlap and it may wrap to as many lines as it likes.
     */
    private const val SAVE_PROMPT_BOTTOM = ATTRIBUTION_CLEARANCE_DP

    /** Reserved only to decide whether the prompt fits at all. */
    const val SAVE_PROMPT_HEIGHT_DP = 52f

    /** Map must be at least this tall for the zoom pair to be shown. */
    const val ZOOM_MIN_HEIGHT_DP = ZOOM_IN_TOP + TOP_MARGIN_DP

    /** Map must be at least this tall for the locate button to be shown. */
    const val LOCATE_MIN_HEIGHT_DP = LOCATE_TOP + TOP_MARGIN_DP

    /** Map must be at least this tall for the save prompt to be shown. */
    const val SAVE_PROMPT_MIN_HEIGHT_DP =
        SAVE_PROMPT_BOTTOM + SAVE_PROMPT_HEIGHT_DP + TOP_MARGIN_DP

    /** Distance from the map's left edge to the left side of the column. */
    fun columnLeft(mapWidthDp: Float): Float = mapWidthDp - EDGE_DP - BUTTON_DP

    /** Distance from the map's left edge to the right side of the column. */
    fun columnRight(mapWidthDp: Float): Float = mapWidthDp - EDGE_DP

    /**
     * Width available to the save prompt: from the left inset up to [GAP_DP]
     * short of the control column.
     *
     * Never negative - on an absurdly narrow map this clamps to zero and
     * [layout] drops the prompt rather than letting it run under the buttons.
     */
    fun savePromptWidth(mapWidthDp: Float): Float =
        (columnLeft(mapWidthDp) - GAP_DP - EDGE_DP).coerceAtLeast(0f)

    /**
     * Place the controls for a map of this size.
     *
     * [wantSavePrompt] is the caller's decision about whether the prompt is
     * relevant at all (zoomed to street level, nothing saved here, not
     * dismissed). This function only decides whether it FITS.
     */
    fun layout(
        mapWidthDp: Float,
        mapHeightDp: Float,
        wantSavePrompt: Boolean,
    ): Controls {
        val left = columnLeft(mapWidthDp)
        val right = columnRight(mapWidthDp)

        // A map narrower than one button and its insets has nowhere to put a
        // column at all. Everything goes rather than overlapping in a sliver.
        if (left < EDGE_DP) {
            return Controls(zoomIn = null, zoomOut = null, locate = null, savePrompt = null)
        }

        val showZoom = mapHeightDp >= ZOOM_MIN_HEIGHT_DP
        // Both zoom buttons or neither: a lone "-" with no "+" is not a zoom
        // control, it is a puzzle.
        val zoomIn = if (showZoom) {
            Rect(left = left, right = right, bottom = ZOOM_IN_BOTTOM, top = ZOOM_IN_TOP)
        } else {
            null
        }
        val zoomOut = if (showZoom) {
            Rect(left = left, right = right, bottom = ZOOM_OUT_BOTTOM, top = ZOOM_OUT_TOP)
        } else {
            null
        }

        val locate = if (mapHeightDp >= LOCATE_MIN_HEIGHT_DP) {
            Rect(left = left, right = right, bottom = LOCATE_BOTTOM, top = LOCATE_TOP)
        } else {
            null
        }

        val promptWidth = savePromptWidth(mapWidthDp)
        val savePrompt = if (
            wantSavePrompt &&
            promptWidth > 0f &&
            mapHeightDp >= SAVE_PROMPT_MIN_HEIGHT_DP
        ) {
            Rect(
                left = EDGE_DP,
                right = EDGE_DP + promptWidth,
                bottom = SAVE_PROMPT_BOTTOM,
                top = SAVE_PROMPT_BOTTOM + SAVE_PROMPT_HEIGHT_DP,
            )
        } else {
            null
        }

        return Controls(
            zoomIn = zoomIn,
            zoomOut = zoomOut,
            locate = locate,
            savePrompt = savePrompt,
        )
    }

    /** Distance from the bottom edge at which to place the zoom column. */
    const val ZOOM_COLUMN_BOTTOM_DP = ZOOM_OUT_BOTTOM

    /** Distance from the bottom edge at which to place the locate button. */
    const val LOCATE_BOTTOM_DP = LOCATE_BOTTOM

    /** Distance from the bottom edge at which to place the save prompt. */
    const val SAVE_PROMPT_BOTTOM_DP = SAVE_PROMPT_BOTTOM
}
