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
import kotlin.math.log10

/**
 * A tapped camera, plus how many cameras were stacked under the same pin.
 *
 * The count travels with the selection so the popup can say "3 here" rather
 * than silently describing one of three.
 */
data class CameraSelection(
    val camera: SurveillanceCamera,
    val stackCount: Int,
)

/**
 * Draws the clustered camera layer.
 *
 * This overlay is a **pure renderer**: it projects precomputed
 * [CameraCluster]s and draws them. It does no grouping, no counting and no
 * string formatting of its own.
 *
 * That split is the fix for the bouncing badges. Clustering used to happen
 * here, on a pixel grid, once per draw pass - so every pan re-partitioned the
 * same points against a moving origin and the numbers jittered. Grouping now
 * happens once per viewport settle, off the main thread, on a grid anchored to
 * the world (see [CameraIndex.clusterInBounds]). A cluster keeps its members
 * and its number until the zoom step actually changes.
 *
 * Nothing in [draw] allocates: every paint is built once, the label strings
 * arrive precomputed on the cluster, and one [Point]/[GeoPoint] pair is reused
 * across the loop.
 *
 * Three renderings, by what the cluster actually is:
 * - one camera -> a normal per-type pin;
 * - several cameras on effectively one spot ([CameraCluster.tight]) -> the
 *   same per-type pin with an "N here" badge;
 * - several cameras spread over an area -> a neutral cluster circle with the
 *   count, deliberately unlike a pin, which zooms in when tapped.
 */
class CameraMarkersOverlay(
    private val density: Float,
    private val onSelect: (CameraSelection?) -> Unit,
    private val onCluster: (CameraCluster) -> Unit,
) : Overlay() {

    /** Replaced wholesale on each viewport settle; read on the draw thread. */
    @Volatile
    var clusters: List<CameraCluster> = emptyList()

    /** The camera whose info popup is open, drawn with a ring around it. */
    @Volatile
    var selected: SurveillanceCamera? = null

    private val haloRadius = Tuning.MARKER_HALO_DP * density
    private val bodyRadius = Tuning.MARKER_BODY_DP * density
    private val lensRadius = Tuning.MARKER_LENS_DP * density
    private val selectedRadius = Tuning.MARKER_SELECTED_RING_DP * density
    private val tapSlop = Tuning.MARKER_TAP_SLOP_DP * density
    private val badgeRadius = Tuning.MARKER_BADGE_RADIUS_DP * density
    private val clusterBaseRadius = Tuning.CLUSTER_RADIUS_BASE_DP * density
    private val clusterStepRadius = Tuning.CLUSTER_RADIUS_STEP_DP * density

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

    private val clusterFillPaint = fillPaint(Tuning.ClusterFill.toArgb())

    private val clusterStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Tuning.ClusterStroke.toArgb()
        style = Paint.Style.STROKE
        strokeWidth = Tuning.CLUSTER_STROKE_DP * density
    }

    private val clusterTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Tuning.ClusterText.toArgb()
        textAlign = Paint.Align.CENTER
        textSize = Tuning.CLUSTER_TEXT_DP * density
        isFakeBoldText = true
    }

    private fun fillPaint(argb: Int) = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = argb
        style = Paint.Style.FILL
    }

    override fun draw(canvas: Canvas, projection: Projection) {
        val snapshot = clusters
        if (snapshot.isEmpty()) return

        val open = selected
        val width = canvas.width
        val height = canvas.height

        for (cluster in snapshot) {
            scratchGeo.setCoords(cluster.latitude, cluster.longitude)
            projection.toPixels(scratchGeo, scratchPoint)
            val x = scratchPoint.x.toFloat()
            val y = scratchPoint.y.toFloat()

            val extent = if (cluster.isPin) selectedRadius else clusterRadius(cluster.count)
            // Cheap cull: skip anything off-screen rather than asking the
            // canvas to clip every marker.
            if (x < -extent || y < -extent || x > width + extent || y > height + extent) {
                continue
            }

            if (cluster.isPin) {
                val camera = cluster.representative
                canvas.drawCircle(x, y, haloRadius, haloPaint)
                canvas.drawCircle(x, y, bodyRadius, bodyPaint)
                canvas.drawCircle(x, y, lensRadius, lensPaints.getValue(camera.kind))
                if (open != null && samePoint(open, camera)) {
                    canvas.drawCircle(x, y, selectedRadius, selectedPaint)
                }
                // Coincident cameras on one spot: the old "N here" badge.
                if (cluster.count > 1) {
                    drawBadge(canvas, x, y, cluster.label)
                }
            } else {
                drawCluster(canvas, x, y, cluster)
            }
        }
    }

    /** Count badge, up and to the right of the pin it belongs to. */
    private fun drawBadge(canvas: Canvas, x: Float, y: Float, label: String) {
        val cx = x + haloRadius * 0.85f
        val cy = y - haloRadius * 0.85f
        canvas.drawCircle(cx, cy, badgeRadius, badgeFillPaint)
        canvas.drawCircle(cx, cy, badgeRadius, badgeStrokePaint)
        // Centre the glyphs on the circle rather than on the text baseline.
        val baseline = cy - (badgeTextPaint.descent() + badgeTextPaint.ascent()) / 2f
        canvas.drawText(label, cx, baseline, badgeTextPaint)
    }

    /** The neutral "many cameras in this area" circle. */
    private fun drawCluster(canvas: Canvas, x: Float, y: Float, cluster: CameraCluster) {
        val radius = clusterRadius(cluster.count)
        canvas.drawCircle(x, y, radius, clusterFillPaint)
        canvas.drawCircle(x, y, radius, clusterStrokePaint)
        val baseline = y - (clusterTextPaint.descent() + clusterTextPaint.ascent()) / 2f
        canvas.drawText(cluster.label, x, baseline, clusterTextPaint)
    }

    /**
     * Logarithmic, so a cluster of 12 and a cluster of 120,000 are both
     * readable and neither swallows the screen.
     */
    private fun clusterRadius(count: Int): Float =
        clusterBaseRadius + clusterStepRadius * log10(count.toFloat().coerceAtLeast(1f))

    private fun samePoint(a: SurveillanceCamera, b: SurveillanceCamera): Boolean =
        a.latitude == b.latitude && a.longitude == b.longitude

    /**
     * Hit-tests in pixel space, exactly where [draw] put the markers, so the
     * tap target cannot drift from what the user can see.
     *
     * A pin reports a selection for the popup; a cluster asks to be zoomed
     * into. Each marker's own radius is its target, so a big cluster is easier
     * to hit than a lone pin, which is what the eye expects.
     */
    override fun onSingleTapConfirmed(e: MotionEvent?, mapView: MapView?): Boolean {
        val event = e ?: return false
        val map = mapView ?: return false
        val snapshot = clusters
        if (snapshot.isEmpty()) {
            onSelect(null)
            return false
        }

        val projection = map.projection
        var best: CameraCluster? = null
        var bestDistance = Float.MAX_VALUE
        for (cluster in snapshot) {
            hitGeo.setCoords(cluster.latitude, cluster.longitude)
            projection.toPixels(hitGeo, hitPoint)
            val dx = hitPoint.x - event.x
            val dy = hitPoint.y - event.y
            val distance = dx * dx + dy * dy
            val reach = if (cluster.isPin) tapSlop else clusterRadius(cluster.count)
            if (distance <= reach * reach && distance < bestDistance) {
                bestDistance = distance
                best = cluster
            }
        }

        val hit = best
        if (hit == null) {
            // Tapping empty map closes an open popup; let the event carry on.
            onSelect(null)
            return false
        }

        if (hit.isPin) {
            onSelect(CameraSelection(hit.representative, hit.count))
            map.invalidate()
        } else {
            // A cluster is a region, not a device: zoom into it instead of
            // claiming to describe one camera out of hundreds.
            onSelect(null)
            onCluster(hit)
        }
        return true
    }
}

/**
 * True when this should render as an individual pin rather than a cluster
 * circle: either one camera, or several sitting on the same spot.
 */
private val CameraCluster.isPin: Boolean get() = count == 1 || tight
