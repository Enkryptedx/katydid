package com.katydid.app

import android.content.Context
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.katydid.app.design.KatydidColors
import com.katydid.app.design.KatydidGhostButton
import com.katydid.app.design.KatydidPrimaryButton
import com.katydid.app.design.SectionLabel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.URLEncoder

/**
 * The Places list: seven kinds of important place, and the ten nearest of
 * whichever the person picks.
 *
 * Everything here reads the bundled list. **No network, and nothing the person
 * looks up is written or logged** — there is no store, no preference and no
 * log line in this file, by design rather than by accident.
 *
 * The plain functions below carry every rule that can be stated without a
 * screen, so they can be tested on the JVM. Nothing in [PlacesWording] touches
 * Compose or Android.
 */
object PlacesWording {

    /** A kind of place: the group key, the plural tab label, and the singular
     *  shown when a place has no name of its own. */
    data class Kind(val group: String, val label: String, val singular: String)

    /** The seven, in the order the panel offers them. */
    val KINDS: List<Kind> = listOf(
        Kind("hospital", "Hospitals", "Hospital"),
        Kind("pharmacy", "Pharmacies", "Pharmacy"),
        Kind("fuel", "Gas stations", "Gas station"),
        Kind("supermarket", "Supermarkets", "Supermarket"),
        Kind("drinking_water", "Drinking water", "Drinking water"),
        Kind("fire_station", "Fire stations", "Fire station"),
        Kind("police", "Police", "Police station"),
    )

    fun kindFor(group: String): Kind? = KINDS.firstOrNull { it.group == group }

    /** What to show as a name. A place with none shows its kind instead, so a
     *  row is never blank: "Gas station" tells the person what they are
     *  looking at where an empty line would not. */
    fun displayName(group: String, name: String?): String {
        val trimmed = name?.trim().orEmpty()
        if (trimmed.isNotEmpty()) return trimmed
        return kindFor(group)?.singular ?: "Place"
    }

    /** "northeast", not "NE": the list is read aloud by TalkBack and spoken
     *  initials are worse than words. */
    private val WORDS = mapOf(
        "N" to "north", "NE" to "northeast", "E" to "east", "SE" to "southeast",
        "S" to "south", "SW" to "southwest", "W" to "west", "NW" to "northwest",
    )

    fun directionWord(bearingDegrees: Double): String {
        val point = compassPoint(bearingDegrees.toInt())
        return WORDS[point] ?: point
    }

    /**
     * "2.3 mi, northeast".
     *
     * Distance comes from [Units.distance], which already switches to feet
     * below 1000 ft — about 0.19 mi — so the "under 0.2 mi, show feet" rule is
     * the shared helper's rule rather than a second one invented here.
     */
    fun distanceAndDirection(
        meters: Double,
        bearingDegrees: Double,
        metric: Boolean = Units.metric,
    ): String = "${Units.distance(meters, metric)}, ${directionWord(bearingDegrees)}"

    /** The notes a card shows, in the order they are shown. Empty when none
     *  apply, which is the common case for most kinds. */
    fun cardNotes(
        group: String,
        hasEmergencyRoom: Boolean,
        isSpecialty: Boolean,
        mayBeClosed: Boolean,
    ): List<String> {
        val notes = mutableListOf<String>()
        if (group == "hospital") {
            // Said either way round, because "no mark" is a FACT about the
            // record rather than a fact about the hospital: silence would read
            // as "no emergency room", which is not what the data says.
            notes += if (hasEmergencyRoom) "Emergency room"
            else "Emergency room not listed"
            if (isSpecialty) notes += "Specialty hospital. May not take emergencies."
        }
        if (mayBeClosed) notes += "May be closed"
        return notes
    }

    /**
     * A `geo:` link for the person's own map app.
     *
     * **Carries the PLACE only — never the person's position.** A directions
     * intent that embedded a start point would hand the user's location to
     * whichever app answers, which is exactly what this app exists not to do.
     * The destination alone is enough; every map app fills in "from here"
     * itself, locally.
     */
    fun geoUri(lat: Double, lon: Double, name: String?): String {
        val coords = "%.5f,%.5f".format(java.util.Locale.US, lat, lon)
        val label = name?.trim().orEmpty()
        if (label.isEmpty()) return "geo:$coords?q=$coords"
        // URLEncoder is form-encoding: it turns a space into "+", which a map
        // app shows literally -- "Times+Pharmacy". Percent-encoding is what a
        // URI path/query label wants, so the plus signs are converted back.
        val encoded = URLEncoder.encode(label, "UTF-8").replace("+", "%20")
        return "geo:$coords?q=$coords($encoded)"
    }

    /** A choice's label, saying so when its pins are on the map. */
    fun choiceLabel(kind: Kind, onMap: Boolean): String =
        if (onMap) "${kind.label} (on the map)" else kind.label

    fun toggleLabel(onMap: Boolean): String =
        if (onMap) "Hide these from the map" else "Show these on the map"

    const val HIDE_ALL = "Hide all places from the map"

    const val SAFETY_LINE =
        "Places can be missing, moved or closed. In an emergency, call 911."
    const val FROM_MAP_CENTRE = "From the middle of the map"
    const val DAMAGED = "The places list could not be read."
    const val LOADING = "Loading places"
    const val WAITING_FOR_LOCATION = "Waiting for your location"
    const val OPENS_MAP_APP = "Opens your map app, which may use the internet."
    const val NO_MAP_APP = "No map app found"

    /** "Data from 2026-12-31", or nothing when the date is unknown. */
    fun dataDateLine(date: String?): String? =
        date?.trim()?.takeIf { it.isNotEmpty() }?.let { "Places data from $it" }

    /**
     * The one thing worth knowing before tapping a row, or null. In the list
     * and not only on the card, because somebody hurt is reading the list: the
     * nearest hospital may be a cancer center, and the emergency room is the
     * fifth one down.
     */
    fun rowNote(place: PlacesIndex.Place): String? = when {
        place.group == "hospital" && place.isSpecialty -> "Specialty hospital"
        place.group == "hospital" && place.hasEmergencyRoom -> "Emergency room"
        place.mayBeClosed -> "May be closed"
        else -> null
    }

    /** What TalkBack reads for one row. */
    fun rowDescription(
        group: String,
        name: String?,
        meters: Double,
        bearingDegrees: Double,
        metric: Boolean = Units.metric,
    ): String = "${displayName(group, name)}, " +
        distanceAndDirection(meters, bearingDegrees, metric)
}

// ---------------------------------------------------------------- screen

private const val MIN_TAP_DP = 48

/** How far the person must move before the list is searched again. */
private const val RESEARCH_METRES = 50.0

/** One view at a time: the list replaces the choices, the card replaces the list. */
private enum class PlacesView { CHOICES, LIST, CARD }

/**
 * The Places list: seven kinds, then the ten nearest of the one picked.
 *
 * [lat]/[lon] may be null while the first fix is still coming, and the panel
 * says "Waiting for your location" rather than guessing at a position.
 * [fromPhone] false means the position is the map's middle, and the panel says
 * that too instead of implying a fix it does not have.
 */
@Composable
fun PlacesPanel(
    lat: Double?,
    lon: Double?,
    fromPhone: Boolean,
    onShowOnMap: (PlacesIndex.Place) -> Unit,
    onDirections: (PlacesIndex.Place) -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    /** Shown on the card, for "No map app found". Null shows nothing. */
    notice: String? = null,
    /** Opens on this place's card, for a tapped pin. Null opens the choices. */
    start: PlacesIndex.Place? = null,
    /** The kinds with pins on the map right now. */
    shownKinds: Set<String> = emptySet(),
    /**
     * Switches one kind's pins, with the places the list is showing, nearest
     * first. Null means this map cannot draw them.
     */
    onToggleKind: ((String, List<PlacesIndex.Place>) -> Unit)? = null,
    onHideAll: () -> Unit = {},
) {
    val context = LocalContext.current
    var ready by remember { mutableStateOf(false) }
    var damaged by remember { mutableStateOf(false) }
    var dataDate by remember { mutableStateOf<String?>(null) }
    // Keyed on [start], so tapping a second pin while a card is open shows the
    // second place.
    var view by remember(start) { mutableStateOf(if (start == null) PlacesView.CHOICES else PlacesView.CARD) }
    var chosen by remember(start) { mutableStateOf(start?.group) }
    var selected by remember(start) { mutableStateOf(start) }

    // The last answer stays on screen while a new one is being found, so the
    // list does not blink empty every time the person takes a step.
    var hits by remember { mutableStateOf<List<PlacesIndex.Near>>(emptyList()) }
    var searching by remember { mutableStateOf(false) }
    var searchedLat by remember { mutableStateOf<Double?>(null) }
    var searchedLon by remember { mutableStateOf<Double?>(null) }
    var searchedGroup by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(Unit) {
        withContext(Dispatchers.IO) {
            PlacesIndex.ensureLoaded(context)
            dataDate = readDataDate(context)
        }
        damaged = PlacesIndex.isDamaged || PlacesIndex.size == 0
        ready = true
    }

    // WHY THIS IS NOT DONE WHILE DRAWING. nearest() scans a whole group --
    // ~129k rows for fuel -- and running it inside composition blocks the frame
    // and runs again on every recomposition. It moves to Dispatchers.IO, and
    // repeats only when the KIND changes or the person has moved more than
    // RESEARCH_METRES, so walking down a street does not re-scan continuously.
    LaunchedEffect(ready, damaged, chosen, lat, lon) {
        val group = chosen
        if (!ready || damaged || group == null || lat == null || lon == null) return@LaunchedEffect
        val movedFar = searchedLat == null || searchedLon == null ||
            PlacesIndex.metresBetween(searchedLat!!, searchedLon!!, lat, lon) > RESEARCH_METRES
        if (group == searchedGroup && !movedFar) return@LaunchedEffect
        searching = true
        val found = withContext(Dispatchers.IO) {
            PlacesIndex.nearest(group, lat, lon, limit = 10)
        }
        hits = found
        searchedLat = lat
        searchedLon = lon
        searchedGroup = group
        searching = false
    }

    // Card goes back to the list, list back to the choices, choices close.
    // A card opened from its pin on the map goes back to the map.
    fun goBack() {
        when (view) {
            PlacesView.CARD -> if (start != null && selected == start) {
                onClose()
            } else {
                selected = null
                view = PlacesView.LIST
            }
            PlacesView.LIST -> { chosen = null; view = PlacesView.CHOICES }
            PlacesView.CHOICES -> onClose()
        }
    }
    BackHandler(enabled = true) { goBack() }

    // Each view starts at its own top, not wherever the last one was scrolled.
    val scroll = remember(view, chosen, selected) { ScrollState(0) }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(KatydidColors.CardSurface, RoundedCornerShape(18.dp))
            .border(1.dp, KatydidColors.CardBorder, RoundedCornerShape(18.dp))
            .padding(16.dp)
            .verticalScroll(scroll),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        val kind = chosen?.let { PlacesWording.kindFor(it) }
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (view == PlacesView.CHOICES) {
                SectionLabel("Places", modifier = Modifier.weight(1f))
                KatydidGhostButton(
                    label = "Close",
                    fillWidth = false,
                    onClick = onClose,
                    modifier = Modifier.semantics { contentDescription = "Close places" },
                )
            } else {
                KatydidGhostButton(
                    label = "Back",
                    fillWidth = false,
                    onClick = { goBack() },
                    modifier = Modifier.semantics { contentDescription = "Back" },
                )
                SectionLabel(
                    kind?.label ?: "Places",
                    modifier = Modifier.weight(1f).padding(start = 10.dp),
                )
            }
        }

        if (!fromPhone && view != PlacesView.CARD) PanelNote(PlacesWording.FROM_MAP_CENTRE)

        when {
            !ready -> PanelNote(PlacesWording.LOADING)
            damaged -> PanelNote(PlacesWording.DAMAGED)
            lat == null || lon == null -> PanelNote(PlacesWording.WAITING_FOR_LOCATION)

            view == PlacesView.CHOICES -> {
                for (k in PlacesWording.KINDS) {
                    Box(
                        contentAlignment = Alignment.CenterStart,
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = MIN_TAP_DP.dp)
                            .background(KatydidColors.BackgroundBase, RoundedCornerShape(12.dp))
                            .clickable {
                                // A different kind must not show the last
                                // kind's places under its own heading while
                                // the new search runs.
                                if (k.group != searchedGroup) {
                                    hits = emptyList()
                                    searchedGroup = null
                                    searching = true
                                }
                                chosen = k.group
                                selected = null
                                view = PlacesView.LIST
                            }
                            .padding(horizontal = 14.dp, vertical = 12.dp)
                            .semantics { contentDescription = PlacesWording.choiceLabel(k, k.group in shownKinds) },
                    ) {
                        PanelText(PlacesWording.choiceLabel(k, k.group in shownKinds), weight = FontWeight.SemiBold)
                    }
                }
                if (shownKinds.isNotEmpty()) {
                    KatydidGhostButton(label = PlacesWording.HIDE_ALL, onClick = onHideAll)
                }
            }

            view == PlacesView.LIST -> {
                val group = chosen
                if (onToggleKind != null && group != null) {
                    KatydidGhostButton(
                        label = PlacesWording.toggleLabel(group in shownKinds),
                        onClick = { onToggleKind(group, hits.map { it.place }) },
                    )
                }
                if (hits.isEmpty()) {
                    PanelNote(if (searching) PlacesWording.LOADING else "Nothing of this kind nearby.")
                }
                for (hit in hits) {
                    PlaceRow(hit) { selected = hit.place; view = PlacesView.CARD }
                }
                PanelNote(PlacesWording.SAFETY_LINE)
                PlacesWording.dataDateLine(dataDate)?.let { PanelNote(it) }
            }

            view == PlacesView.CARD -> {
                val place = selected
                if (place == null) {
                    view = PlacesView.LIST
                } else {
                    PlaceCard(
                        place = place,
                        fromLat = lat,
                        fromLon = lon,
                        onShowOnMap = { onShowOnMap(place) },
                        onDirections = { onDirections(place) },
                    )
                    notice?.let { PanelText(it, weight = FontWeight.SemiBold) }
                    PanelNote(PlacesWording.SAFETY_LINE)
                }
            }
        }
    }
}

/** One row: name, then distance and direction. */
@Composable
private fun PlaceRow(hit: PlacesIndex.Near, onClick: () -> Unit) {
    val name = PlacesWording.displayName(hit.place.group, hit.place.name)
    val line = PlacesWording.distanceAndDirection(hit.metres, hit.bearingDegrees)
    val note = PlacesWording.rowNote(hit.place)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = MIN_TAP_DP.dp)
            .clickable { onClick() }
            .padding(vertical = 10.dp, horizontal = 4.dp)
            .clearAndSetSemantics {
                contentDescription = listOfNotNull(
                    PlacesWording.rowDescription(
                        hit.place.group, hit.place.name, hit.metres, hit.bearingDegrees,
                    ),
                    note,
                ).joinToString(", ")
            },
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        PanelText(name, weight = FontWeight.SemiBold)
        PanelText(line, colour = KatydidColors.TextMuted, size = 13)
        note?.let { PanelText(it, colour = KatydidColors.TextPrimary, size = 13) }
    }
}

/** The card for one place. */
@Composable
private fun PlaceCard(
    place: PlacesIndex.Place,
    fromLat: Double,
    fromLon: Double,
    onShowOnMap: () -> Unit,
    onDirections: () -> Unit,
) {
    val kind = PlacesWording.kindFor(place.group)?.singular.orEmpty()
    val meters = PlacesIndex.metresBetween(fromLat, fromLon, place.lat, place.lon)
    val bearing = PlacesIndex.bearing(fromLat, fromLon, place.lat, place.lon)
    val notes = PlacesWording.cardNotes(
        place.group, place.hasEmergencyRoom, place.isSpecialty, place.mayBeClosed,
    )
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(KatydidColors.BackgroundBase, RoundedCornerShape(16.dp))
            .border(1.dp, KatydidColors.CardBorder, RoundedCornerShape(16.dp))
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        PanelText(
            PlacesWording.displayName(place.group, place.name),
            weight = FontWeight.Bold,
            size = 17,
        )
        PanelText(kind, colour = KatydidColors.TextMuted, size = 13)
        PanelText(
            PlacesWording.distanceAndDirection(meters, bearing),
            size = 14,
        )
        for (note in notes) {
            PanelText(note, colour = KatydidColors.TextMuted, size = 13)
        }
        KatydidPrimaryButton(label = "Show on map", onClick = onShowOnMap)
        KatydidGhostButton(label = "Get directions", onClick = onDirections)
        PanelNote(PlacesWording.OPENS_MAP_APP)
    }
}

@Composable
private fun PanelNote(text: String) {
    PanelText(text, colour = KatydidColors.TextDimmer, size = 12)
}

/**
 * Text that wraps instead of clipping.
 *
 * No `maxLines` and no ellipsis: at a large font scale these strings must grow
 * downwards, and a truncated safety line is worse than a tall one.
 */
@Composable
private fun PanelText(
    text: String,
    colour: androidx.compose.ui.graphics.Color = KatydidColors.TextPrimary,
    size: Int = 15,
    weight: FontWeight = FontWeight.Normal,
) {
    androidx.compose.material3.Text(
        text = text,
        color = colour,
        fontSize = size.sp,
        lineHeight = (size * 1.3f).sp,
        fontWeight = weight,
        textAlign = TextAlign.Start,
        modifier = Modifier.fillMaxWidth(),
    )
}

/** The bundled list's data date, or null when it cannot be read. */
private fun readDataDate(context: Context): String? = try {
    context.applicationContext.assets.open("places-us.meta.json").use { stream ->
        val text = stream.readBytes().decodeToString()
        Regex("\"dataDate\"\\s*:\\s*\"([^\"]+)\"").find(text)?.groupValues?.get(1)
    }
} catch (t: Throwable) {
    null
}
