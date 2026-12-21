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

/**
 * Draws mapped surveillance cameras as small lens dots: a white halo, a dark
 * body and a lens coloured by kind. Deliberately unlike the blue "you are
 * here" dot, which keeps its own look and always draws on top because this
 * overlay is inserted beneath it.
 *
 * A plain [Overlay] rather than one [org.osmdroid.views.overlay.Marker] per
 * camera: a few thousand dots cost one draw pass and no view inflation, and
 * nothing here allocates inside the draw loop.
 *
 * Tapping a dot reports it through [onSelect]; tapping bare map reports null,
 * which is what dismisses an open popup.
 */
class CameraMarkersOverlay(
    private val density: Float,
    private val onSelect: (SurveillanceCamera?) -> Unit,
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

    private val scratchPoint = Point()
    private val scratchGeo = GeoPoint(0.0, 0.0)

    // A second pair for the tap path. Hit-testing and drawing both run on the
    // UI thread so they cannot interleave, but sharing mutable scratch between
    // two unrelated code paths is the kind of thing that stops being true
    // later.
    private val hitPoint = Point()
    private val hitGeo = GeoPoint(0.0, 0.0)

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

    private fun fillPaint(argb: Int) = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = argb
        style = Paint.Style.FILL
    }

    override fun draw(canvas: Canvas, projection: Projection) {
        val snapshot = cameras
        if (snapshot.isEmpty()) return
        val open = selected

        val width = canvas.width
        val height = canvas.height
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
            canvas.drawCircle(x, y, haloRadius, haloPaint)
            canvas.drawCircle(x, y, bodyRadius, bodyPaint)
            canvas.drawCircle(x, y, lensRadius, lensPaints.getValue(camera.kind))
            if (open != null && open.latitude == camera.latitude &&
                open.longitude == camera.longitude
            ) {
                canvas.drawCircle(x, y, selectedRadius, selectedPaint)
            }
        }
    }

    /**
     * Hit-tests in pixel space, exactly where [draw] put the dots, so the tap
     * target cannot drift from what the user can see. The nearest dot inside
     * the slop radius wins, which keeps dense clusters predictable.
     */
    override fun onSingleTapConfirmed(e: MotionEvent?, mapView: MapView?): Boolean {
        val event = e ?: return false
        val map = mapView ?: return false
        val snapshot = cameras
        if (snapshot.isEmpty()) {
            onSelect(null)
            return false
        }

        val projection = map.projection
        var best: SurveillanceCamera? = null
        var bestDistance = Float.MAX_VALUE
        for (camera in snapshot) {
            hitGeo.setCoords(camera.latitude, camera.longitude)
            projection.toPixels(hitGeo, hitPoint)
            val dx = hitPoint.x - event.x
            val dy = hitPoint.y - event.y
            val distance = dx * dx + dy * dy
            if (distance < bestDistance) {
                bestDistance = distance
                best = camera
            }
        }

        if (best == null || bestDistance > tapSlop * tapSlop) {
            // Tapping empty map closes an open popup; let the event carry on.
            onSelect(null)
            return false
        }
        onSelect(best)
        map.invalidate()
        return true
    }
}
