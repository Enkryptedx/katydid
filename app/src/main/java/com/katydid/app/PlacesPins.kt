package com.katydid.app

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PointF
import android.graphics.RectF
import android.graphics.Typeface
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.Style
import org.maplibre.android.style.expressions.Expression
import org.maplibre.android.style.layers.CircleLayer
import org.maplibre.android.style.layers.PropertyFactory
import org.maplibre.android.style.layers.SymbolLayer
import org.maplibre.android.style.sources.GeoJsonSource

/**
 * What the map should show of the Places list, for this session only.
 *
 * Which kinds somebody switched on says something about them, so it is held in
 * memory and never saved or logged - the same rule [PlacesPanel] keeps.
 */
@Stable
internal class PlacesOnMap {
    /** The kinds switched on, by group key. Empty is the default: no pins. */
    var shown: Set<String> by mutableStateOf(emptySet())

    /** The one place sent here by "Show on map". Drawn whatever [shown] says. */
    var picked: PlacesIndex.Place? by mutableStateOf(null)

    /**
     * What to say when kinds are on but no pin can be seen: too many to draw,
     * or none here. Null when there are pins, or nothing is on. Never silent -
     * an empty map after "Show these on the map" reads as broken.
     */
    var hint: String? by mutableStateOf(null)

    fun toggle(group: String) {
        shown = if (group in shown) shown - group else shown + group
    }

    fun clear() {
        shown = emptySet()
        picked = null
        hint = null
    }
}

/**
 * The rules for the pins, with no map in them, so they run on the JVM.
 *
 * A pin is a white disc with a coloured rim and a letter. Cameras are plain
 * filled dots, so the two cannot be mistaken for each other even by somebody
 * who cannot tell the colours apart.
 */
internal object PlacesPinRules {

    /** Letter and colour for one kind. */
    data class Look(val letter: String, val color: String)

    val LOOKS: Map<String, Look> = mapOf(
        "hospital" to Look("H", "#C62828"),
        "pharmacy" to Look("Rx", "#2E7D32"),
        "fuel" to Look("G", "#5D4037"),
        "supermarket" to Look("S", "#6A1B9A"),
        "drinking_water" to Look("W", "#0277BD"),
        "fire_station" to Look("F", "#BF360C"),
        "police" to Look("P", "#1A237E"),
    )

    /**
     * From this MapLibre zoom pins are always drawn, up to [MAX_PINS]. Further
     * out they are drawn only while all of them fit under it. Going by the
     * count and not by the zoom alone matters for the kinds that are few: the
     * nearest hospitals can be five miles off, which is further out than any
     * zoom that suits gas stations in a city.
     */
    const val MIN_ZOOM = 10.5

    /** Discs on screen at once, shared out between the kinds switched on. */
    const val MAX_PINS = 240

    const val ZOOM_IN = "Zoom in to see places"
    const val NONE_HERE = "No places in view. Zoom out."

    /** How many of the nearest places the map opens out to include. */
    const val FIT_NEAREST = 3

    /** Pins allowed per kind: everything while it all fits, else a fair share. */
    fun limitPerKind(kinds: Int, inView: Int): Int = when {
        kinds <= 0 -> 0
        inView <= MAX_PINS -> MAX_PINS
        else -> MAX_PINS / kinds
    }

    /** Too many to draw at this zoom. */
    fun tooMany(inView: Int, zoom: Double): Boolean = inView > MAX_PINS && zoom < MIN_ZOOM

    fun hintFor(shown: Set<String>, inView: Int, zoom: Double): String? = when {
        shown.isEmpty() -> null
        inView == 0 -> NONE_HERE
        tooMany(inView, zoom) -> ZOOM_IN
        else -> null
    }

    /**
     * Names a place without its name: kind and position. Rides on the drawn
     * feature so a tap finds the exact place again, rather than matching the
     * rounded position the renderer hands back.
     */
    fun keyOf(place: PlacesIndex.Place): String =
        "%s:%.5f,%.5f".format(java.util.Locale.US, place.group, place.lat, place.lon)

    /** The picked place first, then the rest, each place once. */
    fun merge(picked: PlacesIndex.Place?, others: List<PlacesIndex.Place>): Map<String, PlacesIndex.Place> {
        val out = LinkedHashMap<String, PlacesIndex.Place>()
        if (picked != null) out[keyOf(picked)] = picked
        for (place in others) out.putIfAbsent(keyOf(place), place)
        return out
    }

    /**
     * The GeoJSON the pins are drawn from. Only fixed words and numbers go in,
     * never a place's name, so there is nothing here that needs escaping.
     */
    fun geoJson(places: Map<String, PlacesIndex.Place>, picked: PlacesIndex.Place?): String {
        val pickedKey = picked?.let { keyOf(it) }
        val sb = StringBuilder(64 + places.size * 160)
        sb.append("""{"type":"FeatureCollection","features":[""")
        var first = true
        for ((key, place) in places) {
            val look = LOOKS[place.group] ?: continue
            if (!first) sb.append(',')
            first = false
            val at = "%.5f,%.5f".format(java.util.Locale.US, place.lon, place.lat)
            sb.append("""{"type":"Feature","geometry":{"type":"Point","coordinates":[""").append(at)
                .append("""]},"properties":{"k":"""").append(key)
                .append("""","t":"""").append(look.letter)
                .append("""","c":"""").append(look.color)
                .append("""","p":""").append(key == pickedKey)
                .append("}}")
        }
        return sb.append("]}").toString()
    }
}

/** The pins on the map itself. Everything here runs on the main thread. */
internal object PlacesPins {
    const val SOURCE = "places-pins"
    const val PICKED_LAYER = "places-pin-picked"
    const val DISC_LAYER = "places-pin-disc"

    /** The style's name for one kind's picture. */
    private fun imageId(letter: String) = "places-pin-$letter"

    /** Draw [json], adding the source and layers if this style has none yet. */
    fun draw(style: Style, json: String, night: Boolean, density: Float) {
        val source = style.getSource(SOURCE) as? GeoJsonSource
        if (source != null) {
            source.setGeoJson(json)
            return
        }
        for (look in PlacesPinRules.LOOKS.values) {
            style.addImage(imageId(look.letter), pinBitmap(density, look, night))
        }
        style.addSource(GeoJsonSource(SOURCE, json))
        // Under the person's own dot when it is already there, so the dot is
        // never hidden by a pin.
        val above = if (style.getLayer(NewMap.ME_ACCURACY_LAYER) != null) {
            NewMap.ME_ACCURACY_LAYER
        } else {
            NewMap.PLACES_LAYER
        }
        val color = Expression.toColor(Expression.get("c"))
        val rim = if (night) Expression.toColor(Expression.literal(NIGHT_INK)) else color
        style.addLayerBelow(
            CircleLayer(PICKED_LAYER, SOURCE).withProperties(
                PropertyFactory.circleRadius(19f),
                PropertyFactory.circleColor(rim),
                PropertyFactory.circleOpacity(0.35f),
            ).withFilter(Expression.eq(Expression.get("p"), Expression.literal(true))),
            above,
        )
        // Disc, rim and letter are ONE picture. As separate layers every letter
        // was drawn above every disc, so a pharmacy inside a supermarket came
        // out as an R, an x and an S on top of each other.
        style.addLayerBelow(
            SymbolLayer(DISC_LAYER, SOURCE).withProperties(
                PropertyFactory.iconImage(
                    Expression.concat(Expression.literal(imageId("")), Expression.get("t")),
                ),
                PropertyFactory.iconAllowOverlap(true),
                PropertyFactory.iconIgnorePlacement(true),
            ),
            above,
        )
    }

    /** One kind's pin: a disc, a colored rim and its letter. */
    private fun pinBitmap(density: Float, look: PlacesPinRules.Look, night: Boolean): Bitmap {
        val px = (PIN_DP * density).toInt().coerceAtLeast(24)
        val bitmap = Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888)
        // MapLibre draws a picture at its pixels divided by its own density.
        bitmap.density = (density * 160f).toInt()
        val canvas = Canvas(bitmap)
        val middle = px / 2f
        val rimWidth = 2f * density
        val ink = Color.parseColor(if (night) NIGHT_INK else look.color)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        paint.color = Color.parseColor(if (night) NIGHT_FILL else "#FFFFFF")
        canvas.drawCircle(middle, middle, middle - rimWidth / 2f, paint)
        paint.color = ink
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = rimWidth
        canvas.drawCircle(middle, middle, middle - rimWidth, paint)
        paint.style = Paint.Style.FILL
        paint.typeface = Typeface.DEFAULT_BOLD
        paint.textAlign = Paint.Align.CENTER
        paint.textSize = (if (look.letter.length > 1) 11f else 13f) * density
        canvas.drawText(look.letter, middle, middle - (paint.ascent() + paint.descent()) / 2f, paint)
        return bitmap
    }

    /** The place whose pin is nearest the finger, or null if none is under it. */
    fun placeAt(
        map: MapLibreMap,
        screen: PointF,
        slopPx: Float,
        drawn: Map<String, PlacesIndex.Place>,
    ): PlacesIndex.Place? {
        if (drawn.isEmpty()) return null
        val box = RectF(screen.x - slopPx, screen.y - slopPx, screen.x + slopPx, screen.y + slopPx)
        return map.queryRenderedFeatures(box, DISC_LAYER)
            .mapNotNull { drawn[it.getStringProperty("k")] }
            .minByOrNull {
                val at = map.projection.toScreenLocation(LatLng(it.lat, it.lon))
                val dx = at.x - screen.x
                val dy = at.y - screen.y
                dx * dx + dy * dy
            }
    }

    /** Across, rim included. */
    private const val PIN_DP = 26f

    private const val NIGHT_FILL = "#2A1013"
    private const val NIGHT_INK = "#C2434B"
}
