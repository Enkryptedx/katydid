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
 * ## The miss, found reviewing vc66
 *
 * vc66 fixed the save prompt and left the actual button Charlie photographed
 * alone. The thing covering the `+` was the OFFLINE button, not the prompt.
 *
 * Filter and offline live in a separate `TopEnd` column that this object knew
 * nothing about, so "no control may cover another" was only ever enforced among
 * the three it did know about. That column is top-anchored: an 8dp inset, a
 * 40dp filter button, an 8dp gap and a 40dp offline button, so it reaches
 * [TOP_BLOCK_STACKED_DP] down from the map's top edge. The locate button's top
 * is [LOCATE_TOP] up from the bottom. They meet when
 *
 *     mapHeight < LOCATE_TOP + GAP_DP + TOP_BLOCK_STACKED_DP   // 264dp
 *
 * which is not an edge case: it is a normal phone with a warning showing, the
 * exact situation the photograph was taken in.
 *
 * ## The rule
 *
 * Three guarantees, so none relies on another holding:
 *
 * 1. **Every floating control is placed here.** Not the three that were easy.
 *    A control this object does not know about is a control the sweep cannot
 *    protect, which is how a fix for the wrong button got shipped.
 * 2. **Horizontal separation for the save prompt.** The prompt stops [GAP_DP]
 *    short of the LEFTMOST button on screen, whichever that is in the chosen
 *    arrangement, so no map height can bring them into contact and the prompt's
 *    own height stops mattering - it can grow or wrap freely.
 * 3. **One anchor per edge.** Bottom controls are a fixed distance up from the
 *    bottom edge, top controls a fixed distance down from the top. Nothing is
 *    centred. A fixed stack cannot close up on itself when the container
 *    shrinks; only the gap BETWEEN the two blocks shrinks, and that gap is what
 *    the arrangement below is chosen against.
 *
 * ## Shortening instead of dropping
 *
 * vc66 dropped a control when its slot did not fit. For the bottom column that
 * answer is wrong at the heights that actually occur: a phone with a camera
 * verdict and a radio alert up is around 240-300dp of map, and losing zoom or
 * locate there is losing them in normal use, not in a corner case.
 *
 * So the blocks get SHORTER before anything is dropped. Each has a stacked form
 * and a side-by-side form, and [layout] picks the tallest arrangement that
 * fits:
 *
 * | arrangement                      | map height needed |
 * |----------------------------------|-------------------|
 * | both stacked                     | [BOTH_STACKED_MIN_HEIGHT_DP] |
 * | top stacked, bottom side by side | [BOTTOM_ROW_MIN_HEIGHT_DP]   |
 * | both side by side                | [ALL_CONTROLS_MIN_HEIGHT_DP] |
 *
 * All five buttons are present in all three. Only below
 * [ALL_CONTROLS_MIN_HEIGHT_DP] - a map under 120dp tall, which no phone with
 * any warning combination produces - does dropping start again, and the top
 * pair is kept last because it is the one that is top-anchored and so always
 * reachable.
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

    /**
     * Width of the right-edge column the locate and zoom buttons occupy,
     * including the edge margin. Both maps shift their LOGICAL centre left
     * by half of this (osmdroid setMapCenterOffset, MapLibre setPadding), so
     * "Locate me" lands the blue dot in the free area and the + button can
     * never sit on top of it. Cameras under the column are still drawn; the
     * column is translucent and the map scrolls freely beneath it.
     */
    const val CONTROL_COLUMN_DP = EDGE_DP + BUTTON_DP + GAP_DP

    /** How far left of the view centre the logical centre sits, in dp. */
    const val CENTRE_SHIFT_DP = CONTROL_COLUMN_DP / 2f

    /** Space left above the topmost bottom-anchored control. */
    const val TOP_MARGIN_DP = 8f

    /** Inset of the filter/offline column from the map's TOP edge. */
    const val TOP_INSET_DP = 8f

    /**
     * How far down the filter/offline pair reaches when stacked: inset, button,
     * gap, button.
     */
    const val TOP_BLOCK_STACKED_DP = TOP_INSET_DP + BUTTON_DP + GAP_DP + BUTTON_DP

    /** How far down the same pair reaches side by side. */
    const val TOP_BLOCK_ROW_DP = TOP_INSET_DP + BUTTON_DP

    /**
     * How a block of buttons is folded.
     *
     * [STACKED] is the preferred form - a vertical column, as shipped - and
     * [SIDE_BY_SIDE] is the short form used when the map is not tall enough for
     * both blocks to be stacked without touching.
     */
    enum class Arrangement { STACKED, SIDE_BY_SIDE }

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
     *
     * [topArrangement] and [bottomArrangement] are reported so the UI can
     * compose a Row or a Column to match; the rectangles are the truth, and the
     * UI positions every button from its own rectangle.
     */
    data class Controls(
        val zoomIn: Rect?,
        val zoomOut: Rect?,
        val locate: Rect?,
        val filter: Rect?,
        val offline: Rect?,
        val savePrompt: Rect?,
        /** Places, at the top left. */
        val places: Rect? = null,
        /** The compass's slot, below Places. The caller decides if it shows. */
        val compass: Rect? = null,
        val topArrangement: Arrangement = Arrangement.STACKED,
        val bottomArrangement: Arrangement = Arrangement.STACKED,
    ) {
        /** Every control actually on screen, for invariant checks. */
        fun visible(): List<Rect> =
            listOfNotNull(zoomIn, zoomOut, locate, filter, offline, savePrompt, places, compass)

        /** Every right-hand button on screen - not the prompt, Places or compass. */
        fun buttons(): List<Rect> = listOfNotNull(zoomIn, zoomOut, locate, filter, offline)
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

    /** Locate me, above the zoom pair. */
    private const val LOCATE_BOTTOM = ZOOM_IN_TOP + GAP_DP

    /** The top of the bottom block in its stacked form. */
    const val LOCATE_TOP = LOCATE_BOTTOM + BUTTON_DP

    /** The top of the bottom block folded into one row. */
    const val BOTTOM_ROW_TOP = ZOOM_OUT_TOP

    /** The save prompt is docked just above the attribution, like the zoom pair. */
    private const val SAVE_PROMPT_BOTTOM = ATTRIBUTION_CLEARANCE_DP

    /** Reserved only to decide whether the prompt fits at all. */
    const val SAVE_PROMPT_HEIGHT_DP = 52f

    /**
     * A prompt narrower than this is not worth showing: it would wrap "No
     * street detail saved here" into a column of single words next to a
     * dismiss cross.
     */
    const val SAVE_PROMPT_MIN_WIDTH_DP = 120f

    /** Map height needed for the tallest arrangement: both blocks stacked. */
    const val BOTH_STACKED_MIN_HEIGHT_DP = LOCATE_TOP + GAP_DP + TOP_BLOCK_STACKED_DP

    /** Map height needed for a stacked top pair over a single bottom row. */
    const val BOTTOM_ROW_MIN_HEIGHT_DP = BOTTOM_ROW_TOP + GAP_DP + TOP_BLOCK_STACKED_DP

    /** Map height at or above which all five buttons are shown, however folded. */
    const val ALL_CONTROLS_MIN_HEIGHT_DP = BOTTOM_ROW_TOP + GAP_DP + TOP_BLOCK_ROW_DP

    /** Map must be at least this tall for the save prompt to be shown. */
    const val SAVE_PROMPT_MIN_HEIGHT_DP =
        SAVE_PROMPT_BOTTOM + SAVE_PROMPT_HEIGHT_DP + TOP_MARGIN_DP

    /** Map must be at least this tall for the Places button, prompt or not. */
    const val PLACES_MIN_HEIGHT_DP =
        ATTRIBUTION_CLEARANCE_DP + SAVE_PROMPT_HEIGHT_DP + GAP_DP + BUTTON_DP + TOP_INSET_DP

    /** The same for the compass, which sits one slot below Places. */
    const val COMPASS_MIN_HEIGHT_DP = PLACES_MIN_HEIGHT_DP + BUTTON_DP + GAP_DP

    /**
     * A deliberately pessimistic floor for "the map on a real phone, with a
     * real warning up".
     *
     * A 360x640dp phone gives about 470dp of map with nothing showing. A camera
     * verdict band and a radio alert band are about 64dp each, the top chrome
     * another 90dp or so, and the bottom nav 56dp. Even stacking every one of
     * those the map does not get below ~200dp. 180dp is under that with room to
     * spare, and the test suite asserts that NOTHING is dropped at or above it
     * - the condition vc66 failed.
     */
    const val PHONE_WARNED_HEIGHT_DP = 180f

    /** Distance from the map's left edge to the left side of the right column. */
    fun columnLeft(mapWidthDp: Float): Float = mapWidthDp - EDGE_DP - BUTTON_DP

    /** Distance from the map's left edge to the right side of the right column. */
    fun columnRight(mapWidthDp: Float): Float = mapWidthDp - EDGE_DP

    /**
     * Left edge of the slot [index] places from the right-hand edge, counting
     * the outermost as 0 and walking inwards.
     */
    private fun slotLeft(mapWidthDp: Float, index: Int): Float =
        columnLeft(mapWidthDp) - index * (BUTTON_DP + GAP_DP)

    /** Does a row of [count] buttons fit across the map without passing the inset? */
    private fun rowFits(mapWidthDp: Float, count: Int): Boolean =
        slotLeft(mapWidthDp, count - 1) >= EDGE_DP

    /** A button-sized rectangle in slot [index], at [bottom] dp up from the bottom. */
    private fun slot(mapWidthDp: Float, index: Int, bottom: Float): Rect {
        val left = slotLeft(mapWidthDp, index)
        return Rect(left = left, right = left + BUTTON_DP, bottom = bottom, top = bottom + BUTTON_DP)
    }

    /** A button-sized rectangle in slot [index], [downFromTop] dp below the top edge. */
    private fun topSlot(
        mapWidthDp: Float,
        mapHeightDp: Float,
        index: Int,
        downFromTop: Float,
    ): Rect = slot(mapWidthDp, index, mapHeightDp - downFromTop - BUTTON_DP)

    /**
     * Place the controls for a map of this size.
     *
     * [wantSavePrompt] is the caller's decision about whether the prompt is
     * relevant at all (zoomed to street level, nothing saved here, not
     * dismissed, no panel open). This function only decides whether it FITS.
     */
    fun layout(
        mapWidthDp: Float,
        mapHeightDp: Float,
        wantSavePrompt: Boolean,
    ): Controls {
        // A map narrower than one button and its insets has nowhere to put a
        // column at all. Everything goes rather than overlapping in a sliver.
        if (columnLeft(mapWidthDp) < EDGE_DP) {
            return Controls(
                zoomIn = null,
                zoomOut = null,
                locate = null,
                filter = null,
                offline = null,
                savePrompt = null,
            )
        }

        val bottomRowFits = rowFits(mapWidthDp, 3)
        val topRowFits = rowFits(mapWidthDp, 2)

        // The tallest arrangement that fits, never a shorter one: folding the
        // buttons into a row is a concession, not a preference.
        val topArrangement: Arrangement
        val bottomArrangement: Arrangement
        when {
            mapHeightDp >= BOTH_STACKED_MIN_HEIGHT_DP -> {
                topArrangement = Arrangement.STACKED
                bottomArrangement = Arrangement.STACKED
            }
            bottomRowFits && mapHeightDp >= BOTTOM_ROW_MIN_HEIGHT_DP -> {
                topArrangement = Arrangement.STACKED
                bottomArrangement = Arrangement.SIDE_BY_SIDE
            }
            bottomRowFits && topRowFits && mapHeightDp >= ALL_CONTROLS_MIN_HEIGHT_DP -> {
                topArrangement = Arrangement.SIDE_BY_SIDE
                bottomArrangement = Arrangement.SIDE_BY_SIDE
            }
            else -> {
                // Below every arrangement that holds all five. Fold whatever
                // can be folded and let the drop logic below take over.
                topArrangement = if (topRowFits) Arrangement.SIDE_BY_SIDE else Arrangement.STACKED
                bottomArrangement =
                    if (bottomRowFits) Arrangement.SIDE_BY_SIDE else Arrangement.STACKED
            }
        }

        // ---- the top pair, anchored to the top edge -------------------------
        //
        // Filter stays nearest the edge it was on in both forms: topmost when
        // stacked, outermost when side by side. It is kept in preference to
        // offline for the same reason zoom outranks locate - it is the one that
        // changes what the map SHOWS.
        // Both forms must also clear the attribution strip, which a
        // top-anchored button reaches on an absurdly short map. The credit is
        // the one thing that may never be covered.
        val topBlockDepth =
            if (topArrangement == Arrangement.STACKED) TOP_BLOCK_STACKED_DP else TOP_BLOCK_ROW_DP
        val filter = if (mapHeightDp >= TOP_BLOCK_ROW_DP + ATTRIBUTION_CLEARANCE_DP) {
            topSlot(mapWidthDp, mapHeightDp, index = 0, downFromTop = TOP_INSET_DP)
        } else {
            null
        }
        val offline = when {
            filter == null -> null
            topArrangement == Arrangement.SIDE_BY_SIDE ->
                topSlot(mapWidthDp, mapHeightDp, index = 1, downFromTop = TOP_INSET_DP)
            mapHeightDp >= TOP_BLOCK_STACKED_DP + ATTRIBUTION_CLEARANCE_DP ->
                topSlot(
                    mapWidthDp,
                    mapHeightDp,
                    index = 0,
                    downFromTop = TOP_INSET_DP + BUTTON_DP + GAP_DP,
                )
            else -> null
        }

        // How far up from the bottom the top block's underside sits. Bottom
        // controls may not reach past it, less a gap.
        val topUnderside = if (filter == null) {
            mapHeightDp
        } else {
            mapHeightDp - (if (offline == null) TOP_BLOCK_ROW_DP else topBlockDepth)
        }
        val bottomCeiling = topUnderside - GAP_DP

        // ---- the bottom block ----------------------------------------------
        val zoomIn: Rect?
        val zoomOut: Rect?
        val locate: Rect?
        if (bottomArrangement == Arrangement.SIDE_BY_SIDE) {
            // One row: locate, -, + reading left to right, so the zoom pair
            // stays adjacent with minus left of plus, and locate - the one
            // recoverable by panning - takes the inner slot.
            val fits = bottomRowFits && bottomCeiling >= BOTTOM_ROW_TOP
            zoomIn = if (fits) slot(mapWidthDp, 0, ZOOM_OUT_BOTTOM) else null
            zoomOut = if (fits) slot(mapWidthDp, 1, ZOOM_OUT_BOTTOM) else null
            locate = if (fits) slot(mapWidthDp, 2, ZOOM_OUT_BOTTOM) else null
        } else {
            // Both zoom buttons or neither: a lone "-" with no "+" is not a
            // zoom control, it is a puzzle.
            val showZoom = bottomCeiling >= ZOOM_IN_TOP
            zoomIn = if (showZoom) slot(mapWidthDp, 0, ZOOM_IN_BOTTOM) else null
            zoomOut = if (showZoom) slot(mapWidthDp, 0, ZOOM_OUT_BOTTOM) else null
            locate = if (bottomCeiling >= LOCATE_TOP) slot(mapWidthDp, 0, LOCATE_BOTTOM) else null
        }

        // ---- the save prompt -------------------------------------------------
        //
        // Width is taken from the LEFTMOST button actually placed, not from a
        // hardcoded column: the bottom row reaches three slots in, and the
        // prompt has to clear whichever arrangement was chosen. Deriving it
        // means a future arrangement cannot silently reintroduce the overlap.
        val buttons = listOfNotNull(zoomIn, zoomOut, locate, filter, offline)
        val leftmostButton = buttons.minOfOrNull { it.left } ?: mapWidthDp
        val promptRight = leftmostButton - GAP_DP
        val promptWidth = promptRight - EDGE_DP
        val savePrompt = if (
            wantSavePrompt &&
            promptWidth >= SAVE_PROMPT_MIN_WIDTH_DP &&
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

        // ---- the left column: Places, then the compass -----------------------
        //
        // Top-anchored on the left edge. The heights below leave room for the
        // attribution strip and the save prompt under them, whether or not the
        // prompt is showing, so neither can appear and then vanish. The width
        // check keeps them clear of the bottom row on a very narrow map.
        val leftFits = leftmostButton >= EDGE_DP + BUTTON_DP + GAP_DP
        fun leftSlot(downFromTop: Float) = Rect(
            left = EDGE_DP,
            right = EDGE_DP + BUTTON_DP,
            bottom = mapHeightDp - downFromTop - BUTTON_DP,
            top = mapHeightDp - downFromTop,
        )
        val places =
            if (leftFits && mapHeightDp >= PLACES_MIN_HEIGHT_DP) leftSlot(TOP_INSET_DP) else null
        val compass = if (leftFits && mapHeightDp >= COMPASS_MIN_HEIGHT_DP) {
            leftSlot(TOP_INSET_DP + BUTTON_DP + GAP_DP)
        } else {
            null
        }

        return Controls(
            zoomIn = zoomIn,
            zoomOut = zoomOut,
            locate = locate,
            filter = filter,
            offline = offline,
            savePrompt = savePrompt,
            places = places,
            compass = compass,
            topArrangement = topArrangement,
            bottomArrangement = bottomArrangement,
        )
    }

    /**
     * Inset from the map's RIGHT edge for a control at [rect], which is how
     * Compose places it: `align(BottomEnd)` plus an end padding.
     */
    fun endInset(mapWidthDp: Float, rect: Rect): Float = mapWidthDp - rect.right
}
