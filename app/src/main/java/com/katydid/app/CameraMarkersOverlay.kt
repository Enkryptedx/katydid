package com.katydid.app

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Point
import androidx.compose.ui.graphics.toArgb
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.Projection
import org.osmdroid.views.overlay.Overlay

/**
 * Draws mapped surveillance cameras as small lens dots: a white halo, a dark
 * body and a cyan lens. Deliberately unlike osmdroid's blue "you are here"
 * marker, which keeps its own look and always draws on top because this
 * overlay is inserted beneath it.
 *
 * A plain [Overlay] rather than one [org.osmdroid.views.overlay.Marker] per
 * camera: a few hundred dots cost one draw pass and no view inflation, and
 * nothing here allocates inside the draw loop.
 */
class CameraMarkersOverlay(density: Float) : Overlay() {

    /** Replaced wholesale on each successful fetch; read on the draw thread. */
    @Volatile
    var cameras: List<SurveillanceCamera> = emptyList()

    private val haloRadius = Tuning.MARKER_HALO_DP * density
    private val bodyRadius = Tuning.MARKER_BODY_DP * density
    private val lensRadius = Tuning.MARKER_LENS_DP * density

    private val scratchPoint = Point()
    private val scratchGeo = GeoPoint(0.0, 0.0)

    private val haloPaint = paint(Tuning.MarkerHalo.toArgb())
    private val bodyPaint = paint(Tuning.MarkerBody.toArgb())
    private val lensPaint = paint(Tuning.MarkerLens.toArgb())

    private fun paint(argb: Int) = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = argb
        style = Paint.Style.FILL
    }

    override fun draw(canvas: Canvas, projection: Projection) {
        val snapshot = cameras
        if (snapshot.isEmpty()) return

        val width = canvas.width
        val height = canvas.height
        for (camera in snapshot) {
            scratchGeo.setCoords(camera.latitude, camera.longitude)
            projection.toPixels(scratchGeo, scratchPoint)
            val x = scratchPoint.x.toFloat()
            val y = scratchPoint.y.toFloat()
            // Cheap cull: skip anything off-screen rather than asking the
            // canvas to clip every dot.
            if (x < -haloRadius || y < -haloRadius ||
                x > width + haloRadius || y > height + haloRadius
            ) {
                continue
            }
            canvas.drawCircle(x, y, haloRadius, haloPaint)
            canvas.drawCircle(x, y, bodyRadius, bodyPaint)
            canvas.drawCircle(x, y, lensRadius, lensPaint)
        }
    }
}
