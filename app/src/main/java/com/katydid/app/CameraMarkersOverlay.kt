package com.katydid.app

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Point
import android.view.MotionEvent
import androidx.compose.ui.graphics.toArgb
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.MapView
import org.osmdroid.views.Projection
import org.osmdroid.views.overlay.Overlay
import kotlin.math.floor

/**
 * A tapped camera, plus how many cameras were stacked under the same pin.
 *
 * The count travels with the selection so the popup can say "3 cameras here"
 * rather than silently describing one of three.
 */
data class CameraSelection(
    val camera: SurveillanceCamera,
    val stackCount: Int,
)

/**
 * Draws mapped surveillance cameras as small lens dots: a white halo, a dark
 * body and a lens coloured by kind. Deliberately unlike the blue "you are
 * here" dot, which keeps its own look and always draws on top because this
 * overlay is inserted beneath it.
 *
 * A plain [Overlay] rather than one [org.osmdroid.views.overlay.Marker] per
 * camera: a few thousand dots cost one draw pass and no view inflation.
 *
 * ## Stacking
 *
 * Pins landing inside the same [Tuning.MARKER_CLUSTER_CELL_DP] square are
 * drawn once with a count badge. Without this, two cameras on one corner draw
 * exactly on top of each other and the map appears to disagree with the
 * "N cameras in view" count.
 *
 * ## Low zoom
 *
 * Below [Tuning.MARKER_MIN_ZOOM] nothing is drawn at all. At that scale the
 * dots overlap into a smear that tells the user nothing, and osmdroid's
 * projection stops placing them truthfully - points were piling into a band at
 * the bottom of the screen. The in-view count carries the information instead.
 *
 * Tapping a dot reports it through [onSelect]; tapping bare map reports null,
 * which is what dismisses an open popup.
 */
class CameraMarkersOverlay(
    private val density: Float,
    private val onSelect: (CameraSelection?) -> Unit,
) : Overlay() {

    /** Replaced wholesale on each viewport scan; read on the draw thread. */
    @Volatile
    var cameras: List<SurveillanceCamera> = emptyList()

    /** The camera whose info popup is open, drawn with a ring around it. */
    @Volatile
    var selected: SurveillanceCamera? = null

    private val haloRadius = Tuning.MARKER_HALO_DP * density
    private val bodyRadius = Tuning.MARKER_BODY_DP * density
    private val lensRadius = Tuning.MARKER_LENS_DP * density
    private val selectedRadius = Tuning.MARKER_SELECTED_RING_DP * density
    private val tapSlop = Tuning.MARKER_TAP_SLOP_DP * density
    private val clusterCell = Tuning.MARKER_CLUSTER_CELL_DP * density
    private val badgeRadius = Tuning.MARKER_BADGE_RADIUS_DP * density

    private val scratchPoint = Point()
    private val scratchGeo = GeoPoint(0.0, 0.0)

    // A second pair for the tap path. Hit-testing and drawing both run on the
    // UI thread so they cannot interleave, but sharing mutable scratch between
    // two unrelated code paths is the kind of thing that stops being true
    // later.
    private val hitPoint = Point()
    private val hitGeo = GeoPoint(0.0, 0.0)

    // Cluster accumulators, reused across draw passes so panning allocates
    // nothing per frame. Parallel arrays keyed by insertion order; cellToSlot
    // maps a grid cell to its index in them.
    private val cellToSlot = HashMap<Long, Int>()
    private var slotX = FloatArray(256)
    private var slotY = FloatArray(256)
    private var slotCount = IntArray(256)
    private val slotCamera = ArrayList<SurveillanceCamera>(256)

    private val haloPaint = fillPaint(Tuning.MarkerHalo.toArgb())
    private val bodyPaint = fillPaint(Tuning.MarkerBody.toArgb())

    /** One paint per kind, built once: no allocation inside the draw loop. */
    private val lensPaints = mapOf(
        CameraKind.ALPR to fillPaint(Tuning.LensAlpr.toArgb()),
        CameraKind.CAMERA to fillPaint(Tuning.LensCamera.toArgb()),
        CameraKind.GUNSHOT to fillPaint(Tuning.LensGunshot.toArgb()),
        CameraKind.OTHER to fillPaint(Tuning.LensOther.toArgb()),
    )

    private val selectedPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Tuning.MarkerSelected.toArgb()
        style = Paint.Style.STROKE
        strokeWidth = Tuning.MARKER_SELECTED_STROKE_DP * density
    }

    private val badgeFillPaint = fillPaint(Tuning.MarkerBadgeFill.toArgb())

    private val badgeStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Tuning.MarkerHalo.toArgb()
        style = Paint.Style.STROKE
        strokeWidth = Tuning.MARKER_BADGE_STROKE_DP * density
    }

    private val badgeTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Tuning.MarkerBadgeText.toArgb()
        textAlign = Paint.Align.CENTER
        textSize = Tuning.MARKER_BADGE_TEXT_DP * density
        isFakeBoldText = true
    }

    private fun fillPaint(argb: Int) = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = argb
        style = Paint.Style.FILL
    }

    override fun draw(canvas: Canvas, projection: Projection) {
        val snapshot = cameras
        if (snapshot.isEmpty()) return
        // Belt and braces: the viewport query already stops supplying markers
        // below this zoom, but the overlay refuses to draw them either way, so
        // no future caller can reintroduce the bottom-banding.
        if (projection.zoomLevel < Tuning.MARKER_MIN_ZOOM) return

        val open = selected
        val width = canvas.width
        val height = canvas.height

        cellToSlot.clear()
        slotCamera.clear()
        var slots = 0

        for (camera in snapshot) {
            scratchGeo.setCoords(camera.latitude, camera.longitude)
            projection.toPixels(scratchGeo, scratchPoint)
            val x = scratchPoint.x.toFloat()
            val y = scratchPoint.y.toFloat()
            // Cheap cull: skip anything off-screen rather than asking the
            // canvas to clip every dot.
            if (x < -selectedRadius || y < -selectedRadius ||
                x > width + selectedRadius || y > height + selectedRadius
            ) {
                continue
            }

            val cell = cellKey(x, y)
            val existing = cellToSlot[cell]
            if (existing != null) {
                slotCount[existing]++
                // Keep the open popup's camera as the cell's representative, so
                // the selection ring stays on the pin the user tapped.
                if (open != null && samePoint(open, camera)) {
                    slotX[existing] = x
                    slotY[existing] = y
                    slotCamera[existing] = camera
                }
                continue
            }

            if (slots == slotX.size) {
                val grown = slots * 2
                slotX = slotX.copyOf(grown)
                slotY = slotY.copyOf(grown)
                slotCount = slotCount.copyOf(grown)
            }
            slotX[slots] = x
            slotY[slots] = y
            slotCount[slots] = 1
            slotCamera.add(camera)
            cellToSlot[cell] = slots
            slots++
        }

        for (slot in 0 until slots) {
            val x = slotX[slot]
            val y = slotY[slot]
            val camera = slotCamera[slot]
            canvas.drawCircle(x, y, haloRadius, haloPaint)
            canvas.drawCircle(x, y, bodyRadius, bodyPaint)
            canvas.drawCircle(x, y, lensRadius, lensPaints.getValue(camera.kind))
            if (open != null && samePoint(open, camera)) {
                canvas.drawCircle(x, y, selectedRadius, selectedPaint)
            }
            val stacked = slotCount[slot]
            if (stacked > 1) drawBadge(canvas, x, y, stacked)
        }
    }

    /** Count badge, up and to the right of the pin it belongs to. */
    private fun drawBadge(canvas: Canvas, x: Float, y: Float, count: Int) {
        val cx = x + haloRadius * 0.85f
        val cy = y - haloRadius * 0.85f
        canvas.drawCircle(cx, cy, badgeRadius, badgeFillPaint)
        canvas.drawCircle(cx, cy, badgeRadius, badgeStrokePaint)
        // Centre the glyphs on the circle rather than on the text baseline.
        val baseline = cy - (badgeTextPaint.descent() + badgeTextPaint.ascent()) / 2f
        canvas.drawText(badgeLabel(count), cx, baseline, badgeTextPaint)
    }

    private fun badgeLabel(count: Int): String = if (count > 99) "99+" else count.toString()

    private fun cellKey(x: Float, y: Float): Long {
        val cellX = floor(x / clusterCell).toLong()
        val cellY = floor(y / clusterCell).toLong()
        return (cellX shl 32) xor (cellY and 0xFFFFFFFFL)
    }

    private fun samePoint(a: SurveillanceCamera, b: SurveillanceCamera): Boolean =
        a.latitude == b.latitude && a.longitude == b.longitude

    /**
     * Hit-tests in pixel space, exactly where [draw] put the dots, so the tap
     * target cannot drift from what the user can see. The nearest dot inside
     * the slop radius wins, which keeps dense clusters predictable.
     */
    override fun onSingleTapConfirmed(e: MotionEvent?, mapView: MapView?): Boolean {
        val event = e ?: return false
        val map = mapView ?: return false
        val snapshot = cameras
        // Nothing drawn means nothing to hit: at low zoom a tap is a map tap.
        if (snapshot.isEmpty() || map.projection.zoomLevel < Tuning.MARKER_MIN_ZOOM) {
            onSelect(null)
            return false
        }

        val projection = map.projection
        var best: SurveillanceCamera? = null
        var bestX = 0f
        var bestY = 0f
        var bestDistance = Float.MAX_VALUE
        for (camera in snapshot) {
            hitGeo.setCoords(camera.latitude, camera.longitude)
            projection.toPixels(hitGeo, hitPoint)
            val x = hitPoint.x.toFloat()
            val y = hitPoint.y.toFloat()
            val dx = x - event.x
            val dy = y - event.y
            val distance = dx * dx + dy * dy
            if (distance < bestDistance) {
                bestDistance = distance
                best = camera
                bestX = x
                bestY = y
            }
        }

        if (best == null || bestDistance > tapSlop * tapSlop) {
            // Tapping empty map closes an open popup; let the event carry on.
            onSelect(null)
            return false
        }

        // How many share the winner's cell, so the popup can report the stack.
        val winnerCell = cellKey(bestX, bestY)
        var stacked = 0
        for (camera in snapshot) {
            hitGeo.setCoords(camera.latitude, camera.longitude)
            projection.toPixels(hitGeo, hitPoint)
            if (cellKey(hitPoint.x.toFloat(), hitPoint.y.toFloat()) == winnerCell) stacked++
        }

        onSelect(CameraSelection(best, stacked.coerceAtLeast(1)))
        map.invalidate()
        return true
    }
}
