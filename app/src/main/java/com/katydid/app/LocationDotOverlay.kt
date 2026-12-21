package com.katydid.app

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.location.Location
import androidx.compose.ui.graphics.toArgb
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.mylocation.GpsMyLocationProvider
import org.osmdroid.views.overlay.mylocation.IMyLocationProvider
import org.osmdroid.views.overlay.mylocation.MyLocationNewOverlay
import kotlin.math.ceil

/**
 * The user's own position: a filled blue circle with a thin white outline,
 * over osmdroid's accuracy circle.
 *
 * Replaces the stock yellow "person" glyph. osmdroid picks between two
 * bitmaps in `drawMyLocation` — the person icon normally, and the direction
 * arrow whenever the fix carries a bearing — so **both** are set to the same
 * dot. Setting only the person icon leaves the stock arrow appearing the
 * moment the user starts walking, which is exactly when they are looking at
 * the screen.
 *
 * The dot is drawn into a bitmap once rather than shipped as a drawable, so
 * there is no density-bucketed PNG set to keep in step with [Tuning].
 *
 * Also forwards every fix up to Compose while leaving osmdroid's own follow
 * behaviour untouched.
 */
class LocationDotOverlay(
    provider: GpsMyLocationProvider,
    private val map: MapView,
    density: Float,
    private val onFix: (Location) -> Unit,
) : MyLocationNewOverlay(provider, map) {

    init {
        val dot = buildDot(density)
        // Person icon AND direction arrow: see the class comment. Set through
        // the two single-bitmap setters rather than the deprecated
        // setDirectionArrow(Bitmap, Bitmap) pair.
        setPersonIcon(dot)
        setDirectionIcon(dot)
        // Anchor on the centre of the dot. The stock hotspot is the tip of the
        // person glyph's feet, which would hang the dot above the real fix.
        setPersonAnchor(0.5f, 0.5f)
        setDirectionAnchor(0.5f, 0.5f)
        // Keep the accuracy ring, tinted to match the dot. `drawMyLocation`
        // re-applies its own alpha and style on each pass, so only the RGB
        // set here survives — which is all we want to change.
        mCirclePaint.color = Tuning.LocationAccuracy.toArgb()
        setDrawAccuracyEnabled(true)
    }

    override fun onLocationChanged(location: Location?, source: IMyLocationProvider?) {
        super.onLocationChanged(location, source)
        // Arrives on a provider thread; hop to the main thread before touching
        // Compose state.
        if (location != null) map.post { onFix(location) }
    }

    private companion object {
        fun buildDot(density: Float): Bitmap {
            val radius = Tuning.LOCATION_DOT_RADIUS_DP * density
            val outline = Tuning.LOCATION_DOT_OUTLINE_DP * density
            val shadow = Tuning.LOCATION_DOT_SHADOW_DP * density

            // Pad for the shadow's blur and its downward offset so nothing is
            // clipped at the bitmap edge.
            val padding = shadow * 2f
            val extent = radius + outline + padding
            val size = ceil(extent * 2f).toInt().coerceAtLeast(1)
            val centre = size / 2f

            val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bitmap)

            // A bitmap-backed canvas is software, so setShadowLayer renders
            // here without needing a hardware-layer opt-out on the view.
            val outlinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Tuning.LocationDotOutline.toArgb()
                style = Paint.Style.FILL
                setShadowLayer(shadow, 0f, shadow * 0.4f, 0x55000000)
            }
            canvas.drawCircle(centre, centre, radius + outline, outlinePaint)

            val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Tuning.LocationDotFill.toArgb()
                style = Paint.Style.FILL
            }
            canvas.drawCircle(centre, centre, radius, fillPaint)

            return bitmap
        }
    }
}
