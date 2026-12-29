package com.katydid.app

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import java.text.DateFormat
import java.util.Date

/**
 * Everything the offline-map UI needs to drive itself.
 *
 * Held above the panel so a download survives the panel being closed, and so
 * the map can ask "is there street detail here?" without opening it.
 */
@Stable
class OfflineMapState(
    private val store: OfflineTileStore,
    private val downloader: SaveAreaDownloader,
    private val scope: CoroutineScope,
) {
    var areas by mutableStateOf(store.areas())
        private set

    /** Bumped whenever the saved tile set changes, so the map can redraw. */
    var revision by mutableIntStateOf(0)
        private set

    var message by mutableStateOf<String?>(null)

    private val _progress = MutableStateFlow<SaveProgress?>(null)

    /** A StateFlow because the downloader reports from its IO workers. */
    val progress: StateFlow<SaveProgress?> = _progress

    private var job: Job? = null

    var saving by mutableStateOf(false)
        private set

    val totalBytes: Long get() = areas.sumOf { it.byteSize }

    /** How many of this area's tiles an overlapping save also needs. */
    fun sharedTileCount(id: Long): Int = store.sharedTileCount(id)

    fun hasStreetDetail(latitude: Double, longitude: Double): Boolean =
        store.hasStreetDetail(latitude, longitude)

    /** Tiles and estimated bytes for one offer, before anything is fetched. */
    fun estimate(latitude: Double, longitude: Double, radius: SaveRadius): Pair<Int, Long> {
        val tiles = MapTiles.planFor(latitude, longitude, radius).sumOf { it.count }
        return tiles to tiles * MapTiles.AVG_TILE_BYTES
    }

    fun save(latitude: Double, longitude: Double, radius: SaveRadius) {
        if (saving) return
        saving = true
        message = null
        _progress.value = SaveProgress(0, 0, 0)
        job = scope.launch {
            val result = try {
                downloader.save(latitude, longitude, radius) { _progress.value = it }
            } catch (stopped: OfflineSwitch.StoppedBySwitch) {
                // The master switch mid-save: say so, keep what landed.
                SaveResult.Failed(OfflineSwitch.STOPPED)
            }
            when (result) {
                is SaveResult.Saved -> {
                    areas = store.areas()
                    revision++
                    // Report the deepest zoom that actually came down whole,
                    // not the byte total. A save can land 97% of its tiles and
                    // still be useless if the missing 3% is all at z16 - the
                    // area then looks saved right up until the user zooms in
                    // to the street they saved it for. Saying "complete only
                    // to zoom 12" is the difference between a user who knows
                    // to re-run it and one who finds out while lost offline.
                    message = buildString {
                        append("Saved ")
                        append(MapTiles.formatBytes(result.area.byteSize))
                        val deepest = result.deepestComplete
                        when {
                            result.streetDetailComplete ->
                                append(" of map for offline use.")

                            deepest == null ->
                                append(
                                    ", but no zoom level came down complete. This area " +
                                        "will show an upscale of the coarse base, not real " +
                                        "streets \u2014 try again on a better connection.",
                                )

                            else ->
                                append(
                                    " \u2014 complete only to zoom $deepest, so street " +
                                        "detail is unavailable here. The map will upscale " +
                                        "rather than show real streets. Re-running the save " +
                                        "fetches only what is still missing.",
                                )
                        }
                        if (result.failed > 0) {
                            append(" ${result.failed} tile(s) were unavailable.")
                        }
                    }
                }

                is SaveResult.Failed -> message = buildString {
                    append(result.reason)
                    if (result.discarded > 0) {
                        append(
                            " Removed ${result.discarded} partly-saved tile(s) so this area " +
                                "is not reported as covered.",
                        )
                    }
                }

                SaveResult.Cancelled -> message = "Download stopped."
            }
            _progress.value = null
            saving = false
        }
        job?.let { OfflineSwitch.register(it) }
    }

    fun cancel() {
        job?.cancel()
        job = null
        _progress.value = null
        saving = false
        areas = store.areas()
        revision++
        message = "Download stopped. Tiles already saved were kept."
    }

    fun delete(id: Long) {
        if (saving) return
        scope.launch {
            store.deleteArea(id)
            areas = store.areas()
            revision++
            message = null
        }
    }
}

@Composable
fun rememberOfflineMapState(
    store: OfflineTileStore,
    scope: CoroutineScope,
): OfflineMapState {
    val context = LocalContext.current.applicationContext
    return remember(store) {
        OfflineMapState(store, SaveAreaDownloader(store) { Settings.offlineOnly(context) }, scope)
    }
}

private val PanelBackground = Color(0xF21A1A1A)
private val Accent = Color(0xFF3BA3F2)

/**
 * The offline-map sheet: pick a radius, read the real size before committing,
 * watch it download, and manage what is already saved.
 */
@Composable
fun OfflineMapPanel(
    state: OfflineMapState,
    progress: SaveProgress?,
    /**
     * Centre of the map that is SHOWING, or null when no map has reported a
     * viewport yet.
     *
     * Nullable on purpose. These used to arrive as `centre ?: 0.0`, so an
     * unknown viewport silently became the Atlantic off West Africa - the
     * panel would happily offer to save an area at (0, 0) and the estimate
     * described tiles the user had never looked at.
     */
    centerLatitude: Double?,
    centerLongitude: Double?,
    selected: SaveRadius,
    onSelect: (SaveRadius) -> Unit,
    onSave: () -> Unit,
    onCancel: () -> Unit,
    onDelete: (Long) -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    /** Whole-state downloads. Null hides the section (old-map-only hosts, tests). */
    stateMaps: StateMapsState? = null,
) {
    val haveCentre = centerLatitude != null && centerLongitude != null
    val (tiles, estimatedBytes) = remember(centerLatitude, centerLongitude, selected) {
        if (centerLatitude == null || centerLongitude == null) 0 to 0L
        else state.estimate(centerLatitude, centerLongitude, selected)
    }

    Column(
        modifier = modifier
            .widthIn(max = 340.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(PanelBackground)
            .padding(14.dp)
            .heightIn(max = 460.dp)
            .verticalScroll(rememberScrollState()),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = "Offline map",
                color = Color.White,
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = "Close",
                color = Color.White.copy(alpha = 0.6f),
                fontSize = 12.sp,
                modifier = Modifier
                    .clip(RoundedCornerShape(6.dp))
                    .clickable { onClose() }
                    .padding(horizontal = 8.dp, vertical = 4.dp),
            )
        }

        Spacer(Modifier.height(8.dp))

        // Whole-state maps have their own screen now (Map -> State maps). They
        // used to be a section at the top of this panel and the two were
        // mistaken for each other; one line points the way and nothing more.
        stateMaps?.let { _ ->
            Text(
                text = "Looking for a whole state? Use \u201cState maps\u201d under the map.",
                color = Color.White.copy(alpha = 0.6f),
                fontSize = 11.sp,
                lineHeight = 15.sp,
            )
            Spacer(Modifier.height(10.dp))
        }

        if (progress != null) {
            DownloadProgress(progress, onCancel)
        } else {
            Text(
                text = "Save this area for offline use",
                color = Color.White,
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
            )
            Spacer(Modifier.height(6.dp))
            Text(
                text = "Saves map images to your phone so Katydid never has to " +
                    "ask the internet where you are. Nothing else is downloaded.",
                color = Color.White.copy(alpha = 0.72f),
                fontSize = 11.sp,
                lineHeight = 15.sp,
            )

            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                for (radius in SaveRadius.entries) {
                    RadiusChip(
                        radius = radius,
                        selected = radius == selected,
                        onClick = { onSelect(radius) },
                        modifier = Modifier.weight(1f),
                    )
                }
            }

            Spacer(Modifier.height(10.dp))
            Text(
                text = "~${MapTiles.formatBytes(estimatedBytes)}",
                color = Accent,
                fontSize = 20.sp,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                text = "$tiles map images, about ${selected.miles.toInt()} miles around " +
                    "the middle of the map.",
                color = Color.White.copy(alpha = 0.6f),
                fontSize = 11.sp,
            )
            Spacer(Modifier.height(4.dp))
            // Said plainly rather than implying uniform street detail to the
            // edge: raster tiles quadruple per zoom, so full street detail
            // across 60 miles would be gigabytes.
            Text(
                text = "Street-level detail covers the ${MapTiles.STREET_CAP_MILES.toInt()} " +
                    "miles nearest the center; roads and towns cover the whole area.",
                color = Color.White.copy(alpha = 0.6f),
                fontSize = 11.sp,
                lineHeight = 14.sp,
            )

            if (estimatedBytes >= MapTiles.WIFI_SUGGESTION_BYTES) {
                Spacer(Modifier.height(6.dp))
                Text(
                    text = "That is a large download — Wi-Fi is a good idea.",
                    color = Tuning.AmberBanner,
                    fontSize = 11.sp,
                )
            }

            Spacer(Modifier.height(10.dp))
            PrimaryButton(
                label = if (haveCentre) "Save this area" else "Waiting for the map\u2026",
                enabled = haveCentre,
                onClick = { if (haveCentre) onSave() },
                modifier = Modifier.fillMaxWidth(),
            )
        }

        state.message?.let { msg ->
            Spacer(Modifier.height(10.dp))
            Text(
                text = msg,
                color = Color.White.copy(alpha = 0.85f),
                fontSize = 11.sp,
                lineHeight = 15.sp,
            )
        }

        Spacer(Modifier.height(14.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = "Saved areas",
                color = Color.White,
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
                modifier = Modifier.weight(1f),
            )
            if (state.areas.isNotEmpty()) {
                Text(
                    text = MapTiles.formatBytes(state.totalBytes),
                    color = Color.White.copy(alpha = 0.6f),
                    fontSize = 11.sp,
                )
            }
        }
        Spacer(Modifier.height(6.dp))

        if (state.areas.isEmpty()) {
            Text(
                text = "Nothing saved yet. Until you save an area, the map shows " +
                    "the overview that ships inside the app.",
                color = Color.White.copy(alpha = 0.55f),
                fontSize = 11.sp,
                lineHeight = 15.sp,
            )
        } else {
            for (area in state.areas) {
                SavedAreaRow(area = area, onDelete = { onDelete(area.id) }, state = state)
            }
        }
    }
}

@Composable
private fun DownloadProgress(progress: SaveProgress, onCancel: () -> Unit) {
    Column {
        Text(
            text = "Saving map images…",
            color = Color.White,
            fontSize = 13.sp,
            fontWeight = FontWeight.Medium,
        )
        Spacer(Modifier.height(8.dp))
        // Hand-drawn bar rather than a Material indicator: one fewer API to
        // track, and it matches the rest of this app's controls.
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(6.dp)
                .clip(RoundedCornerShape(3.dp))
                .background(Color.White.copy(alpha = 0.15f)),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth(progress.fraction)
                    .height(6.dp)
                    .clip(RoundedCornerShape(3.dp))
                    .background(Accent),
            )
        }
        Spacer(Modifier.height(6.dp))
        Text(
            text = "${progress.done} of ${progress.total} · " +
                MapTiles.formatBytes(progress.bytes),
            color = Color.White.copy(alpha = 0.7f),
            fontSize = 11.sp,
        )
        Spacer(Modifier.height(10.dp))
        SecondaryButton(
            label = "Stop",
            onClick = onCancel,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
private fun SavedAreaRow(area: SavedArea, onDelete: () -> Unit, state: OfflineMapState) {
    val when_ = remember(area.savedAt) {
        DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(area.savedAt))
    }
    // Deleting a saved area is not undoable without a download, and a download
    // is exactly what the user may not have. So it asks first, in place, and
    // says what will actually be removed - which is NOT the whole area when a
    // neighbouring save overlaps it.
    var confirming by remember(area.id) { mutableStateOf(false) }
    val shared = remember(area.id, state.revision) { state.sharedTileCount(area.id) }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = "${area.radius.label} area · ${MapTiles.formatBytes(area.byteSize)}",
                color = Color.White,
                fontSize = 12.sp,
            )
            Text(
                text = "${area.tileCount} map images · saved $when_",
                color = Color.White.copy(alpha = 0.55f),
                fontSize = 10.sp,
            )
        }
        Spacer(Modifier.width(8.dp))
        if (confirming) {
            Text(
                text = "Cancel",
                color = Color.White.copy(alpha = 0.75f),
                fontSize = 12.sp,
                modifier = Modifier
                    .clip(RoundedCornerShape(6.dp))
                    .clickable { confirming = false }
                    .semantics { contentDescription = "Keep this saved area" }
                    .padding(horizontal = 10.dp, vertical = 6.dp),
            )
            Spacer(Modifier.width(4.dp))
            Text(
                text = "Confirm",
                color = Tuning.RedBanner,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                modifier = Modifier
                    .clip(RoundedCornerShape(6.dp))
                    .clickable {
                        confirming = false
                        onDelete()
                    }
                    .semantics { contentDescription = "Confirm deleting this saved area" }
                    .padding(horizontal = 10.dp, vertical = 6.dp),
            )
        } else {
            Text(
                text = "Delete",
                color = Tuning.RedBanner.copy(alpha = 0.95f),
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                modifier = Modifier
                    .clip(RoundedCornerShape(6.dp))
                    .clickable { confirming = true }
                    .semantics { contentDescription = "Delete this saved area" }
                    .padding(horizontal = 10.dp, vertical = 6.dp),
            )
        }
    }
    if (confirming) {
        Text(
            text = if (shared > 0) {
                "Delete this area? ${area.tileCount - shared} map images go; " +
                    "$shared are shared with another saved area and stay."
            } else {
                "Delete this area? All ${area.tileCount} map images go. " +
                    "Getting them back needs a connection."
            },
            color = Color.White.copy(alpha = 0.7f),
            fontSize = 10.sp,
            modifier = Modifier.padding(bottom = 6.dp),
        )
    }
}

@Composable
private fun RadiusChip(
    radius: SaveRadius,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = modifier
            .clip(RoundedCornerShape(9.dp))
            .background(if (selected) Accent else Color.White.copy(alpha = 0.10f))
            .clickable { onClick() }
            .padding(vertical = 7.dp),
    ) {
        Text(
            text = radius.label,
            color = if (selected) Color(0xFF0B1116) else Color.White,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
        )
        Text(
            text = "${radius.miles.toInt()} mi",
            color = if (selected) Color(0xFF0B1116).copy(alpha = 0.75f) else Color.White.copy(alpha = 0.55f),
            fontSize = 10.sp,
        )
    }
}

@Composable
private fun PrimaryButton(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .clip(RoundedCornerShape(9.dp))
            .background(if (enabled) Accent else Accent.copy(alpha = 0.3f))
            // enabled = false also takes it out of the gesture and
            // accessibility trees, so a disabled button cannot ripple under a
            // press and then do nothing.
            .clickable(enabled = enabled) { onClick() }
            .padding(vertical = 10.dp),
    ) {
        Text(
            text = label,
            color = Color(0xFF0B1116),
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
        )
    }
}

@Composable
private fun SecondaryButton(label: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .clip(RoundedCornerShape(9.dp))
            .background(Color.White.copy(alpha = 0.12f))
            .clickable { onClick() }
            .padding(vertical = 9.dp),
    ) {
        Text(label, color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Medium)
    }
}

/**
 * The prompt shown when the user zooms to street level somewhere they have not
 * saved. This is what replaces a silent network fetch: the map keeps drawing
 * the upscaled coarse base, and asks.
 */
/** The save prompt's two forms. */
object SavePromptWording {
    const val NO_DETAIL = "No street detail saved here"
    const val TAP_TO_SAVE = "Tap to save this area"
    fun getState(name: String) = "Get the $name map"
    const val WHOLE_STATE = "The whole state, roads and towns, works with no internet"
}

@Composable
fun SaveThisAreaPrompt(
    onClick: () -> Unit,
    onDismiss: () -> Unit = {},
    /** A published state that covers this spot: the prompt offers it instead. */
    offerState: String? = null,
    modifier: Modifier = Modifier,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier
            .clip(RoundedCornerShape(16.dp))
            .background(PanelBackground)
            .padding(start = 12.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
    ) {
        Box(
            modifier = Modifier
                .size(7.dp)
                .clip(CircleShape)
                .background(Accent),
        )
        Spacer(Modifier.width(8.dp))
        // The tap target for "save this area" is the text block only, so the
        // dismiss control next to it cannot be swallowed by the row's own
        // clickable - which is what would happen if the whole Row stayed
        // tappable and the X sat inside it.
        Column(
            modifier = Modifier
                .weight(1f)
                .clickable { onClick() },
        ) {
            // Two short lines, each capped at one, so the prompt stays a
            // strip at every font scale. At 1.3x text it wrapped to five
            // lines and sat on a cluster and the location dot - the one
            // thing nothing on this map may do.
            Text(
                text = if (offerState != null) SavePromptWording.getState(offerState) else SavePromptWording.NO_DETAIL,
                color = Color.White,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
            )
            Text(
                text = if (offerState != null) SavePromptWording.WHOLE_STATE else SavePromptWording.TAP_TO_SAVE,
                color = Color.White.copy(alpha = 0.65f),
                fontSize = 10.sp,
                maxLines = 1,
                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.width(4.dp))
        Text(
            text = "\u2715",
            color = Color.White.copy(alpha = 0.7f),
            fontSize = 13.sp,
            modifier = Modifier
                .clip(CircleShape)
                .clickable { onDismiss() }
                // Finger-sized target: the glyph itself is far too small to hit
                // reliably, and a miss would save an area by accident.
                .padding(horizontal = 10.dp, vertical = 6.dp),
        )
    }
}
