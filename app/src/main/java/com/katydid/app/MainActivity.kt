package com.katydid.app

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationManager
import android.app.Activity
import android.os.Bundle
import android.os.SystemClock
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.Canvas
import android.graphics.ColorMatrix as AndroidColorMatrix
import android.graphics.ColorMatrixColorFilter
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SmallFloatingActionButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.zIndex
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.osmdroid.config.Configuration
import org.osmdroid.tileprovider.BitmapPool
import org.osmdroid.events.DelayedMapListener
import org.osmdroid.events.MapListener
import org.osmdroid.events.ScrollEvent
import org.osmdroid.events.ZoomEvent
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.CustomZoomButtonsController
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.mylocation.GpsMyLocationProvider
import java.io.File
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.pow
import kotlin.math.roundToInt
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import com.katydid.app.design.ChipTone
import com.katydid.app.design.CountChip
import com.katydid.app.design.Inter
import com.katydid.app.design.KatydidBottomNav
import com.katydid.app.design.KatydidColors
import com.katydid.app.design.KatydidGhostButton
import com.katydid.app.design.KatydidPrimaryButton
import com.katydid.app.design.KatydidNightMode
import com.katydid.app.design.KatydidStatusBar
import com.katydid.app.design.LegendEntry
import com.katydid.app.design.LocalNightMode
import com.katydid.app.design.NightPalette
import com.katydid.app.design.nightVision
import com.katydid.app.design.ScreenTitle
import com.katydid.app.design.StatusChipSpec
import com.katydid.app.design.Verdict
import com.katydid.app.design.VerdictBand
import com.katydid.app.design.katydidNavItems

/**
 * Katydid V1 — offline map tiles.
 *
 * Proximity banner on top, full-screen OpenStreetMap below with the user's
 * position as a blue dot, nearby surveillance cameras as tappable coloured
 * dots, per-type filters, a count of what is in view, a locate-me button and
 * the required OSM attribution.
 *
 * **The user's location never leaves the device.** There is no per-location
 * query anywhere in this app. Camera positions come from a static dataset
 * downloaded from one fixed URL that is byte-identical for every user, cached
 * in app-private storage, and matched entirely on-device. The filters, the
 * popup distance and the in-view count are all computed locally against that
 * cached file.
 *
 * **The map no longer fetches tiles either.** Background imagery is served from
 * a coarse base bundled in the APK plus whatever areas the user explicitly
 * saved; the tile provider is built with no downloader module, so panning and
 * zooming cannot reach the network. See [MapTiles] and [OfflineTiles]. The one
 * tile download path is [SaveAreaDownloader], reachable only from the "Save
 * this area" button.
 *
 * Foreground location only — no ACCESS_BACKGROUND_LOCATION.
 */
class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        configureOsmdroid(applicationContext)
        darkSystemBars()
        setContent {
            MaterialTheme {
                // Night mode wraps the WHOLE app, not one screen. See
                // KatydidNightModeHost.
                KatydidNightModeHost {
                    KatydidScreen()
                }
            }
        }
    }

    /**
     * Dark system bars with light icons, on every screen.
     *
     * The bars are the platform's, not Compose's, so no colour set inside the
     * composition can reach them. Theme.Katydid sets them dark for the first
     * frame; this re-asserts the ICON side, which is the half the platform will
     * not restore if anything else touches the window later.
     *
     * One call covers the whole app because Katydid is a single Activity -
     * Scan, Map, Following, Locate and Identify are all composables inside this
     * window, not separate Activities with their own themes. If a second
     * Activity is ever added it needs android:theme="@style/Theme.Katydid" and
     * this call, or it will come up with white bars again.
     *
     * `isAppearanceLight*Bars = false` means LIGHT icons on a dark bar. The name
     * describes the BAR, not the icons, and reading it the other way round is
     * how this gets "fixed" into white bars a second time.
     *
     * WindowInsetsControllerCompat rather than the raw window flags so the
     * API 26 / 27 / 30 differences are the library's problem: light navigation
     * bar icons only exist from API 27 and minSdk here is 26, where the call is
     * a documented no-op instead of a crash.
     */
    private fun darkSystemBars() {
        WindowCompat.getInsetsController(window, window.decorView).apply {
            isAppearanceLightStatusBars = false
            isAppearanceLightNavigationBars = false
        }
    }

    /**
     * osmdroid needs a user agent and a writable cache dir. We point both the
     * base path and the tile cache at app-private storage so no external
     * storage permission is ever required.
     */
    private fun configureOsmdroid(context: Context) {
        val base = File(context.cacheDir, "osmdroid")
        val tiles = File(base, "tiles")
        base.mkdirs()
        tiles.mkdirs()
        Configuration.getInstance().apply {
            load(context, context.getSharedPreferences("osmdroid", Context.MODE_PRIVATE))
            userAgentValue = context.packageName
            osmdroidBasePath = base
            osmdroidTileCache = tiles
        }
    }
}

/**
 * The current map viewport, as plain numbers.
 *
 * A value type rather than osmdroid's `BoundingBox` so Compose can compare two
 * viewports: returning to bounds already scanned then costs nothing instead of
 * re-scanning the dataset.
 */
/**
 * Where a map is looking, shared across the two renderers.
 *
 * Switching maps used to restart the incoming one at its own default - the
 * whole United States for MapLibre, the osmdroid default otherwise - so the
 * user lost their place every time they flipped the test switch. Both maps
 * now report this on idle and both consume it on open.
 */
internal data class MapCameraPosition(
    val latitude: Double,
    val longitude: Double,
    val zoom: Double,
)

internal data class MapBounds(
    val south: Double,
    val north: Double,
    val west: Double,
    val east: Double,
    /** Needed because whether pins are drawn at all is a function of zoom. */
    val zoom: Double,
    /**
     * The real screen when the map is turned, or null when north-up (the
     * box IS the screen then). With it, "in view" means inside the rotated
     * rectangle, not inside the box drawn around it. See [ViewQuad].
     */
    val quad: ViewQuad? = null,
)

/**
 * Lets the Compose zoom buttons drive the map without hoisting the whole
 * [MapView] out of [OsmMap].
 *
 * The map composable fills these in once it exists; the buttons are inert
 * until it does.
 */
@Stable
internal class MapZoomControls {
    internal var zoomIn: (() -> Unit)? = null
    internal var zoomOut: (() -> Unit)? = null

    /**
     * Stop following and go to a place: latitude, longitude. Inert until a
     * map exists, like the zoom pair above.
     */
    internal var moveTo: ((Double, Double) -> Unit)? = null

    /** Stop following and show all of these points: latitude to longitude. */
    internal var fit: ((List<Pair<Double, Double>>) -> Unit)? = null
}

/**
 * The three top-level areas.
 *
 * Was a `showNearby` boolean until Stage A needed a third. An enum rather than
 * a second flag because two booleans describing one selection can represent
 * states that do not exist, and somebody eventually writes the code that gets
 * there.
 */
internal enum class MainView { MAP, NEARBY, FOLLOWING, STATE_MAPS, SETTINGS }

/**
 * Where system Back lands from Following: the tab the user came from, never
 * Following itself (a stale value would trap them), falling back to the Map.
 * Pure, so the rule is tested.
 */
internal fun backTargetFrom(lastTab: MainView): MainView =
    if (lastTab == MainView.FOLLOWING || lastTab == MainView.STATE_MAPS || lastTab == MainView.SETTINGS) MainView.MAP else lastTab

/**
 * The darkening filter applied to the old map's tiles at night.
 *
 * Kept as a lazily-built singleton because a `ColorMatrixColorFilter` is an
 * immutable native object: rebuilding one per recomposition would allocate on
 * every frame of a pan for a value that never changes.
 *
 * ## It used to be a multiply, and that was the bug
 *
 * vc68 multiplied every channel by 0.42. A multiply can only darken
 * proportionally, so paper-white land (0.95) came out at 0.40 - still
 * mid-bright - and the night filter then collapsed that to luminance and
 * emitted it as RED. Mid-bright red across the biggest area on the screen is
 * exactly the glare night mode exists to remove, and it drowned the warning
 * band. This map is also still the DEFAULT, so it was the one that mattered
 * most.
 *
 * It is now an INVERSION, like the new map's raster: see [OldMapTiles], which
 * holds the constants and the arithmetic so the result can be measured after
 * BOTH this filter and the app's night filter rather than after this one alone.
 * Measuring after this one alone is precisely how a "dark" tile value became a
 * bright red screen.
 */
private object NightTiles {

    /**
     * The inverting remap, built from [OldMapTiles].
     *
     * Android's `ColorMatrix` multiplies 0..255 values and adds the fifth
     * column as-is, which is why the offset is scaled and the slope is not.
     * Getting that wrong gives a filter that looks plausible and is off by a
     * factor of 255.
     */
    val DARKEN: ColorMatrixColorFilter by lazy {
        val s = OldMapTiles.SCALE
        val o = OldMapTiles.offset255()
        ColorMatrixColorFilter(
            AndroidColorMatrix(
                floatArrayOf(
                    s, 0f, 0f, 0f, o,
                    0f, s, 0f, 0f, o,
                    0f, 0f, s, 0f, o,
                    0f, 0f, 0f, 1f, 0f,
                ),
            ),
        )
    }
}

/**
 * Owns night mode for the whole app: reads it, remembers it, applies it.
 *
 * ## Why it is here and not in a screen
 *
 * Night mode shipped as a `stealth` boolean inside [KatydidScreen], passed to
 * exactly one screen. That is the whole bug: Scan went red, Map and Following
 * stayed bright, and nothing in the type system or the layout said they should
 * not. A per-screen opt-in to "do not emit light" fails the moment a screen is
 * added by someone who has not read this file.
 *
 * So the filter is applied ONCE, here, around everything. Every screen that
 * exists is covered, and so is every screen added later, with no work and no
 * chance of being forgotten. The cost is one offscreen layer while night mode
 * is on and literally nothing while it is off - [Modifier.nightVision] returns
 * its receiver unchanged when disabled.
 *
 * ## The first frame
 *
 * [NightModeStore.isEnabled] is read synchronously in the first composition,
 * before anything is drawn, so a user who left night mode on gets a red first
 * frame rather than a bright one that corrects itself. The black background
 * underneath is the other half of that: the layer this filter composites into
 * must not have white behind it, or the gap between the window opening and the
 * first composed frame is a white flash on a dark-adapted eye.
 *
 * ## Why the filter is NOT applied here any more
 *
 * It was, and on the new map that produced a BLACK SCREEN.
 *
 * MapLibre's `MapView` is a `SurfaceView`. A SurfaceView does not draw its
 * content into the view hierarchy at all: the content lives on a separate
 * surface composited BELOW the window, and the view's job in the hierarchy is
 * to punch a transparent hole through the window so that surface shows. The
 * hole is punched by clearing the view's bounds on the canvas it is given.
 *
 * Inside a `saveLayer` the canvas it is given is the LAYER. So the hole got
 * punched through the layer, the layer was then composited back over this
 * composable's own black background, and the black background is what filled
 * the hole. The map was still rendering perfectly, on a surface nobody could
 * see.
 *
 * So the filter now goes on each subtree that is NOT the MapLibre surface -
 * see [nightVisionOverlay] and its call sites. That keeps every pixel the app
 * itself draws filtered, including the buttons, pills, panels and cards that
 * sit ON TOP of the map, while the map supplies its own darkness through a
 * dark red style. osmdroid is still filtered: it draws into the ordinary
 * canvas, so it has no hole to punch and nothing to lose.
 *
 * The black background stays. Without a `saveLayer` over it the hole punch
 * reaches the window as intended, and it is still what stops a cold start
 * flashing white.
 */
@Composable
fun KatydidNightModeHost(content: @Composable () -> Unit) {
    val context = LocalContext.current
    // rememberSaveable so a configuration change does not re-read the disk, and
    // so the mode cannot blink on rotation.
    var enabled by rememberSaveable { mutableStateOf(NightModeStore.isEnabled(context)) }
    // Keyed on the value: a fresh lambda every recomposition would make the
    // ambient value unequal to itself and invalidate every reader each frame.
    val state = remember(enabled) {
        KatydidNightMode(
            enabled = enabled,
            toggle = {
                val next = !enabled
                enabled = next
                NightModeStore.setEnabled(context, next)
            },
        )
    }
    CompositionLocalProvider(LocalNightMode provides state) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black),
        ) {
            content()
        }
    }
}

/**
 * Draws this subtree through the night filter, for everything that is not the
 * MapLibre surface.
 *
 * One named modifier rather than [nightVision] called directly at each site, so
 * that the reason is attached to every use of it: the filter is applied per
 * subtree ONLY because a `SurfaceView` cannot survive being inside a
 * `saveLayer` - see [KatydidNightModeHost]. Anything that is not that surface
 * should be wrapped, and [NightFilterTest] enumerates the call sites so a new
 * screen added outside one of them is a test failure rather than a bright
 * rectangle somebody notices in the dark.
 */
fun Modifier.nightVisionOverlay(night: Boolean): Modifier = this.nightVision(night)

/**
 * The night filter for content drawn in a DIALOG WINDOW.
 *
 * A dialog is its own window, outside the subtree [nightVisionOverlay]
 * wraps, so the root filter never reaches it and a pop-up at night came up
 * bright. This is the one other place the filter is applied, and only for
 * content that is not inside the main window; a screen must still never
 * filter itself (see NightFilterTest).
 */
fun Modifier.nightVisionDialog(night: Boolean): Modifier = this.nightVisionOverlay(night)

@Composable
fun KatydidScreen() {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current.density

    // Whether the "How this works" row is expanded. Session state only: it
    // starts collapsed on every launch and is not written anywhere. The one
    // thing the app does persist is the night-mode flag - see NightModeStore,
    // which is the whole of its on-disk settings. The row is one tap from the
    // top of the Nearby screen for anyone who wants it.
    var disclaimerExpanded by remember { mutableStateOf(false) }

    var locationGranted by remember { mutableStateOf(hasLocationPermission(context)) }
    var providerEnabled by remember { mutableStateOf(hasLocationProvider(context)) }

    /** Latest fix. Stays in this process: never serialised, never transmitted. */
    var userLocation by remember { mutableStateOf<Location?>(null) }

    // Bumped to ask the map for a fresh fix + re-centre.
    var locateRequest by remember { mutableIntStateOf(0) }

    /**
     * One line of map state the user needs to see: a source that failed to
     * load, or a locate tap that has nothing to centre on yet.
     *
     * A failed source renders an EMPTY map, which is visually identical to
     * "there are no cameras here" - the most dangerous thing this app can
     * show. It must say so out loud.
     *
     * Declared HERE, above the shared-location effect that clears it, because
     * Kotlin resolves locals in declaration order and the effect runs earlier
     * in this function than the map-switch state does.
     */
    var mapNotice by remember { mutableStateOf<String?>(null) }

    // Tapping the compass changed the saved setting with nothing said about
    // it. A short note appears instead, and clears itself.
    var compassNote by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(compassNote) {
        if (compassNote != null) {
            delay(2_500)
            compassNote = null
        }
    }


    /**
     * The last radio match that was allowed to alert, and when it fired.
     *
     * A police car sat beside the owner at a light with the Map open and
     * nothing showed. The detection worked - matched, flagged, buzzed - but
     * the buzz was the entire output, and the Map is the screen you look at
     * while driving. These two hold what the banner needs.
     */
    /**
     * Every radio match currently under warning, keyed by device.
     *
     * A map, not one slot. One slot meant the second alert overwrote the
     * first, so a tile tracker arriving after a body camera replaced it
     * outright - the more serious warning evicted by the less serious one,
     * with nothing on screen to say it had happened.
     */
    val radioAlerts = remember { mutableStateMapOf<String, DetectedDevice>() }

    /**
     * The device the Map's banner pointed at, handed to Scan so it opens THAT
     * row rather than just the list.
     */
    var scanFocusKey by remember { mutableStateOf<String?>(null) }

    // Location is owned HERE, above both maps, and neither map owns it.
    //
    // In 2A the only thing feeding `userLocation` was OsmMap's
    // LocationDotOverlay. Switching on the new map took the old map out of
    // composition, the fixes stopped arriving, and `userLocation` silently
    // froze - so the alert banner kept publishing a verdict computed from a
    // stale position, and Following and Locate inherited the same frozen
    // point. A stale position presented as current is the "never falsely
    // reassure" rule broken by plumbing instead of by logic.
    // Following is the one feature that legitimately needs a position while
    // the app is in the background. Everything else stops at ON_STOP.
    var followingActive by remember { mutableStateOf(false) }
    val sharedLocation = rememberSharedUserLocation(
        granted = locationGranted,
        requestKey = locateRequest,
        keepAliveInBackground = followingActive,
    )
    LaunchedEffect(sharedLocation.value) {
        val fix = sharedLocation.value
        if (LocationPolicy.isBetter(fix, userLocation)) userLocation = fix
        // A fix arriving answers "Waiting for GPS", so the notice clears
        // itself rather than sitting there after the problem is solved.
        if (fix != null && mapNotice != null && mapNotice!!.startsWith("Waiting")) {
            mapNotice = null
        }
    }

    val dataset = remember { CameraDatasetRepository(context.applicationContext) }

    // Offline map imagery. The store is app-private; the state holds the
    // saved-areas list and the one download path, which only a tap can start.
    val tileStore = remember { OfflineTileStore(context.applicationContext) }
    val offline = rememberOfflineMapState(tileStore, scope)

    /**
     * Whether Katydid closed by itself since the last open, from our own crash
     * record or the platform's exit reasons. Shown once on Scan, then marked
     * seen. Nothing about it leaves the phone.
     */
    val (unexpectedClose, dismissUnexpectedClose) = rememberUnexpectedClose()

    /**
     * Downloaded whole-state maps (PMTiles). Separate from the saved areas:
     * those are raster tiles the old map fetched; these are vector archives
     * verified against fingerprints in the APK, drawn only by the new map.
     */
    val stateMaps = rememberStateMaps()
    val saveProgress by offline.progress.collectAsState()
    var offlineOpen by remember { mutableStateOf(false) }
    var saveRadius by remember { mutableStateOf(SaveRadius.DEFAULT) }

    // Local match results, recomputed off the main thread.
    var nearestMeters by remember { mutableStateOf<Double?>(null) }
    var matchedIndex by remember { mutableStateOf<CameraIndex?>(null) }
    var lastMatchLat by remember { mutableStateOf(Double.NaN) }
    var lastMatchLon by remember { mutableStateOf(Double.NaN) }

    // Map view state: what is drawn, how many are in view, what is tapped.
    // The last rectangle ANY map reported, plus which map reported it.
    //
    // Staleness across a map switch is DERIVED from the tag rather than
    // cleared by an effect. Clearing in a LaunchedEffect keyed on the switch
    // was a race: MapLibre publishes once at construction, and nothing orders
    // that first report against the effect, so on launch or on a switch the
    // clear could land afterwards and wipe the viewport the incoming map had
    // just correctly reported - leaving the pill blank until the user panned.
    var rawBounds by remember { mutableStateOf<MapBounds?>(null) }
    var boundsSource by remember { mutableStateOf<MapSource?>(null) }
    var clusters by remember { mutableStateOf<List<CameraCluster>>(emptyList()) }
    /**
     * Whether the user has dismissed the "no street detail saved here" hint.
     *
     * Session-scoped on purpose: it is advice about the area currently in view,
     * so it should come back for a genuinely new session rather than being
     * suppressed forever by one tap.
     */
    var saveHintDismissed by remember { mutableStateOf(false) }

    // The one offer a brand new install makes; see FirstRunOffer.
    var firstRunOffer by remember { mutableStateOf<StateMapEntry?>(null) }
    var firstRunMetered by remember { mutableStateOf(false) }

    var inViewCount by remember { mutableStateOf<Int?>(null) }

    /**
     * Bumped by the memory guard to throw the old map away and rebuild it.
     * Keyed into OsmMap so a new MapView (and a new, empty tile cache)
     * replaces the one holding the memory.
     */
    var mapRelease by remember { mutableIntStateOf(0) }

    /**
     * How many marks the showing map actually drew for those cameras - the
     * clusters and lone pins a person can see. Null until a map reports it.
     */
    var dotsInView by remember { mutableStateOf<Int?>(null) }
    // Per-kind in-view counts, so the filter panel can say "0 in view" for a
    // kind the user's area simply does not have.
    var inViewPerKind by remember { mutableStateOf<Map<CameraKind, Int>>(emptyMap()) }
    var selectedCamera by remember { mutableStateOf<CameraSelection?>(null) }
    val zoomControls = remember { MapZoomControls() }

    // All four kinds visible until the user says otherwise.
    var enabledKinds by remember { mutableStateOf(CameraKind.entries.toSet()) }

    /**
     * Signature families currently switched on.
     *
     * Starts from [SignatureCategory.DEFAULT_ENABLED] rather than "everything",
     * so a family Katydid cannot honestly detect - the Bluetooth-Classic card
     * skimmers - starts off instead of presenting a detector that can only ever
     * stay silent.
     */
    var enabledCategories by remember {
        mutableStateOf(SignatureCategory.DEFAULT_ENABLED)
    }
    var filtersOpen by remember { mutableStateOf(false) }

    // The Places panel, and the one thing it can fail at: no app on the phone
    // answers a geo: link. Neither is saved - see PlacesPanel.
    var placesOpen by remember { mutableStateOf(false) }
    var placesNotice by remember { mutableStateOf<String?>(null) }
    // The pins, and the place whose pin was tapped so its card opens first.
    val placesOnMap = remember { PlacesOnMap() }
    var placesStart by remember { mutableStateOf<PlacesIndex.Place?>(null) }

    // Which of the three areas is showing, and a counter bumped on each
    // radio-permission result so availability is re-read after a grant.
    var view by remember { mutableStateOf(MainView.MAP) }
    var radioPermissionTick by remember { mutableIntStateOf(0) }

    // The tab the user was on before Following, so system Back from any
    // Following screen - including the locked one and the password setup -
    // goes back there instead of closing the app. Following itself is never
    // the target: see backTargetFrom.
    var lastTab by remember { mutableStateOf(MainView.MAP) }
    LaunchedEffect(view) {
        if (view != MainView.FOLLOWING && view != MainView.STATE_MAPS && view != MainView.SETTINGS) lastTab = view
    }

    // Night mode, read from the ambient state that KatydidNightModeHost owns.
    //
    // It used to be a `var stealth` declared right here, which is exactly why
    // only Scan went red: a local of this composable could be handed to the one
    // screen somebody remembered to pass it to, and Map and Following were
    // never given it. It is now ambient, persisted, and applied at the root.
    val nightMode = LocalNightMode.current
    val stealth = nightMode.enabled

    // The map style is a setting now - "Map style: New / Old", new by
    // default, remembered across restarts and updates. Downloaded states
    // only draw on the new map, so it has to be the normal one.
    //
    // mapFellBack is the one session-only piece: when the new map fails to
    // load or the memory guard fires, the OLD map is shown for the rest of
    // this session and the Map says so; the setting itself is not changed,
    // so the next launch tries the new map again.
    val settings = rememberSettings()
    var mapFellBack by remember { mutableStateOf<String?>(null) }

    // FOLLOWING, owned here and saved across configuration changes, so a tab
    // switch or the screen going off and on changes nothing: the map comes
    // back doing what it was doing. Two booleans, see DriveCamera.Follow.
    var followOn by rememberSaveable { mutableStateOf(true) }
    var followDragged by rememberSaveable { mutableStateOf(false) }
    val follow = DriveCamera.Follow(following = followOn, userDragged = followDragged)
    val setFollow: (DriveCamera.Follow) -> Unit = { followOn = it.following; followDragged = it.userDragged }
    // The heading the new map shows now; drives the compass button.
    var mapHeading by remember { mutableStateOf(0.0) }

    // Which state the user is in, for the State maps list. Read from the
    // outlines in the APK - never asked of anything.
    val suggestedState = remember(userLocation) {
        userLocation?.let { StateOutlines.load(context)?.stateAt(it.latitude, it.longitude) }
    }
    val newMapEnabled = settings.mapStyleNew && mapFellBack == null
    LaunchedEffect(settings.metric) { Units.metric = settings.metric }

    // Shared between the two maps so flipping the switch keeps the place and
    // the zoom, in both directions.
    var sharedCamera by remember { mutableStateOf<MapCameraPosition?>(null) }

    // The viewport, but only if the map currently on screen is the one that
    // reported it.
    //
    // Derived, not cleared. An effect keyed on the switch could not be
    // ordered against MapLibre's publish-at-construction, so it could wipe
    // the incoming map's first and only report and leave the pill blank until
    // the user panned. Reading the tag has no such window: the instant the
    // switch flips, the other map's rectangle simply stops being current.
    val currentMapSource = if (newMapEnabled) MapSource.LIBRE else MapSource.OSM
    val bounds: MapBounds? =
        if (boundsSource == currentMapSource) rawBounds else null

    // The device the user is hunting for with the hot/cold meter, or null when
    // the Locate view is closed. Session state in composition only - like
    // everything else the radio side touches, it is never written anywhere.
    var locateTarget by remember { mutableStateOf<LocateTarget?>(null) }

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions(),
    ) { grants ->
        locationGranted = grants[Manifest.permission.ACCESS_FINE_LOCATION] == true ||
            grants[Manifest.permission.ACCESS_COARSE_LOCATION] == true
        providerEnabled = hasLocationProvider(context)
        if (locationGranted) locateRequest++
    }

    val requestPermission: () -> Unit = {
        permissionLauncher.launch(
            arrayOf(
                Manifest.permission.ACCESS_FINE_LOCATION,
                Manifest.permission.ACCESS_COARSE_LOCATION,
            ),
        )
    }

    // Radio scanning is asked for when the user opens the Nearby tab, not at
    // launch: a permission prompt makes far more sense next to the feature
    // that needs it than in front of a map.
    val radioPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions(),
    ) { radioPermissionTick++ }

    val requestRadioPermissions: () -> Unit = {
        val needed = RadioPermissions.all
        if (needed.isEmpty()) {
            // Pre-Android-12/13: the location grant is what unlocks the scans.
            requestPermission()
        } else {
            radioPermissionLauncher.launch(needed)
        }
    }

    LaunchedEffect(Unit) {
        if (!locationGranted) requestPermission()
        // Load the cached dataset, and fetch a fresh copy if it is missing or
        // older than a week. This runs regardless of whether we have a fix:
        // the download has nothing to do with where the user is.
        dataset.ensureReady(scope)
    }

    // The user can grant the permission or switch Location on from system
    // settings while we are backgrounded; re-read both on every resume.
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                locationGranted = hasLocationPermission(context)
                providerEnabled = hasLocationProvider(context)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val index = dataset.index

    // All proximity matching happens here, on-device, against the cached
    // dataset. Re-run when the fix moves meaningfully or the dataset changes.
    //
    // Deliberately unfiltered: the banner warns about every kind of device
    // regardless of what the user has hidden on the map. A filter is a display
    // preference, and must never quietly switch off a warning.
    LaunchedEffect(userLocation, index) {
        val fix = userLocation
        val current = index
        if (fix == null || current == null) {
            nearestMeters = null
            return@LaunchedEffect
        }
        val indexChanged = current !== matchedIndex
        val moved = if (indexChanged || lastMatchLat.isNaN()) {
            Double.MAX_VALUE
        } else {
            metersBetween(lastMatchLat, lastMatchLon, fix.latitude, fix.longitude)
        }
        if (moved < Tuning.REMATCH_AFTER_MOVE_METERS) return@LaunchedEffect

        val nearest = withContext(Dispatchers.Default) {
            current.nearestMeters(
                fix.latitude,
                fix.longitude,
                Tuning.NEAREST_SEARCH_METERS,
            )
        }
        nearestMeters = nearest
        matchedIndex = current
        lastMatchLat = fix.latitude
        lastMatchLon = fix.longitude
    }

    // Which cameras to draw, and how many are in view. Keyed on the viewport
    // and the filter set, so panning, zooming and toggling a kind all land
    // here and nowhere else.
    LaunchedEffect(bounds, index, enabledKinds) {
        val box = bounds
        val current = index
        if (box == null || current == null) {
            clusters = emptyList()
            inViewCount = null
            inViewPerKind = emptyMap()
            return@LaunchedEffect
        }

        // Cell size is derived from the zoom, quantised to whole zoom steps.
        // Quantising is deliberate: it means a pinch does not re-partition the
        // points on every intermediate zoom value, so the numbers settle
        // instead of flickering through intermediate groupings.
        val zoomStep = floor(box.zoom).coerceIn(Tuning.MIN_ZOOM, 22.0)
        val worldPixels = 256.0 * 2.0.pow(zoomStep)
        val cellPixels = Tuning.CLUSTER_CELL_DP * density
        val cellLonDeg = cellPixels * 360.0 / worldPixels
        // Mercator: a degree of latitude covers more pixels than a degree of
        // longitude away from the equator, so square-ish cells on screen need
        // the latitude cell scaled by cos(lat).
        val centreLat = (box.south + box.north) / 2.0
        val cellLatDeg = (cellLonDeg * cos(Math.toRadians(centreLat))).coerceAtLeast(1e-7)

        val viewport = withContext(Dispatchers.Default) {
            current.clusterInBounds(
                south = box.south,
                north = box.north,
                west = box.west,
                east = box.east,
                quad = box.quad,
                allowed = enabledKinds,
                cellLatDeg = cellLatDeg,
                cellLonDeg = cellLonDeg,
                maxClusters = Tuning.CLUSTER_MAX,
            )
        }
        clusters = viewport.clusters
        inViewCount = viewport.total
        inViewPerKind = viewport.perKind
        // The old map draws exactly these clusters; the new map reports its own.
        if (!newMapEnabled) dotsInView = viewport.clusters.size
    }

    /** Locate-me: fresh fix, clean re-centre, and a dataset refresh if due. */
    val locateMe: () -> Unit = {
        providerEnabled = hasLocationProvider(context)
        if (!locationGranted) {
            requestPermission()
        } else {
            locateRequest++
            dataset.ensureReady(scope)
            // Tapping locate with no fix yet used to do nothing visible: the
            // request went out, the map stayed put, and the user had no way
            // to tell the difference between "working on it" and "broken".
            mapNotice = if (userLocation == null) {
                if (!providerEnabled) {
                    "Location is switched off \u2014 turn on GPS to center the map"
                } else {
                    "Waiting for GPS\u2026"
                }
            } else {
                null
            }
        }
    }

    // Offline ready: read from the things themselves, never from a flag.
    // installedRevision and the dataset's own state re-read it when either
    // changes, so the section cannot go stale while it is on screen.
    val offlineFacts = remember(
        index, dataset.dataDate, dataset.usingBuiltIn, suggestedState,
        stateMaps.installedRevision, locationGranted, providerEnabled, view,
        // Following's switch is read here, so a change to it has to re-read
        // the facts: without this key the row stayed on "switched off" when
        // Settings opened before the log had finished loading.
        followingActive,
    ) {
        val installedCodes = stateMaps.store.installedCodes()
        OfflineReady.Facts(
            cameraCount = index?.size,
            cameraDate = dataset.dataDate,
            cameraBuiltIn = dataset.usingBuiltIn,
            stateCode = suggestedState,
            stateName = suggestedState?.let { code -> StateMapCatalog.allStates.firstOrNull { it.first == code }?.second },
            stateInstalled = suggestedState != null && suggestedState in installedCodes,
            statePublished = suggestedState != null && StateMapCatalog.isAvailable(suggestedState),
            locationGranted = locationGranted,
            locationProviderEnabled = providerEnabled,
            followingSetUp = java.io.File(context.filesDir, FollowMeFiles.RECORD).exists(),
            // A record on disk says it was set up once; this says it is running.
            followingOn = followingActive,
        )
    }

    // FIRST START: offer the map for the state the phone is in, once. The
    // question is marked as asked the moment it is shown, so "Not now" is
    // never put again. Which state it is comes from the outlines in the
    // APK - nothing is asked of anything.
    LaunchedEffect(suggestedState, stateMaps.installedRevision, settings.stateOfferAsked) {
        val code = suggestedState ?: return@LaunchedEffect
        val offer = FirstRunOffer.shouldOffer(
            alreadyAsked = settings.stateOfferAsked,
            anyStateInstalled = stateMaps.store.installedCodes().isNotEmpty(),
            stateCode = code,
            statePublished = StateMapCatalog.isAvailable(code),
        )
        if (!offer) return@LaunchedEffect
        val entry = StateMapCatalog.entry(code) ?: return@LaunchedEffect
        firstRunMetered = StateMapDownloader.networkState(context).metered
        firstRunOffer = entry
        settings.markStateOfferAsked()
    }

    // A damaged download is replaced by the built-in list, and the map says
    // so rather than quietly showing older data.
    LaunchedEffect(dataset.fellBackToBuiltIn, dataset.dataDate) {
        if (dataset.fellBackToBuiltIn) mapNotice = DatasetWording.fellBackLine(dataset.dataDate)
    }

    val ageDays = remember(dataset.updatedAt) {
        dataset.updatedAt.takeIf { it > 0L }?.let {
            TimeUnit.MILLISECONDS.toDays(System.currentTimeMillis() - it)
        }
    }

    // The fix ages whether or not anything else changes, so the banner needs
    // a clock of its own. Without this tick the staleness check would only be
    // re-evaluated when some OTHER input changed - which, on a phone that has
    // quietly lost its fix, is precisely never.
    var fixClockNanos by remember { mutableLongStateOf(SystemClock.elapsedRealtimeNanos()) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(5_000L)
            fixClockNanos = SystemClock.elapsedRealtimeNanos()
        }
    }
    val fixAgeMs = remember(userLocation, fixClockNanos) {
        LocationPolicy.ageMs(userLocation, fixClockNanos)
    }

    val banner = remember(
        userLocation, index, nearestMeters, dataset.isWorking, dataset.lastError, ageDays, fixAgeMs,
    ) {
        resolveBanner(
            user = userLocation,
            index = index,
            nearestMeters = nearestMeters,
            downloading = dataset.isWorking,
            error = dataset.lastError,
            ageDays = ageDays,
            usingBuiltIn = dataset.usingBuiltIn,
            dataDate = dataset.dataDate,
            downloadedOn = dataset.downloadedOn,
            fixAgeMs = fixAgeMs,
        )
    }

    // Haptics on escalation only. Effects do not subscribe to snapshot reads,
    // so holding the previous level in state here cannot loop recomposition.
    val vibrator = remember { Haptics.vibratorOf(context) }

    // The phone's own voice. Created once, released when the screen goes.
    val voice = remember { SpokenVoice(context) }
    var lastSpokenMs by remember { mutableStateOf<Long?>(null) }
    DisposableEffect(Unit) { onDispose { voice.release() } }

    // Started only when something actually wants a voice: the switch being on,
    // or Settings being open so the switch can be offered honestly. Spinning
    // up a speech engine at every launch for a feature nobody turned on is
    // work the phone should not be doing.
    LaunchedEffect(settings.speakAlerts, view) {
        if (settings.speakAlerts || view == MainView.SETTINGS) voice.start()
    }
    // Keyed by device, holding the moment that device's CURRENT alert fired.
    //
    // Not "first fired": a device that leaves, comes back and alerts again is
    // a new alert, and keeping the old moment made it look stale for ever.
    // Written on every alert, removed when the alert is retired.
    val radioAlertFiredAt = remember { mutableStateMapOf<String, Long>() }

    val previousLevel = remember { mutableStateOf(AlertLevel.UNKNOWN) }
    LaunchedEffect(banner.level) {
        val before = previousLevel.value
        previousLevel.value = banner.level
        if (banner.level.ordinal > before.ordinal) {
            Haptics.pulseFor(vibrator, banner.level)
            // Rising to red is the only map alert worth speaking: amber
            // repeats as you approach and would become chatter. It goes
            // through the same rules and the same floor as every other line,
            // and a more serious alert within two seconds wins instead.
            if (banner.level == AlertLevel.RED) {
                val spokenAt = SystemClock.elapsedRealtime()
                val others = radioAlerts.values.mapNotNull { held ->
                    BuzzPatterns.forCategory(held.match?.category)?.let { pattern ->
                        pattern to (radioAlertFiredAt[held.key] ?: held.lastSeenElapsed)
                    }
                }
                val winner = BuzzPatterns.playFor(BuzzPattern.CAMERA_CLOSE, others, spokenAt)
                if (winner == BuzzPattern.CAMERA_CLOSE &&
                    SpokenAlerts.maySpeak(
                        enabled = settings.speakAlerts,
                        hasOfflineVoice = voice.hasOfflineVoice,
                        silentOrDoNotDisturb = voice.silentOrDoNotDisturb(),
                        locateOpen = locateTarget != null,
                        buzzed = true,
                        nowMs = spokenAt,
                        lastSpokenMs = lastSpokenMs,
                    )
                ) {
                    SpokenAlerts.lineFor(BuzzPattern.CAMERA_CLOSE)?.let { voice.say(it) }
                    lastSpokenMs = spokenAt
                }
            }
        }
    }

    // Stage A: the opt-in, encrypted "Following me" log.
    //
    // Constructed unconditionally, but inert until the user opts in: with the
    // feature off - the default, and the state of every fresh install - there
    // is no file, no key, and onSighting returns on a null type check. The
    // engine is handed the current fix so a sighting it does record can say
    // where the phone was; it never asks for a fix of its own and adds no
    // permission.
    val followMe = rememberFollowMe(userLocation)
    LaunchedEffect(followMe.state.enabled) {
        followingActive = followMe.state.enabled == true
    }

    // Keep the screen on while Following runs.
    //
    // Following only works while Katydid is open and on screen - Android
    // stops sending fixes to a backgrounded app holding only while-in-use
    // location, and this app asks for nothing more. So the screen going off
    // silently ends the very thing the user switched on. A window flag needs
    // no permission; it is released the moment Following stops.
    val activityWindow = (context as? Activity)?.window
    DisposableEffect(followingActive, activityWindow) {
        if (followingActive && activityWindow != null) {
            activityWindow.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
        onDispose {
            activityWindow?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }

    // The owner's own gear. Read by both verdicts; see MyDevices.kt.
    val myDevices = rememberMyDevices(context)

    // Radios run for as long as the app is in the foreground, on any tab, so
    // a new detection can buzz while the user is looking at the map. They stop
    // when the app leaves the foreground.
    /**
     * True while a Deep scan's Bluetooth Classic inquiry has the radio.
     *
     * Declared before [rememberRadioScan] because it is an input to it: the
     * live LE scan is suspended for the duration rather than competing with the
     * inquiry for one antenna.
     */
    var deepScanPaused by remember { mutableStateOf(false) }
    val deepScan = rememberDeepScan(
        onPausedChange = { paused -> deepScanPaused = paused },
        onFirstMatch = {
            // The same two steps as a live detection, in the same order and
            // through the same gate: buzz, then speak only if speech is
            // allowed right now. Nothing here is special-cased.
            Haptics.play(vibrator, BuzzPattern.CARD_SKIMMER)
            val saidAt = SystemClock.elapsedRealtime()
            if (SpokenAlerts.maySpeak(
                    enabled = settings.speakAlerts,
                    hasOfflineVoice = voice.hasOfflineVoice,
                    silentOrDoNotDisturb = voice.silentOrDoNotDisturb(),
                    locateOpen = locateTarget != null,
                    buzzed = true,
                    nowMs = saidAt,
                    lastSpokenMs = lastSpokenMs,
                )
            ) {
                SpokenAlerts.lineFor(BuzzPattern.CARD_SKIMMER)?.let { voice.say(it) }
                lastSpokenMs = saidAt
            }
        },
    )

    /**
     * The "which one is mine" wizard.
     *
     * Built entirely out of the live BLE scan's own advertisements, so unlike
     * Deep scan it must NOT pause anything - pausing would blind it.
     */
    val identify = rememberIdentify()
    var identifyOpen by remember { mutableStateOf(false) }

    /**
     * Drones heard broadcasting ASTM F3411 Remote ID.
     *
     * Needs no new scan and no new permission: Remote ID rides in ordinary BLE
     * advertisements the existing scan already receives, so this is parsing of
     * bytes already in hand.
     */
    val droneWatch = rememberDroneWatch()

    val radio = rememberRadioScan(
        locationGranted = locationGranted,
        permissionTick = radioPermissionTick,
        locateKey = locateTarget?.key,
        paused = deepScanPaused,
        // Silent while the Locate meter is open: that screen is already
        // tapping out a pulse the user is actively navigating by, and a second
        // pattern on top of it would be read as part of the meter. The
        // detection itself is unaffected - the device is still flagged and
        // still listed, it just does not buzz over the hunt in progress.
        onSurveillanceDetected = { device ->
            // Each family has a buzz of its own, and when two land together
            // only the more serious one plays - two buzzes at once is one
            // confusing buzz.
            if (locateTarget == null) {
                // Only things heard within two seconds of this one count as
                // landing with it. Reading every held alert meant a body
                // camera found half a minute ago kept playing over whatever
                // was found since.
                val others = radioAlerts.values.mapNotNull { held ->
                    BuzzPatterns.forCategory(held.match?.category)?.let { pattern ->
                        pattern to (radioAlertFiredAt[held.key] ?: held.lastSeenElapsed)
                    }
                }
                val spoken = BuzzPatterns.playFor(
                    justFound = BuzzPatterns.forCategory(device.match?.category),
                    others = others,
                    justFoundAtMs = device.lastSeenElapsed,
                )
                Haptics.play(vibrator, spoken)
                val saidAt = SystemClock.elapsedRealtime()
                if (SpokenAlerts.maySpeak(
                        enabled = settings.speakAlerts,
                        hasOfflineVoice = voice.hasOfflineVoice,
                        silentOrDoNotDisturb = voice.silentOrDoNotDisturb(),
                        locateOpen = locateTarget != null,
                        buzzed = true,
                        nowMs = saidAt,
                        lastSpokenMs = lastSpokenMs,
                    )
                ) {
                    SpokenAlerts.lineFor(spoken)?.let { voice.say(it) }
                    lastSpokenMs = saidAt
                }
            }
            // The Map needs to say WHAT was found, not just vibrate - and
            // every active alert is kept, so a later one cannot evict an
            // earlier, more serious one.
            // When it FIRST fired, not when it was last heard. lastSeenElapsed
            // moves forward every time a device is heard again, so a skimmer
            // sitting nearby for a minute kept counting as "just landed" and
            // outranked whatever had actually just arrived.
            // Every time it fires, not only the first - but never when the
            // device is merely heard again, which is what lastSeenElapsed is.
            radioAlertFiredAt[device.key] = SystemClock.elapsedRealtime()
            radioAlerts[device.key] = device
        },
        // The one and only path from a radio to the disk, and it is gated twice
        // over: by the user's opt-in, and by the signature carrying a
        // TrackerType at all.
        // Two consumers of the same stream. The follow log is unchanged; the
        // identify wizard is a no-op unless one of its phases is running, so
        // this costs a branch per advertisement when it is closed.
        onSighting = { device ->
            followMe.onSighting(device)
            identify.offer(device)
            droneWatch.offer(device)
        },
        // A new Test alert replaces the last one, so the keys it retires have to
        // leave this map too. Without it the old probes would sit here until
        // each one's own 30 s hold expired, which is exactly the pile-up: four
        // taps gave "5 things worth a look, 4 of these are the test alert".
        onRetireAlerts = { keys ->
            radioAlerts.keys.removeAll(keys.toSet())
            radioAlertFiredAt.keys.removeAll(keys.toSet())
        },
    )

    // THE SAFETY NET. When the 30 s memory reading crosses MemoryGuard's
    // line, the map - the largest thing the app holds that can be rebuilt -
    // is released: the MapLibre switch goes off (which disposes the MapView,
    // its sources and its native memory) and the user is told why, on the
    // Map's notice line and on Scan. Scanning is not touched: the scan
    // effects are keyed on foreground and radio state only, so nothing here
    // can stop them, and if anything ever did the listening status already
    // says so out loud.
    LaunchedEffect(radio.memoryPressureNotice) {
        val notice = radio.memoryPressureNotice ?: return@LaunchedEffect
        // Both maps, not just the new one. Switching the MapLibre map off
        // disposes its MapView and native sources; bumping mapRelease
        // re-keys the osmdroid MapView so the old one is detached and its
        // tile cache, overlays and bitmap pool go with it. The camera
        // position is kept through sharedCamera, so the rebuilt map opens
        // where the released one was.
        mapFellBack = "the memory guard released it"
        selectedCamera = null
        mapRelease++
        BitmapPool.getInstance().clearBitmapPool()
        mapNotice = notice
        radio.memoryPressureNotice = null
    }

    // The banner follows the LIVE device record, not the snapshot captured
    // when the alert fired.
    //
    // Two reasons. The signal and the "heard" age have to move as the device
    // is re-heard - a frozen "-55 dBm, 2s ago" from thirty seconds back is
    // worse than nothing. And the hold is measured from the last sighting, so
    // the record has to be the one that keeps advancing: otherwise the warning
    // times out while the thing is still sitting beside you, which is exactly
    // the situation it exists for.
    //
    // Declared AFTER rememberRadioScan, because it reads radio.flagged - my
    // first attempt put it above and cost a build.
    //
    // A BODY CAMERA BEING HEARD IS ENOUGH, BUZZ OR NOT.
    //
    // The banner used to start only from an alert, so it inherited every
    // reason a buzz can be withheld: the device already buzzed this session,
    // the Locate meter was open, or it was first heard inside another
    // family's cooldown. A camera that left and came back was then both
    // silent AND invisible - the screen said nothing while the thing was
    // actively transmitting beside the owner.
    //
    // So the banner reads the live flagged list directly for body cameras.
    // radio.flagged is already filtered to mayAlert, and selectRadioAlert
    // still applies the 30 s hold against the last sighting, so one that has
    // genuinely gone still falls off. Other families are unchanged: they
    // appear here only once they have actually alerted.
    val liveAlertDevices = radioAlerts.values.map { captured ->
        radio.flagged.firstOrNull { it.key == captured.key } ?: captured
    } + radio.flagged.filter { it.match?.category == SignatureCategory.BODY_CAMERA }

    // One key per device, so a body camera that ALSO buzzed is not counted
    // twice - double-counting it would inflate "+N more" with a phantom.
    //
    // THEN THE SAME FILTERS SCAN USES. This banner used to read the flagged
    // list raw, so the Map and Scan could say different things about the same
    // device: a family switched off still banner-ed here, and a device the user
    // had claimed as their own or snoozed was silenced everywhere EXCEPT the
    // one screen they were looking at. Both screens now ask AlertVisibility,
    // which is a single pure function, so there is no longer a place for them
    // to disagree.
    //
    // Keyed on myDevices.revision for the same reason Scan is: claiming or
    // snoozing a device must clear the banner on that frame, not at the next
    // radio tick.
    val alertSubjects = remember(liveAlertDevices, enabledCategories, myDevices.revision) {
        AlertVisibility.visible(
            devices = liveAlertDevices.distinctBy { it.key },
            enabledCategories = enabledCategories,
            suppressed = { key -> myDevices.isSuppressed(key) },
        )
    }

    // Clues come from EVERY matched device on both radios, not from the
    // alert list: every anchor a valid combination needs has alerts = false,
    // so reading the alert list meant no router or radio could ever get in
    // and the banner could never appear.
    val clueCandidates = remember(radio.bluetooth, radio.wifi, enabledCategories, myDevices.revision) {
        policeVehicleCandidates(
            bluetooth = radio.bluetooth,
            wifi = radio.wifi,
            enabledCategories = enabledCategories,
            suppressed = { key -> myDevices.isSuppressed(key) },
        )
    }


    // One second, so "heard 4s ago" is true when it says it. The 5 s clock the
    // stale-fix check uses is too coarse for a 30 s banner, and this one only
    // runs while an alert is actually being held.
    //
    // Keyed on the SUBJECTS, not on radioAlerts: a body camera that is being
    // heard without ever having buzzed leaves radioAlerts empty, and keying
    // on that map left the age line frozen and the banner unable to expire.
    var radioAlertTick by remember { mutableIntStateOf(0) }
    LaunchedEffect(alertSubjects.isNotEmpty() || clueCandidates.isNotEmpty()) {
        // Quiet gear keeps this running too: the several-clues banner has to
        // update and expire even when nothing in range may alert.
        if (alertSubjects.isEmpty() && clueCandidates.isEmpty()) return@LaunchedEffect
        while (true) {
            delay(1_000L)
            radioAlertTick++
            // Drop anything whose hold has expired, so the map cannot grow
            // for the life of the session.
            val now = SystemClock.elapsedRealtime()
            val expired = radioAlerts.entries.filter { (_, device) ->
                !radioAlertVisible(device.lastSeenElapsed, now) &&
                    radio.flagged.none { it.key == device.key }
            }.map { it.key }
            radioAlerts.keys.removeAll(expired.toSet())
            radioAlertFiredAt.keys.removeAll(expired.toSet())
        }
    }

    // Body cameras first, then the strongest; the rest counted as "+N more".
    // SEVERAL CLUES TOGETHER. The episode memory is saved rather than
    // remembered: losing it when the screen is rebuilt is one of the ways a
    // patchy signal could buzz twice for the same vehicle.
    var clueMemory by rememberSaveable(stateSaver = PoliceVehicleMemorySaver) {
        mutableStateOf(PoliceVehicleClues.Memory())
    }
    var policeVehicle by remember { mutableStateOf(PoliceVehicleClues.Verdict(show = false)) }

    val radioAlertBanner = remember(alertSubjects, radioAlertTick) {
        selectRadioAlert(
            devices = alertSubjects,
            nowElapsed = SystemClock.elapsedRealtime(),
        )
    }

    // One buzz per episode, decided entirely by PoliceVehicleClues.
    LaunchedEffect(clueCandidates, alertSubjects, radioAlertTick) {
        val now = SystemClock.elapsedRealtime()
        val verdict = PoliceVehicleClues.evaluate(
            heard = clueCandidates,
            nowMs = now,
            // A body camera or a holster sensor has its own, louder warning.
            // While one is alerting the banner still updates, nothing buzzes
            // again, and the episode counts as buzzed - so neither a holster
            // sensor seconds earlier nor a camera going out of range can
            // produce a second warning for the same thing.
            strongClueBuzzed = alertSubjects.any {
                it.match?.category in PoliceVehicleClues.STRONG_CLUE_FAMILIES
            },
            // No alert buzzes while Locate is open; nor does this one.
            locateOpen = locateTarget != null,
            memory = clueMemory,
        )
        if (verdict.buzz) {
            // Its own buzz, and only if nothing more serious is buzzing too.
            // Same two-second rule: something heard half a minute ago is not
            // landing with this banner.
            val louder = alertSubjects.mapNotNull { subject ->
                BuzzPatterns.forCategory(subject.match?.category)?.let { pattern ->
                    // First fired, not last heard: a skimmer still sitting
                    // nearby after a minute has not just landed.
                    pattern to (radioAlertFiredAt[subject.key] ?: subject.lastSeenElapsed)
                }
            }
            val chosen = BuzzPatterns.playFor(
                justFound = BuzzPattern.SEVERAL_CLUES,
                others = louder,
                justFoundAtMs = now,
            )
            Haptics.play(vibrator, chosen)
            if (SpokenAlerts.maySpeak(
                    enabled = settings.speakAlerts,
                    hasOfflineVoice = voice.hasOfflineVoice,
                    silentOrDoNotDisturb = voice.silentOrDoNotDisturb(),
                    locateOpen = locateTarget != null,
                    buzzed = true,
                    nowMs = now,
                    lastSpokenMs = lastSpokenMs,
                )
            ) {
                SpokenAlerts.lineFor(chosen)?.let { voice.say(it) }
                lastSpokenMs = now
            }
        }
        clueMemory = verdict.memory
        policeVehicle = verdict
    }

    // The middle of the current viewport - which is what "this area" means.
    // Deliberately the map centre and not the user's fix: saving an area is
    // about where they are looking, and must not depend on a location grant.
    // Centre of whichever map is showing. Null until that map reports.
    val viewportCentre = MapViewportRules.centre(bounds)
    val centerLatitude = viewportCentre?.first
    val centerLongitude = viewportCentre?.second

    // Zoomed in to street level somewhere with nothing saved. The map is
    // showing an upscale of the bundled base; offer the download rather than
    // quietly fetching, which is the entire point of this stage.
    val needsSave = remember(bounds, offline.revision, newMapEnabled, stateMaps.installedRevision) {
        val box = bounds
        when {
            box == null || box.zoom < MapTiles.STREET_ZOOM -> false
            // On the new map an installed state that REALLY has streets here
            // (its archive holds the street-zoom tile at this spot, not just
            // a bounding box that reaches over the state line) means there
            // is nothing to save.
            newMapEnabled && stateMaps.store.covers((box.south + box.north) / 2.0, (box.west + box.east) / 2.0) -> false
            else -> !offline.hasStreetDetail(
                (box.south + box.north) / 2.0,
                (box.west + box.east) / 2.0,
            )
        }
    }
    // When no installed state has streets here but a published one would,
    // the prompt offers that state instead of a saved area.
    val stateOffer = remember(bounds, needsSave, newMapEnabled, stateMaps.installedRevision) {
        val box = bounds
        if (!needsSave || !newMapEnabled || box == null) null
        else stateMaps.store.offerFor((box.south + box.north) / 2.0, (box.west + box.east) / 2.0)
    }

    // System back closes the Locate view before it closes the app, so the
    // full-screen takeover is never a one-way door.
    BackHandler(enabled = locateTarget != null) { locateTarget = null }

    // Back from Following returns to the last tab. Never closes the app from
    // a Following screen; the Locate handler above takes precedence.
    // While the recovery code is on screen, Back asks before leaving (the
    // panel shows the question); otherwise Back goes straight to the last tab.
    var recoveryShowing by remember { mutableStateOf(false) }
    var recoveryBackRequest by remember { mutableIntStateOf(0) }
    BackHandler(enabled = (view == MainView.FOLLOWING || view == MainView.STATE_MAPS || view == MainView.SETTINGS) && locateTarget == null) {
        if (view == MainView.FOLLOWING && recoveryShowing) recoveryBackRequest++ else view = backTargetFrom(lastTab)
    }

    Box(modifier = Modifier.fillMaxSize()) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .safeDrawingPadding(),
    ) {
        // Fixed top region: banner + tabs as one block, drawn and hit-tested
        // above the map. The MapView is an AndroidView, and during a pinch
        // osmdroid scales its own canvas, which let a strip of map bleed out
        // over the tabs. Pinning the block above it and clipping the content
        // area below removes the gap at any zoom.
        // Scan owns its whole chrome now: its own status bar at the top and
        // its own bottom nav, exactly as the design fixes it. So the shared
        // banner-and-tabs block steps aside for that one view rather than
        // stacking a second navigation control above a screen that already has
        // one. Map and Following are untouched and still get it.
        // Every screen now owns its chrome: Scan, Following and Map each carry
        // their own status bar and the shared bottom nav, so the old shared
        // banner-and-tabs block has no screen left that needs it.
        //
        // The proximity alert it used to carry is not lost - it moved into the
        // Map's status light and verdict band, which is the same AlertLevel
        // rendered in the design system's own language.
        if (view == MainView.MAP) {
            MapTopChrome(
                banner = banner,
                perKind = inViewPerKind,
                listening = radio.listening,
                datasetAgeDays = ageDays,
                datasetBuiltIn = dataset.usingBuiltIn,
                datasetDate = dataset.dataDate,
                datasetDownloadedOn = dataset.downloadedOn,
                datasetUpdating = dataset.isWorking,
                datasetHasDetails = index?.hasDetails == true,
                // force = true, so "Update" means update rather than
                // "re-check whether it is stale enough to bother". The
                // existing download already writes to a .part file and parses
                // it BEFORE replacing the good copy, so a failure leaves the
                // current list exactly where it was.
                onUpdateList = { dataset.ensureReady(scope, force = true) },
                // Shown ALONGSIDE the camera banner, never instead of it: two
                // different kinds of thing can be near you at once, and
                // suppressing either one is how the original miss happened.
                radioAlert = radioAlertBanner,
                policeVehicle = policeVehicle,
                onOpenRadioAlert = {
                    // The banner is a pointer; the evidence is in the expanded
                    // card. Carrying the key means the tap lands on the device
                    // instead of on a wall of rows with the relevant one
                    // somewhere below the fold.
                    scanFocusKey = radioAlertBanner?.deviceKey
                    view = MainView.NEARBY
                },
                onTestAlert = { radio.fireTestAlert() },
                modifier = Modifier
                    .zIndex(3f)
                    .nightVisionOverlay(stealth),
            )
        }
        // BoxWithConstraints, not Box: the floating controls have to know how
        // tall the map actually is. This Box is weight(1f) under a fixed block
        // that grows by a VerdictBand for each warning shown, so its height is
        // the one input that decides whether the zoom buttons and the save
        // prompt still fit. See [MapControlLayout].
        BoxWithConstraints(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                // Stops the map drawing outside its own bounds mid-zoom.
                .clipToBounds(),
        ) {
            // Captured here, not read inside the overlay wrapper below. That
            // wrapper is a plain Box, so inside it the innermost receiver is a
            // BoxScope and BoxWithConstraintsScope's maxWidth no longer
            // resolves implicitly.
            val mapWidthDp = maxWidth.value
            val controls = MapControlLayout.layout(
                mapWidthDp = mapWidthDp,
                mapHeightDp = maxHeight.value,
                // Whether the prompt is RELEVANT is decided below, exactly as
                // before; this only asks whether it would fit.
                wantSavePrompt = true,
            )

            // The map stays composed underneath the Nearby panel, so switching
            // tabs does not tear down the MapView, lose the fix, or re-fetch
            // tiles it already had.
            //
            // Stage 2A swaps in the MapLibre map ONLY when the test switch is
            // on. The two are never composed at once: two map surfaces, two
            // renderers and two copies of a 198k-point dataset is not a
            // comparison, it is a memory problem.
            if (newMapEnabled) {
                NewMapScreen(
                    index = index,
                    enabled = enabledKinds,
                    savedRevision = offline.revision,
                    stateMaps = stateMaps,
                    startCamera = sharedCamera,
                    // The SAME shared state the old map and the banner use,
                    // so the dot, the banner and Following cannot disagree.
                    userLocation = userLocation,
                    fixAgeMs = fixAgeMs,
                    locateRequest = locateRequest,
                    zoomControls = zoomControls,
                    follow = follow,
                    onFollowChange = setFollow,
                    headingUp = settings.headingUp,
                    onHeadingChange = { mapHeading = it },
                    // The real card, not a string: tapping a camera on the
                    // new map opens exactly what the old map opens.
                    onSelect = { selectedCamera = it },
                    onSourceError = { reason ->
                        if (reason != null && reason.contains("failed to load", ignoreCase = true)) {
                            // The whole style failed: show the old map for this
                            // session and say so. A single camera layer failing
                            // is reported but is not a reason to switch maps.
                            mapFellBack = "it failed to load"
                            selectedCamera = null
                        }
                        mapNotice = reason
                    },
                    onBounds = {
                        rawBounds = it
                        boundsSource = MapSource.LIBRE
                    },
                    onCamera = { sharedCamera = it },
                    onDotsDrawn = { dotsInView = it },
                    places = placesOnMap,
                    onPlace = { spot ->
                        placesNotice = null
                        placesStart = spot
                        filtersOpen = false
                        offlineOpen = false
                        placesOpen = true
                    },
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
                // key(mapRelease): when the memory guard bumps the counter the
                // WHOLE OsmMap composable leaves the composition and comes
                // back - its remember{}, its AndroidView and its
                // DisposableEffects. That is what detaches the old MapView
                // (the effect's onDispose runs mapView.onDetach()) and puts a
                // new one on screen. A keyed remember alone was not
                // enough: AndroidView's factory runs once, so the old view
                // stayed in the tree and a second one was created unseen.
                androidx.compose.runtime.key(mapRelease) {
                OsmMap(
                    locationGranted = locationGranted,
                    locateRequest = locateRequest,
                    clusters = clusters,
                    selected = selectedCamera?.camera,
                    zoomControls = zoomControls,
                    tileStore = tileStore,
                    savedRevision = offline.revision,
                    // The map stays composed under Scan and Following so it
                    // keeps its position and its fix, but it must not DRAW
                    // there: a covered map still ran its whole tile pipeline
                    // every frame. Invisible, not gone.
                    showing = view == MainView.MAP,
                    // Still accepted from the old map, but through the same
                    // policy, so whichever source produces the better fix wins
                    // and neither can overwrite a newer one with an older.
                    onLocation = { if (LocationPolicy.isBetter(it, userLocation)) userLocation = it },
                    onSelect = { selectedCamera = it },
                    onBounds = {
                        rawBounds = it
                        boundsSource = MapSource.OSM
                        // Feed the shared camera from the old map too, or
                        // switching back to MapLibre would jump to the US.
                        sharedCamera = MapCameraPosition(
                            latitude = (it.south + it.north) / 2.0,
                            longitude = (it.west + it.east) / 2.0,
                            zoom = it.zoom,
                        )
                    },
                    startCamera = sharedCamera,
                    // FILTERED, unlike the MapLibre branch above. osmdroid
                    // draws into the ordinary view canvas, so it has no
                    // surface hole to lose inside a saveLayer - and it needs
                    // the filter, because it is still the default map and its
                    // tiles are a paper-white OpenStreetMap basemap.
                    modifier = Modifier
                        .fillMaxSize()
                        .nightVisionOverlay(stealth),
                )
                }
            }

            // EVERYTHING DRAWN OVER THE MAP, filtered as one subtree.
            //
            // The night filter cannot be applied at the app root any more: the
            // MapLibre MapView is a SurfaceView, and a SurfaceView inside a
            // saveLayer punches its transparency hole through the LAYER rather
            // than the window, so the layer composites back over the black
            // background and the map comes out solid black. See
            // KatydidNightModeHost.
            //
            // Grouping them is what keeps that from becoming a per-widget
            // opt-in that somebody forgets. One wrapper covers the switch, the
            // pills, the filter and offline panels, the zoom and locate
            // buttons, the attribution, the save prompt, the camera card AND
            // the Nearby and Following screens, which are children of this same
            // box. Transparent areas stay transparent - the colour matrix does
            // not touch alpha - so the map shows through untouched underneath.
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .nightVisionOverlay(stealth),
            ) {
            // The "New map (test)" switch used to float here, over the map's
            // bottom-left corner, where it covered cameras: a photo in
            // Evansville read "4 cameras in view" with one dot visible. It
            // now lives OFF the map, in MapBottomChrome.

            // The compass: only while the map is turned. One tap goes
            // north-up (following unchanged), the next back to the way you
            // are going; the choice is the Map direction setting. Flat while
            // north-up was chosen, so the way back is one tap.
            val compassRect = controls.compass
            if (view == MainView.MAP && newMapEnabled && userLocation != null &&
                compassRect != null && !placesOpen &&
                (DriveCamera.compassVisible(mapHeading) || !settings.headingUp)
            ) {
                CompassButton(
                    heading = mapHeading,
                    onClick = {
                        val turning = !settings.headingUp
                        settings.updateHeadingUp(turning)
                        compassNote = if (turning) {
                            "Map turns the way you're going"
                        } else {
                            "North stays up"
                        }
                    },
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .padding(start = compassRect.left.dp, bottom = compassRect.bottom.dp)
                        .zIndex(2f),
                )
            }

            if (view == MainView.MAP) {
            // Stacked so a wide "Location unavailable" pill and the in-view
            // count can never land on top of each other.
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = 8.dp),
            ) {
                GpsStatusPill(
                    locationGranted = locationGranted,
                    providerEnabled = providerEnabled,
                    hasFix = userLocation != null,
                    onRetry = locateMe,
                )
                if (mapNotice != null) {
                    StatusPill(text = mapNotice!!)
                }
                compassNote?.let { note -> StatusPill(text = note) }
                if (newMapEnabled) placesOnMap.hint?.let { StatusPill(text = it) }
                CamerasInViewPill(
                    count = inViewCount,
                    dots = dotsInView,
                    filtered = enabledKinds.size < CameraKind.entries.size,
                    modifier = Modifier.padding(top = 6.dp),
                )
            }

            // Filter control, with its panel hanging directly beneath it.
            //
            // zIndex 5f puts this column above the map chrome (3f) and above
            // the "New map (test)" box (4f). Without it the offline panel sat
            // at the default 0 and the test box could cover its Delete row -
            // a destructive control hidden behind a debug widget.
            //
            // THIS is the column that was covering the `+` in Charlie's photo.
            // It used to be placed by hand, with MapControlLayout knowing
            // nothing about it, so the sweep that proves "no control covers
            // another" was never looking at these two buttons at all. Both are
            // now placed from their own rectangles, and the pair folds into a
            // Row when the map is too short for a stacked pair to clear the
            // bottom block.
            Column(
                horizontalAlignment = Alignment.End,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .zIndex(5f)
                    .padding(
                        end = MapControlLayout.EDGE_DP.dp,
                        top = MapControlLayout.TOP_INSET_DP.dp,
                    ),
            ) {
                val filterButton = @Composable {
                    FilterButton(
                        active = enabledKinds.size < CameraKind.entries.size,
                        onClick = {
                            filtersOpen = !filtersOpen
                            if (filtersOpen) { offlineOpen = false; placesOpen = false }
                        },
                    )
                }
                val offlineButton = @Composable {
                    OfflineButton(
                        busy = offline.saving,
                        onClick = {
                            offlineOpen = !offlineOpen
                            if (offlineOpen) { filtersOpen = false; placesOpen = false }
                        },
                    )
                }
                if (controls.topArrangement == MapControlLayout.Arrangement.SIDE_BY_SIDE) {
                    // Side by side, filter still the one nearest the edge it
                    // was on. Shorter by a whole button and a gap, which is
                    // what buys the locate button its place back.
                    Row(verticalAlignment = Alignment.Top) {
                        if (controls.offline != null) {
                            offlineButton()
                            Spacer(modifier = Modifier.size(MapControlLayout.GAP_DP.dp))
                        }
                        if (controls.filter != null) filterButton()
                    }
                } else {
                    if (controls.filter != null) filterButton()
                    if (controls.offline != null) {
                        Box(modifier = Modifier.padding(top = MapControlLayout.GAP_DP.dp)) {
                            offlineButton()
                        }
                    }
                }
                if (filtersOpen) {
                    CameraFilterPanel(
                        enabled = enabledKinds,
                        inView = inViewPerKind,
                        onToggle = { kind ->
                            val next = if (kind in enabledKinds) {
                                enabledKinds - kind
                            } else {
                                enabledKinds + kind
                            }
                            enabledKinds = next
                            // A hidden camera must not keep an open popup.
                            if (selectedCamera?.camera?.kind !in next) selectedCamera = null
                        },
                        modifier = Modifier.padding(top = 8.dp),
                    )
                }
                if (offlineOpen) {
                    OfflineMapPanel(
                        state = offline,
                        progress = saveProgress,
                        // Nullable on purpose: an unknown viewport must not
                        // be silently reported as (0, 0), which is open water
                        // off West Africa.
                        centerLatitude = centerLatitude,
                        centerLongitude = centerLongitude,
                        selected = saveRadius,
                        onSelect = { saveRadius = it },
                        onSave = {
                            val lat = centerLatitude
                            val lon = centerLongitude
                            if (lat != null && lon != null) offline.save(lat, lon, saveRadius)
                        },
                        onCancel = { offline.cancel() },
                        onDelete = { offline.delete(it) },
                        onClose = { offlineOpen = false },
                        modifier = Modifier.padding(top = 8.dp),
                        // Drawn by the new map only, but offered here on both:
                        // the download is the slow part, and a user on the old
                        // map can fetch a state now and see it when they switch.
                        stateMaps = stateMaps,
                    )
                }
            }

            // Attribution stays composed - it is a licence requirement while
            // map imagery is on screen - but it is explicitly BELOW the
            // panels, so an open panel covers it the way any dialog would
            // rather than the credits covering a Delete button.
            // The credits used to float here, over the map's bottom-left, and
            // covered dots at the bottom edge. They are the first line of
            // MapBottomChrome now: directly under the map, always on screen.

            // The locate and zoom controls are HIDDEN while a panel is open.
            //
            // z-order alone was not enough. In the field photo the zoom (+/-),
            // the locate button and the credits strip were all sitting over
            // the open Offline panel's Delete row - they are separate children
            // of this Box and were drawing after it. Raising the panel fixes
            // the stacking, but these controls do nothing useful while a panel
            // is open anyway, and a destructive control must not share space
            // with anything. So they come off the screen entirely.
            val panelOpen = offlineOpen || filtersOpen || placesOpen
            if (!panelOpen) {
                // Every button is placed from its OWN rectangle - end inset and
                // bottom inset both derived - rather than from a per-control
                // constant. That is what lets the block fold from a column into
                // a row without a second placement path here: the arrangement
                // changes the rectangles, and these three lines do not care.
                //
                // NOTHING here is vertically centred: the zoom column used to be
                // CenterEnd, and centring is precisely what walked it down into
                // the bottom-docked controls as each warning made the map
                // shorter.
                val place = { rect: MapControlLayout.Rect ->
                    Modifier
                        .align(Alignment.BottomEnd)
                        .padding(
                            end = MapControlLayout.endInset(mapWidthDp, rect).dp,
                            bottom = rect.bottom.dp,
                        )
                }
                controls.zoomIn?.let { rect ->
                    ZoomButton(
                        glyph = "+",
                        description = "Zoom in",
                        onClick = { zoomControls.zoomIn?.invoke() },
                        modifier = place(rect),
                    )
                }
                controls.zoomOut?.let { rect ->
                    ZoomButton(
                        glyph = "\u2212",
                        description = "Zoom out",
                        onClick = { zoomControls.zoomOut?.invoke() },
                        modifier = place(rect),
                    )
                }
                // Above the zoom pair when stacked, beside it when folded. It
                // is no longer dropped at the heights a real phone produces -
                // that was the vc66 answer, and losing locate whenever a warning
                // is up is not a fix.
                controls.locate?.let { rect ->
                    LocateMeButton(
                        onClick = locateMe,
                        // The old map follows through osmdroid's own overlay; the
                        // button state is the new map's.
                        following = newMapEnabled && follow.following && userLocation != null,
                        modifier = place(rect),
                    )
                }
                // Top left, above the compass. From its own rectangle like
                // every other button, so the overlap sweep can see it.
                controls.places?.let { rect ->
                    PlacesButton(
                        onClick = {
                            placesNotice = null
                            placesStart = null
                            selectedCamera = null
                            placesOpen = true
                        },
                        modifier = Modifier
                            .align(Alignment.BottomStart)
                            .padding(start = rect.left.dp, bottom = rect.bottom.dp),
                    )
                }
            }

            // Replaces the silent network fetch an online map would do here.
            //
            // Docked immediately above the OpenStreetMap attribution rather
            // than floating at 84dp, where it sat in the middle of the map
            // covering pins and - now that the filter panel lists seven
            // categories and hangs further down - the filter menu as well. The
            // attribution strip is BottomStart with 4dp padding, so 30dp clears
            // it without leaving a gap. Also dismissible, because an advisory
            // that cannot be got rid of is a permanent obstruction on the one
            // screen the user came to look at.
            //
            // BottomStart with an explicit width, not BottomCenter stretched to
            // both edges. As a full-width row it covered the locate button at
            // EVERY map height - unnoticed only because the prompt appears just
            // when the user is zoomed in with nothing saved. It now stops short
            // of the control column, so the two can never share any x range and
            // the prompt's own height stops mattering: it may wrap freely.
            //
            // Hidden while EITHER panel is open, not just the offline one. The
            // filter panel hangs down the right side and lists seven
            // categories; at a short map height its bottom edge reaches the
            // prompt's strip, and "no control covers another" has to mean the
            // open panel too.
            val promptRect = controls.savePrompt
            if (needsSave && selectedCamera == null && !panelOpen &&
                !offline.saving && !saveHintDismissed && promptRect != null
            ) {
                SaveThisAreaPrompt(
                    onClick = { if (stateOffer != null) view = MainView.STATE_MAPS else offlineOpen = true },
                    onDismiss = { saveHintDismissed = true },
                    offerState = stateOffer?.name,
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .padding(
                            start = promptRect.left.dp,
                            bottom = promptRect.bottom.dp,
                        )
                        .width((promptRect.right - promptRect.left).dp),
                )
            }

            firstRunOffer?.let { entry ->
                DownloadDialog(
                    title = FirstRunOffer.title(entry.name, entry.sizeBytes),
                    metered = firstRunMetered,
                    sizeBytes = entry.sizeBytes,
                    spaceLine = FirstRunOffer.BODY,
                    onConfirm = { allowMetered ->
                        firstRunOffer = null
                        stateMaps.download(entry, allowMetered)
                    },
                    onDismiss = { firstRunOffer = null },
                )
            }

            selectedCamera?.let { selection ->
                // Resolved by ROW INDEX when the new map supplied one, and
                // NEVER falling back to a coordinate search in that case: the
                // coordinates from queryRenderedFeatures are tile-quantised
                // and do not equal the dataset's, so a positional lookup
                // missed 96% of the time at MapLibre zoom 12 and then
                // reported the miss as "Direction not listed". A failed row
                // lookup must say "Details unavailable" instead.
                //
                // The old map has no row index, but its selections are built
                // from dataset rows, so its coordinates ARE exact and the
                // positional lookup is correct there.
                val resolvedRow = selection.rowIndex?.let { index?.rowAt(it) }
                val cardDetails: CameraDetails? = when {
                    selection.rowIndex != null -> resolvedRow?.details
                    else -> index?.detailsAt(
                        selection.camera.latitude,
                        selection.camera.longitude,
                    )
                }
                val cardDetailsKnown = when {
                    !selection.detailsKnown -> false
                    selection.rowIndex != null -> resolvedRow != null
                    else -> true
                }
                CameraInfoPopup(
                    camera = selection.camera,
                    stackCount = selection.stackCount,
                    user = userLocation,
                    // Resolved by ROW INDEX when the new map provided one.
                    // Coordinates coming back from queryRenderedFeatures are
                    // tile-quantised and do not equal the dataset's, so a
                    // positional search missed most of the time. The old map
                    // has no row index but its coordinates ARE exact, so it
                    // keeps the positional lookup.
                    details = cardDetails,
                    detailsKnown = cardDetailsKnown,
                    datasetHasDetails = index?.hasDetails == true,
                    onDismiss = { selectedCamera = null },
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(start = 16.dp, end = 16.dp, bottom = 84.dp),
                )
            }
            }

            if (view == MainView.NEARBY) {
                NearbyDevicesPanel(
                    focusDeviceKey = scanFocusKey,
                    // Only families the user has switched on may drive the
                    // verdict. The devices themselves are NOT removed from the
                    // lists below - they are still detected, still listed and
                    // still carry their match and its evidence. Switching a
                    // family off says "stop surfacing this as a finding", not
                    // "pretend the radio heard nothing", which is the same
                    // distinction the camera filters draw on the map.
                    // THE TEST PROBE LEAVES SCAN WHEN ITS MAP WARNING ENDS.
                    //
                    // "Test alert" injects a synthetic Axon sighting through the
                    // real detection path, which is what makes it a trustworthy
                    // test - and also why it was sitting in this list looking
                    // exactly like a real body camera long after the Map had
                    // stopped warning about one. The Map banner expires on the
                    // 30 s hold; the probe stayed in the store until the scan
                    // was torn down.
                    //
                    // Keyed on radioAlertTick, the same once-a-second clock the
                    // banner's own age line uses, so the card disappears on the
                    // tick that crosses the expiry rather than at the next
                    // radio sweep. Real devices are never dropped by this.
                    flagged = remember(
                        radio.flagged,
                        enabledCategories,
                        myDevices.revision,
                        radioAlertTick,
                    ) {
                        AlertVisibility.visible(
                            devices = TestDevicePolicy.withoutExpired(
                                radio.flagged,
                                SystemClock.elapsedRealtime(),
                            ),
                            enabledCategories = enabledCategories,
                            // Scan draws its own "mine"/snoozed treatment per
                            // card lower down and needs the full list for that,
                            // so suppression is NOT applied to this parameter -
                            // only the category filter it already had. The
                            // verdict count it drives is suppressed separately,
                            // just below.
                            suppressed = { false },
                        )
                    },
                    // The same expiry on the full device lists, so the card is
                    // gone from the Bluetooth section too rather than merely
                    // dropping out of the flagged count and lingering below.
                    bluetooth = remember(radio.bluetooth, radioAlertTick) {
                        TestDevicePolicy.withoutExpired(
                            radio.bluetooth,
                            SystemClock.elapsedRealtime(),
                        )
                    },
                    bluetoothState = radio.bluetoothState,
                    wifi = radio.wifi,
                    wifiState = radio.wifiState,
                    listening = radio.listening,
                    // Drives the "GPS lock" chip. Reads the fix this screen
                    // already holds; it asks the location stack for nothing new.
                    locationFix = userLocation != null,
                    // The third verdict state. A tracker that has recurred in
                    // the Following-me record is the only thing that earns
                    // "Something is following you", and this is the same count
                    // the Following tab badge uses - no new source, no new rule.
                    // Flagged, minus anything the user has claimed as their
                    // own or snoozed. The engine's own flagging is untouched -
                    // WatchedTracker.flagged still says what it always said,
                    // and the tracker is still listed and still counted in the
                    // Following screen's own evidence. This is only the number
                    // that drives the red verdict.
                    //
                    // Keyed on myDevices.revision so marking a device clears
                    // the banner on the same frame rather than at the next
                    // radio tick.
                    followingFlaggedCount = remember(
                        followMe.state.trackers,
                        myDevices.revision,
                    ) {
                        followMe.state.trackers.count {
                            it.flagged && !myDevices.isSuppressed(it.id)
                        }
                    },
                    suppressed = { key -> myDevices.isSuppressed(key) },
                    mineRevision = myDevices.revision,
                    myDeviceEntries = myDevices.entries,
                    snoozedUntil = { key -> myDevices.snoozedUntil(key) },
                    onMarkMine = { device ->
                        myDevices.mark(
                            device.key,
                            device.match?.label ?: unknownLabelFor(device.kind),
                        )
                    },
                    onSnoozeDevice = { key -> myDevices.snooze(key) },
                    onRenameDevice = { id, name -> myDevices.rename(id, name) },
                    onUnmarkMine = { id -> myDevices.unmark(id) },
                    onForgetAllMine = { myDevices.forgetAll() },
                    deepScan = deepScan,
                    droneWatch = droneWatch.takeIf {
                        SignatureCategory.DRONE_REMOTE_ID in enabledCategories
                    },
                    userLatitude = userLocation?.latitude,
                    userLongitude = userLocation?.longitude,
                    unexpectedClose = unexpectedClose,
                    onDismissUnexpectedClose = dismissUnexpectedClose,
                    onIdentify = { identifyOpen = true },
                    enabledCategories = enabledCategories,
                    onToggleCategory = { category ->
                        // An unavailable family can never be switched on: the
                        // scan genuinely cannot see it, and a toggle that flips
                        // but changes nothing is worse than one that explains
                        // itself.
                        if (!category.isUnavailable) {
                            enabledCategories = if (category in enabledCategories) {
                                enabledCategories - category
                            } else {
                                enabledCategories + category
                            }
                        }
                    },
                    disclaimerExpanded = disclaimerExpanded,
                    onDisclaimerToggle = { expanded -> disclaimerExpanded = expanded },
                    onGrantRequest = requestRadioPermissions,
                    onLocate = { device -> locateTarget = LocateTarget.of(device) },
                    onOpenMap = { view = MainView.MAP },
                    onOpenFollowing = { view = MainView.FOLLOWING },
                    onOpenSettings = { view = MainView.SETTINGS },
                    stealth = stealth,
                    onToggleStealth = nightMode.toggle,
                    modifier = Modifier.fillMaxSize(),
                )
            }

            if (view == MainView.SETTINGS) {
                SettingsScreen(
                    settings = settings,
                    offlineFacts = offlineFacts,
                    voice = voice,
                    onFix = { fix ->
                        when (fix) {
                            OfflineReady.Fix.UPDATE_CAMERAS -> dataset.ensureReady(scope, force = true)
                            OfflineReady.Fix.GET_STATE_MAP -> view = MainView.STATE_MAPS
                            OfflineReady.Fix.ALLOW_LOCATION -> requestPermission()
                            OfflineReady.Fix.OPEN_LOCATION_SETTINGS -> runCatching {
                                context.startActivity(
                                    android.content.Intent(android.provider.Settings.ACTION_LOCATION_SOURCE_SETTINGS)
                                        .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK),
                                )
                            }
                            OfflineReady.Fix.SET_UP_FOLLOWING -> view = MainView.FOLLOWING
                        }
                    },
                    datasetBlocked = dataset.blockedBySettings,
                    mapFellBack = mapFellBack != null,
                    onRetryNewMap = { mapFellBack = null },
                    onBack = { view = MainView.MAP },
                    onOpenScan = { view = MainView.NEARBY },
                    onOpenMap = { view = MainView.MAP },
                    onOpenFollowing = { view = MainView.FOLLOWING },
                    onOpenSettings = { view = MainView.SETTINGS },
                    modifier = Modifier.fillMaxSize(),
                )
            }

            if (view == MainView.STATE_MAPS) {
                StateMapsScreen(
                    state = stateMaps,
                    // Worked out on this phone, from the shipped outlines.
                    suggestedCode = suggestedState,
                    onBack = { view = MainView.MAP },
                    onOpenScan = { view = MainView.NEARBY },
                    onOpenMap = { view = MainView.MAP },
                    onOpenFollowing = { view = MainView.FOLLOWING },
                    onOpenSettings = { view = MainView.SETTINGS },
                    modifier = Modifier.fillMaxSize(),
                )
            }

            if (view == MainView.FOLLOWING) {
                FollowMePanel(
                    state = followMe.state,
                    onSetUp = { secret, kind, withRecovery ->
                        followMe.setUp(secret, kind, withRecovery)
                    },
                    onRecoveryAcknowledged = { followMe.acknowledgeRecovery() },
                    onUnlock = { entry, viaRecovery -> followMe.unlock(entry, viaRecovery) },
                    onRelock = { followMe.relock() },
                    onDisable = { followMe.disable() },
                    onClearHistory = { followMe.clearHistory() },
                    onForget = { trackerId -> followMe.forget(trackerId) },
                    // The composition's context, not the application one: the
                    // share chooser has to open in this Activity's task so
                    // dismissing it comes back to the unlocked section rather
                    // than to a fresh Katydid outside it.
                    onSend = { followMe.shareReport(context) },
                    onDismissNudge = { followMe.dismissNudge() },
                    // Both sides of the rebase: the injector now comes from
                    // the variant-specific DebugTestTracker (absent entirely
                    // from a release build), and the reskin's own wiring for
                    // the GPS chip and the bottom nav stays as it was.
                    onInjectTestSighting = { DebugTestTracker.inject(followMe) },
                    locationFix = userLocation != null,
                    // A tracker can be claimed from the card that flagged it.
                    // Deleting the record only resets the count; claiming it is
                    // what stops it counting toward the verdict at all.
                    isMine = { id -> myDevices.isMine(id) },
                    nameOf = { id -> myDevices.nameOf(id) },
                    mineRevision = myDevices.revision,
                    onMarkMine = { tracker ->
                        myDevices.mark(tracker.id, tracker.type.label)
                    },
                    onUnmarkMine = { id -> myDevices.unmark(id) },
                    onOpenScan = { view = MainView.NEARBY },
                    onOpenMap = { view = MainView.MAP },
                    onOpenSettings = { view = MainView.SETTINGS },
                    onRecoveryShowing = { recoveryShowing = it },
                    backRequest = recoveryBackRequest,
                    onLeaveConfirmed = { view = backTargetFrom(lastTab) },
                    modifier = Modifier.fillMaxSize(),
                )
            }
            }
        }

        if (view == MainView.MAP) {
            MapBottomChrome(
                onSaveArea = { offlineOpen = true },
                onStateMaps = { view = MainView.STATE_MAPS },
                onPlaces = {
                    placesNotice = null
                    placesStart = null
                    selectedCamera = null
                    filtersOpen = false
                    offlineOpen = false
                    placesOpen = true
                },
                newMapEnabled = newMapEnabled,
                fallbackLine = mapFellBack?.let { MapStyleWording.fallbackLine(it) },
                modifier = Modifier
                    .zIndex(3f)
                    .nightVisionOverlay(stealth),
            )
            KatydidBottomNav(
                items = katydidNavItems(settingsEnabled = true),
                selectedIndex = 1,
                onSelect = { index ->
                    when (index) {
                        0 -> view = MainView.NEARBY
                        2 -> view = MainView.FOLLOWING
                        3 -> view = MainView.SETTINGS
                        else -> Unit
                    }
                },
                modifier = Modifier
                    .zIndex(3f)
                    .nightVisionOverlay(stealth),
            )
        }
    }

        // The hot/cold meter takes the whole screen, over the banner and tabs
        // too: hunting for one device is a single-task mode, and leaving the
        // Map/Nearby switch live underneath it would invite a tap that
        // abandons the hunt without closing it.
        //
        // The map and the Nearby panel stay composed beneath, so coming back
        // lands on exactly the list the user left - and the radios never stop,
        // because they are driven from this screen's scope rather than from
        // whichever view happens to be on top.
        // Places takes the whole screen as well. Inside the map's own box it had
        // three rows to show, and none at all at the largest text size, where
        // the blocks above and below the map leave it no height.
        if (placesOpen && view == MainView.MAP && locateTarget == null) {
            val fix = userLocation
            val fromLat = fix?.latitude ?: centerLatitude
            val fromLon = fix?.longitude ?: centerLongitude
            val togglePlaceKind = { group: String, nearest: List<PlacesIndex.Place> ->
                placesOnMap.toggle(group)
                if (group in placesOnMap.shown) {
                    // Get out of the way, and show the nearest ones together
                    // with where the person is. The map was often zoomed in
                    // too close to hold any, and turning them on showed nothing.
                    placesOpen = false
                    if (fromLat != null && fromLon != null && nearest.isNotEmpty()) {
                        zoomControls.fit?.invoke(
                            listOf(fromLat to fromLon) +
                                nearest.take(PlacesPinRules.FIT_NEAREST).map { it.lat to it.lon },
                        )
                    }
                }
            }
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .zIndex(5f)
                    .nightVisionOverlay(stealth)
                    .background(KatydidColors.BackgroundBase)
                    // Nothing underneath may be tapped or dragged through it.
                    .pointerInput(Unit) { detectTapGestures { } }
                    .safeDrawingPadding(),
            ) {
                PlacesPanel(
                    lat = fromLat,
                    lon = fromLon,
                    fromPhone = fix != null,
                    onShowOnMap = { spot ->
                        placesOpen = false
                        placesOnMap.picked = spot
                        zoomControls.moveTo?.invoke(spot.lat, spot.lon)
                    },
                    onDirections = { spot ->
                        placesNotice = if (openInMapApp(context, spot)) null else PlacesWording.NO_MAP_APP
                    },
                    onClose = { placesOpen = false },
                    notice = placesNotice,
                    start = placesStart,
                    shownKinds = placesOnMap.shown,
                    // The old map draws no pins, so it is not offered them.
                    onToggleKind = if (newMapEnabled) togglePlaceKind else null,
                    onHideAll = { placesOnMap.clear() },
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }

        if (identifyOpen) {
            IdentifyDeviceScreen(
                state = identify,
                onClose = {
                    identifyOpen = false
                    identify.reset()
                },
                onAdopt = { device ->
                    // Reuse the existing naming flow wholesale: claiming the
                    // device is what creates the renameable entry, and the
                    // Locate screen then shows whatever the user calls it.
                    myDevices.mark(
                        device.key,
                        device.match?.label ?: unknownLabelFor(device.kind),
                    )
                    identifyOpen = false
                    identify.reset()
                    // Straight into the hot/cold meter for the device just
                    // identified, which is the whole point of having found it.
                    locateTarget = LocateTarget.of(device)
                },
                modifier = Modifier
                    .fillMaxSize()
                    .zIndex(7f),
            )
        }

        locateTarget?.let { target ->
            LocateDeviceScreen(
                target = target,
                reading = radio.locateReading,
                vibrator = vibrator,
                onClose = { locateTarget = null },
                // The user's own name for it, so the screen they are walking
                // behind calls the device what they call it.
                displayName = myDevices.revision.let { myDevices.nameOf(target.key) },
                modifier = Modifier
                    .fillMaxSize()
                    .zIndex(6f)
                    // A full-screen takeover, and a sibling of the map area
                    // rather than a child of it, so it needs its own filter.
                    .nightVisionOverlay(stealth),
            )
        }
    }
}

/**
 * Required attribution — must stay visible over the map.
 *
 * Two sources now, because the map is two layers: the bundled coarse base is
 * rendered from public-domain Natural Earth data, and saved areas are street
 * tiles from OpenStreetMap, whose licence requires the credit.
 */
@Composable
private fun MapAttribution(newMap: Boolean, modifier: Modifier = Modifier) {
    // Near-white on a dark map is the brightest block on screen, and this one
    // is always present. Dark red fill with legible red text instead - the
    // credit is a licence requirement, so it is dimmed, never hidden.
    val night = LocalNightMode.current.enabled
    Text(
        // The two maps are built from DIFFERENT data and must credit
        // different people. The old map's base really is Natural Earth; the
        // new map's is a Protomaps extract rendered by MapLibre and has no
        // Natural Earth in it at all, so naming it there would be a false
        // credit as well as a missing one.
        text = if (newMap) {
            "Map data © OpenStreetMap contributors · Protomaps · MapLibre"
        } else {
            "Map data © OpenStreetMap contributors · Base: Natural Earth"
        },
        color = if (night) NightPalette.CREDIT_TEXT_NIGHT else Color.Black,
        fontSize = 11.sp,
        lineHeight = 14.sp,
        textAlign = TextAlign.Center,
        modifier = modifier
            .background(
                if (night) NightPalette.CREDIT_FILL_NIGHT else Color(0xCCFFFFFF),
            )
            .padding(horizontal = 6.dp, vertical = 3.dp),
    )
}

/** The two TalkBack labels of the location button. */
object LocateButtonWording {
    const val FOLLOWING = "Following you. Tap to re-center."
    const val NOT_FOLLOWING = "Locate me and follow"
}

/** The compass button's TalkBack labels. */
object CompassWording {
    const val TURNED = "Map is turned to the way you are going. Tap for north up."
    const val NORTH_UP = "Map is north up. Tap to turn it the way you are going."
}

/**
 * A small compass: a needle turned by the map's heading on a disc. Shown
 * while the map is turned (and, flat, while north-up was chosen so the way
 * back is one tap). Same two palettes as the other map controls.
 */
@Composable
private fun CompassButton(heading: Double, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val night = LocalNightMode.current.enabled
    val tint = if (night) NightPalette.CONTROL_GLYPH_NIGHT else Tuning.GreenBanner
    SmallFloatingActionButton(
        onClick = onClick,
        containerColor = if (night) NightPalette.CONTROL_FILL_NIGHT else Color.White,
        contentColor = tint,
        modifier = modifier.semantics {
            contentDescription = if (DriveCamera.compassVisible(heading)) CompassWording.TURNED else CompassWording.NORTH_UP
        },
    ) {
        Canvas(modifier = Modifier.size(22.dp)) {
            val c = Offset(size.width / 2f, size.height / 2f)
            val r = size.minDimension / 2f
            drawCircle(color = tint, radius = r * 0.92f, center = c, style = Stroke(width = 1.5.dp.toPx()))
            // The needle points to north on screen: rotate by minus the heading.
            rotate(degrees = -heading.toFloat(), pivot = c) {
                val tip = Offset(c.x, c.y - r * 0.72f)
                val tail = Offset(c.x, c.y + r * 0.72f)
                val wing = r * 0.26f
                val north = Path().apply { moveTo(tip.x, tip.y); lineTo(c.x - wing, c.y); lineTo(c.x + wing, c.y); close() }
                val south = Path().apply { moveTo(tail.x, tail.y); lineTo(c.x - wing, c.y); lineTo(c.x + wing, c.y); close() }
                drawPath(north, color = Color(0xFFE5484D))
                drawPath(south, color = tint.copy(alpha = 0.55f))
            }
        }
    }
}

/**
 * Tells the user why the map is still showing the whole world.
 *
 * - no permission / no enabled provider -> tappable retry
 * - permitted but no fix yet            -> "Searching for GPS…"
 * - fix in hand                         -> nothing at all
 */
@Composable
private fun GpsStatusPill(
    locationGranted: Boolean,
    providerEnabled: Boolean,
    hasFix: Boolean,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
) {
    when {
        !locationGranted || !providerEnabled -> StatusPill(
            text = "Location unavailable — tap to retry",
            modifier = modifier,
            onClick = onRetry,
        )

        !hasFix -> StatusPill(
            text = "Searching for GPS…",
            modifier = modifier,
        )

        else -> Unit
    }
}

/**
 * How many cameras are inside the current viewport, under the current filters.
 *
 * Counted over the whole on-device dataset rather than over the drawn dots, so
 * it stays true in a dense downtown where the draw list is capped.
 */
@Composable
private fun CamerasInViewPill(
    count: Int?,
    dots: Int?,
    filtered: Boolean,
    modifier: Modifier = Modifier,
) {
    // Unknown count renders nothing at all - never a confident "0".
    val text = MapViewportRules.inViewText(count, filtered, dots) ?: return
    // No "zoom in to see pins" any more: clusters render at every zoom, so the
    // map is never blank and the hint would be telling the user to fix a
    // problem that no longer exists.
    StatusPill(
        text = text,
        modifier = modifier,
    )
}

/**
 * Map zoom, as Compose buttons.
 *
 * osmdroid's own zoom controls are switched off: they draw themselves at the
 * bottom of the map, directly over the OpenStreetMap credit, and the credit is
 * not optional. Ours sit on the right edge instead, clear of both the
 * attribution and the locate button.
 */
@Composable
private fun ZoomButton(
    glyph: String,
    description: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    // Lighter red on the dark fill at night, so the button is findable without
    // being a light source. The warning band keeps the top of the range.
    val tint = if (LocalNightMode.current.enabled) {
        NightPalette.CONTROL_GLYPH_NIGHT
    } else {
        Tuning.GreenBanner
    }
    SmallFloatingActionButton(
        onClick = onClick,
        containerColor = if (LocalNightMode.current.enabled) NightPalette.CONTROL_FILL_NIGHT else Color.White,
        contentColor = tint,
        modifier = modifier.semantics { contentDescription = description },
    ) {
        Text(
            text = glyph,
            color = tint,
            fontSize = 20.sp,
            fontWeight = FontWeight.Bold,
        )
    }
}

@Composable
private fun StatusPill(
    text: String,
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
) {
    val shape = RoundedCornerShape(percent = 50)
    Box(
        modifier = modifier
            .clip(shape)
            .background(Color(0xE61A1A1A))
            .then(if (onClick != null) Modifier.clickable { onClick() } else Modifier)
            .padding(horizontal = 14.dp, vertical = 7.dp),
    ) {
        Text(
            text = text,
            color = Color.White,
            fontSize = 12.sp,
        )
    }
}

/** Small floating "Locate me" control: re-centres and asks for a fresh fix. */
@Composable
private fun LocateMeButton(onClick: () -> Unit, following: Boolean = false, modifier: Modifier = Modifier) {
    // Two clearly different looks: FOLLOWING is a filled disc (green by day,
    // the night glyph colour by night) with the crosshair cut out in the
    // disc colour; NOT following is the outlined crosshair on a plain disc.
    // One local for the glyph, so all eight Canvas strokes follow it.
    val night = LocalNightMode.current.enabled
    val accent = if (night) NightPalette.CONTROL_GLYPH_NIGHT else Tuning.GreenBanner
    val disc = if (night) NightPalette.CONTROL_FILL_NIGHT else Color.White
    val tint = if (following) disc else accent
    SmallFloatingActionButton(
        onClick = onClick,
        containerColor = if (following) accent else disc,
        contentColor = tint,
        modifier = modifier.semantics {
            contentDescription = if (following) LocateButtonWording.FOLLOWING else LocateButtonWording.NOT_FOLLOWING
        },
    ) {
        // Drawn rather than imported so we add no material-icons-extended dependency.
        Canvas(modifier = Modifier.size(22.dp)) {
            val stroke = 2.dp.toPx()
            val half = size.minDimension / 2f
            val center = Offset(size.width / 2f, size.height / 2f)
            val tick = half * 0.3f
            drawCircle(
                color = tint,
                radius = half * 0.55f,
                center = center,
                style = Stroke(width = stroke),
            )
            drawCircle(color = tint, radius = stroke * 0.9f, center = center)
            drawLine(tint, Offset(center.x, 0f), Offset(center.x, tick), stroke)
            drawLine(
                tint,
                Offset(center.x, size.height - tick),
                Offset(center.x, size.height),
                stroke,
            )
            drawLine(tint, Offset(0f, center.y), Offset(tick, center.y), stroke)
            drawLine(
                tint,
                Offset(size.width - tick, center.y),
                Offset(size.width, center.y),
                stroke,
            )
        }
    }
}

/** Opens the camera-type filters. Tinted while any kind is hidden. */
@Composable
private fun FilterButton(active: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val glyph = when {
        // Night overrides the state colour: amber and blue are both bright
        // once collapsed to luminance, and neither is a warning.
        LocalNightMode.current.enabled -> NightPalette.CONTROL_GLYPH_NIGHT
        active -> Tuning.AmberBanner
        else -> Tuning.GreenBanner
    }
    SmallFloatingActionButton(
        onClick = onClick,
        containerColor = if (LocalNightMode.current.enabled) NightPalette.CONTROL_FILL_NIGHT else Color.White,
        contentColor = glyph,
        modifier = modifier.semantics { contentDescription = "Filter camera types" },
    ) {
        // A funnel, drawn for the same reason as the locate glyph: no icon
        // dependency for one vector.
        Canvas(modifier = Modifier.size(20.dp)) {
            val stroke = 2.dp.toPx()
            val top = size.height * 0.22f
            val waist = size.height * 0.52f
            val bottom = size.height * 0.80f
            val left = size.width * 0.12f
            val right = size.width * 0.88f
            val midLeft = size.width * 0.40f
            val midRight = size.width * 0.60f
            drawLine(glyph, Offset(left, top), Offset(right, top), stroke)
            drawLine(glyph, Offset(left, top), Offset(midLeft, waist), stroke)
            drawLine(glyph, Offset(right, top), Offset(midRight, waist), stroke)
            drawLine(glyph, Offset(midLeft, waist), Offset(midLeft, bottom), stroke)
            drawLine(glyph, Offset(midRight, waist), Offset(midRight, waist + stroke), stroke)
            drawLine(glyph, Offset(midLeft, bottom), Offset(midRight, bottom), stroke)
        }
    }
}

/** Opens the Places panel. Same disc and colours as the other map controls. */
@Composable
private fun PlacesButton(onClick: () -> Unit, modifier: Modifier = Modifier) {
    val night = LocalNightMode.current.enabled
    val glyph = if (night) NightPalette.CONTROL_GLYPH_NIGHT else Color(0xFF1B6FB8)
    val fill = if (night) NightPalette.CONTROL_FILL_NIGHT else Color.White
    SmallFloatingActionButton(
        onClick = onClick,
        containerColor = fill,
        contentColor = glyph,
        modifier = modifier.semantics { contentDescription = "Places" },
    ) {
        // A map pin: a round head running down to a point, with a hole in it.
        Canvas(modifier = Modifier.size(20.dp)) {
            val midX = size.width / 2f
            val r = size.width * 0.32f
            val headY = size.height * 0.38f
            val point = Path().apply {
                moveTo(midX - r * 0.92f, headY + r * 0.40f)
                lineTo(midX + r * 0.92f, headY + r * 0.40f)
                lineTo(midX, size.height * 0.96f)
                close()
            }
            drawPath(point, color = glyph)
            drawCircle(color = glyph, radius = r, center = Offset(midX, headY))
            drawCircle(color = fill, radius = r * 0.42f, center = Offset(midX, headY))
        }
    }
}

/**
 * Hand one place to the person's own map app. False when no app answers.
 *
 * The link holds the PLACE only - see [PlacesWording.geoUri]. Started and
 * caught rather than asked about first: asking needs a package query
 * declaration in the manifest, and catching gives the same answer.
 */
private fun openInMapApp(context: Context, place: PlacesIndex.Place): Boolean = try {
    val name = PlacesWording.displayName(place.group, place.name)
    context.startActivity(
        android.content.Intent(
            android.content.Intent.ACTION_VIEW,
            android.net.Uri.parse(PlacesWording.geoUri(place.lat, place.lon, name)),
        ).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK),
    )
    true
} catch (e: android.content.ActivityNotFoundException) {
    false
} catch (e: SecurityException) {
    false
}

/**
 * Opens the offline-map sheet.
 *
 * Drawn as an arrow coming down into a tray - the same "save it locally" idea
 * the sheet explains in words. Canvas rather than an icon dependency, like the
 * locate and filter glyphs.
 */
@Composable
private fun OfflineButton(busy: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val glyph = when {
        LocalNightMode.current.enabled -> NightPalette.CONTROL_GLYPH_NIGHT
        busy -> Tuning.AmberBanner
        else -> Color(0xFF1B6FB8)
    }
    SmallFloatingActionButton(
        onClick = onClick,
        containerColor = if (LocalNightMode.current.enabled) NightPalette.CONTROL_FILL_NIGHT else Color.White,
        contentColor = glyph,
        modifier = modifier.semantics {
            contentDescription = if (busy) "Saving map area" else "Offline map"
        },
    ) {
        Canvas(modifier = Modifier.size(20.dp)) {
            val stroke = 2.dp.toPx()
            val midX = size.width / 2f
            val top = size.height * 0.16f
            val shaft = size.height * 0.52f
            val head = size.width * 0.20f
            val tray = size.height * 0.80f
            drawLine(glyph, Offset(midX, top), Offset(midX, shaft), stroke)
            drawLine(glyph, Offset(midX - head, shaft - head), Offset(midX, shaft), stroke)
            drawLine(glyph, Offset(midX + head, shaft - head), Offset(midX, shaft), stroke)
            drawLine(
                glyph,
                Offset(size.width * 0.16f, tray),
                Offset(size.width * 0.84f, tray),
                stroke,
            )
        }
    }
}

/** Checkboxes for the four camera kinds, each tinted like its map dot. */
@Composable
private fun CameraFilterPanel(
    enabled: Set<CameraKind>,
    inView: Map<CameraKind, Int>,
    onToggle: (CameraKind) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .background(Color(0xF21A1A1A))
            .padding(horizontal = 10.dp, vertical = 8.dp),
    ) {
        Text(
            text = "Show on map",
            color = Color.White.copy(alpha = 0.7f),
            fontSize = 11.sp,
            modifier = Modifier.padding(start = 4.dp, bottom = 2.dp),
        )
        for (kind in CameraKind.entries) {
            val tint = lensColorOf(kind)
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.clickable { onToggle(kind) },
            ) {
                Checkbox(
                    checked = kind in enabled,
                    onCheckedChange = { onToggle(kind) },
                    colors = CheckboxDefaults.colors(
                        checkedColor = tint,
                        uncheckedColor = Color.White.copy(alpha = 0.6f),
                        checkmarkColor = Color(0xFF101418),
                    ),
                    modifier = Modifier.size(32.dp),
                )
                Spacer(modifier = Modifier.width(4.dp))
                // The same colour the dot is drawn in, so the list reads as a
                // legend as well as a filter.
                Box(
                    modifier = Modifier
                        .size(9.dp)
                        .clip(CircleShape)
                        .background(tint),
                )
                Spacer(modifier = Modifier.width(7.dp))
                Text(
                    text = kind.label,
                    color = Color.White,
                    fontSize = 13.sp,
                )
                Spacer(modifier = Modifier.width(6.dp))
                // The honest answer to "why do I never see a blue one?".
                // Without this the user cannot tell an empty area from a
                // broken layer, and in an app about surveillance the wrong
                // guess of the two is the damaging one.
                val count = inView[kind]
                Text(
                    text = when {
                        kind !in enabled -> "off"
                        count == null -> "—"
                        count == 0 -> "0 in view"
                        else -> "$count in view"
                    },
                    color = if (kind in enabled && (count ?: 0) > 0) {
                        tint.copy(alpha = 0.95f)
                    } else {
                        Color.White.copy(alpha = 0.4f)
                    },
                    fontSize = 11.sp,
                    modifier = Modifier.padding(end = 6.dp),
                )
            }
        }
    }
}

/**
 * What a tapped camera is, and how far away it is.
 *
 * The distance is computed here on the device between the tapped point and the
 * in-memory fix; nothing about either is sent anywhere.
 */
@Composable
private fun CameraInfoPopup(
    camera: SurveillanceCamera,
    stackCount: Int,
    user: Location?,
    /**
     * Maker and bearings from the newer dataset, or null.
     *
     * Null is a normal state, not an error: the dataset already on people's
     * phones carries neither field. No operator name is ever shown, because
     * none ships in the dataset.
     */
    details: CameraDetails?,
    /**
     * False when the tapped feature could not be traced back to its dataset
     * row, so nothing is known either way.
     *
     * "Details unavailable" and "Direction not listed" are different claims.
     * The first says the app failed to look something up; the second says the
     * camera genuinely has no bearing recorded. Reporting a failed lookup as
     * the second is a lie about the data.
     */
    detailsKnown: Boolean,
    /** Whether the loaded dataset FILE carries directions at all. */
    datasetHasDetails: Boolean,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val distance = user?.let {
        metersBetween(it.latitude, it.longitude, camera.latitude, camera.longitude)
    }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier
            .widthIn(max = 320.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(Color(0xF21A1A1A))
            .padding(start = 12.dp, end = 4.dp, top = 10.dp, bottom = 10.dp),
    ) {
        Box(
            modifier = Modifier
                .size(11.dp)
                .clip(CircleShape)
                .background(lensColorOf(camera.kind)),
        )
        Spacer(modifier = Modifier.width(10.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = if (stackCount > 1) {
                    "${camera.kind.label} \u00b7 $stackCount here"
                } else {
                    camera.kind.label
                },
                color = Color.White,
                fontSize = 14.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = when {
                    distance != null -> formatDistance(distance)
                    else -> "Distance unknown — no location fix"
                },
                color = Color.White.copy(alpha = 0.85f),
                fontSize = 12.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            // Which way it points. "Not listed" rather than silence: absence
            // of a bearing is information the user can act on, and an empty
            // line would read as "this camera sees everything".
            Text(
                text = directionLine(detailsKnown, datasetHasDetails, details?.directions),
                color = Color.White.copy(alpha = 0.85f),
                fontSize = 12.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            details?.maker?.takeIf { detailsKnown && it.isNotBlank() }?.let { maker ->
                Text(
                    text = "Maker: $maker",
                    color = Color.White.copy(alpha = 0.7f),
                    fontSize = 11.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            // The raw OSM tag, when it says more than the bucket does.
            camera.type?.takeIf { !it.equals(camera.kind.label, ignoreCase = true) }?.let { raw ->
                Text(
                    text = "OSM tag: $raw",
                    color = Color.White.copy(alpha = 0.55f),
                    fontSize = 11.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Box(
            modifier = Modifier
                .clip(CircleShape)
                .clickable { onDismiss() }
                .semantics { contentDescription = "Close camera details" }
                .padding(10.dp),
        ) {
            Canvas(modifier = Modifier.size(12.dp)) {
                val stroke = 1.8.dp.toPx()
                val tint = Color.White.copy(alpha = 0.8f)
                drawLine(tint, Offset(0f, 0f), Offset(size.width, size.height), stroke)
                drawLine(tint, Offset(size.width, 0f), Offset(0f, size.height), stroke)
            }
        }
    }
}

private fun lensColorOf(kind: CameraKind): Color = when (kind) {
    CameraKind.ALPR -> Tuning.LensAlpr
    CameraKind.CAMERA -> Tuning.LensCamera
    CameraKind.GUNSHOT -> Tuning.LensGunshot
    CameraKind.SPEED -> Tuning.LensSpeed
    CameraKind.RED_LIGHT -> Tuning.LensRedLight
    CameraKind.TRAFFIC -> Tuning.LensTraffic
    CameraKind.OTHER -> Tuning.LensOther
}

/**
 * "Faces E (90°)", "Faces N (0°) and S (180°)", or "Direction not listed".
 *
 * Every bearing is shown when a position carries more than one - a gantry
 * reading both carriageways is two cameras' worth of coverage, and reporting
 * only the first would understate it.
 */
/**
 * The direction line on the card, which has to tell three different stories
 * apart.
 *
 *  - **"Details unavailable"** - the app could not trace this feature back to
 *    its dataset row. A failure of ours, not a fact about the camera.
 *  - **"Update the camera list to see direction"** - the file on this phone
 *    predates directions entirely. Also not a fact about the camera, and the
 *    user can actually fix it, so say how.
 *  - **"Direction not listed"** - the file DOES carry directions and this
 *    camera has none. The only one of the three that is a statement about
 *    the camera itself.
 *
 * Collapsing these was the bug: an old dataset made every camera in the
 * country look individually undocumented.
 */
internal fun directionLine(
    detailsKnown: Boolean,
    datasetHasDetails: Boolean,
    bearings: IntArray?,
): String = when {
    !detailsKnown -> "Details unavailable"
    !datasetHasDetails -> "Update the camera list to see direction"
    else -> describeDirections(bearings)
}

internal fun describeDirections(bearings: IntArray?): String {
    if (bearings == null || bearings.isEmpty()) return "Direction not listed"
    val parts = bearings.sorted().map { "${compassPoint(it)} (${it}\u00b0)" }
    return when (parts.size) {
        1 -> "Faces ${parts[0]}"
        2 -> "Faces ${parts[0]} and ${parts[1]}"
        else -> "Faces " + parts.dropLast(1).joinToString(", ") + " and " + parts.last()
    }
}

/** Eight-point compass label for a bearing in degrees. */
internal fun compassPoint(degrees: Int): String {
    val points = arrayOf("N", "NE", "E", "SE", "S", "SW", "W", "NW")
    val normalised = ((degrees % 360) + 360) % 360
    return points[(((normalised + 22) / 45) % 8)]
}

/** Metres under a kilometre, then one decimal of a kilometre. */
private fun formatDistance(meters: Double): String = Units.fromYou(meters)

@Composable
private fun OsmMap(
    locationGranted: Boolean,
    locateRequest: Int,
    clusters: List<CameraCluster>,
    selected: SurveillanceCamera?,
    zoomControls: MapZoomControls,
    tileStore: OfflineTileStore,
    savedRevision: Int,
    onLocation: (Location) -> Unit,
    onSelect: (CameraSelection?) -> Unit,
    onBounds: (MapBounds) -> Unit,
    /** Where the other map was looking, so a switch keeps the place. */
    startCamera: MapCameraPosition?,
    modifier: Modifier = Modifier,
    /**
     * Whether the Map tab is on top. False keeps the view alive but
     * INVISIBLE, so it neither draws nor requests tiles while Scan or
     * Following covers it, and hands osmdroid's recycled-bitmap pool back.
     */
    showing: Boolean = true,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val density = LocalDensity.current.density
    val night = LocalNightMode.current.enabled
    val currentOnLocation by rememberUpdatedState(onLocation)
    val currentOnSelect by rememberUpdatedState(onSelect)
    val currentOnBounds by rememberUpdatedState(onBounds)

    // Plain remember: the host wraps this composable in key(mapRelease), so a
    // release recreates everything here, this included. See the call site.
    val mapView = remember {
        // The provider is the whole privacy story: it is assembled from the
        // bundled base, the user's saved areas and an upscaler, with NO
        // downloader module. Panning and zooming therefore cannot reach the
        // network - see OfflineTileProvider.kt. Deliberately no setTileSource
        // call: that would swap this provider's source back to an online one.
        MapView(context, OfflineTiles.createProvider(context, tileStore)).apply {
            // Belt and braces. The provider has no downloader to switch off,
            // but if one is ever added by accident this still refuses it.
            setUseDataConnection(false)
            setMultiTouchControls(true)

            // Zoomed out, osmdroid will otherwise tile the world into stacked
            // copies: the same street appears several times and camera dots
            // look duplicated. Switch off both repetitions, pin the scrollable
            // area to the real world bounds, and floor the zoom so the
            // viewport can never be wider than one world.
            setVerticalMapRepetitionEnabled(false)
            setHorizontalMapRepetitionEnabled(false)
            val tileSystem = MapView.getTileSystem()
            setScrollableAreaLimitLatitude(tileSystem.maxLatitude, tileSystem.minLatitude, 0)
            setMinZoomLevel(Tuning.MIN_ZOOM)
            // Past the deepest saved zoom the view is an upscale; letting it
            // run to osmdroid's 22 would just be more blur.
            setMaxZoomLevel(MapTiles.MAP_MAX_ZOOM)

            // osmdroid's built-in zoom buttons draw at the bottom of the map,
            // straight over the OpenStreetMap credit - which is required and
            // must stay legible. Switched off here; Compose draws replacements
            // on the right edge instead.
            zoomController.setVisibility(CustomZoomButtonsController.Visibility.NEVER)

            // The logical centre sits left of the control column, so a
            // recentre on the fix never puts the blue dot under the + button.
            // See MapControlLayout.CENTRE_SHIFT_DP.
            setMapCenterOffset((-MapControlLayout.CENTRE_SHIFT_DP * density).toInt(), 0)

            // osmdroid draws its own attribution-free tiles; ours is the Compose overlay.
            //
            // Open where the other map was looking, if it has reported. Read
            // once at construction rather than observed: this block builds the
            // MapView, and re-centring on every later change would fight the
            // user's own panning.
            val start = startCamera
            if (start != null) {
                controller.setZoom(start.zoom)
                controller.setCenter(GeoPoint(start.latitude, start.longitude))
            } else {
                controller.setZoom(Tuning.INITIAL_ZOOM)
            }
        }
    }

    val locationOverlay = remember {
        LocationDotOverlay(GpsMyLocationProvider(context), mapView, density) {
            currentOnLocation(it)
        }
    }

    /** Read the viewport straight off the map and hand it up. */
    val reportBounds: () -> Unit = {
        val box = mapView.boundingBox
        // Before the first layout pass the box is degenerate; a zero-height
        // viewport would scan the dataset for nothing and report a count of 0.
        if (box != null && box.latNorth > box.latSouth) {
            currentOnBounds(
                MapBounds(
                    south = box.latSouth,
                    north = box.latNorth,
                    west = box.lonWest,
                    east = box.lonEast,
                    zoom = mapView.zoomLevelDouble,
                ),
            )
        }
    }

    // Created after reportBounds so tapping a cluster can re-read the viewport
    // once the zoom animation has landed.
    val cameraOverlay = remember {
        CameraMarkersOverlay(
            density = density,
            onSelect = { selection -> currentOnSelect(selection) },
            onCluster = { cluster ->
                mapView.post {
                    // A cluster is a region: zoom into it rather than pretending
                    // to describe one camera out of hundreds.
                    val target = (mapView.zoomLevelDouble + Tuning.CLUSTER_TAP_ZOOM_STEP)
                        .coerceAtMost(mapView.maxZoomLevel)
                    mapView.controller.animateTo(
                        GeoPoint(cluster.latitude, cluster.longitude),
                        target,
                        Tuning.RECENTER_ANIMATION_MS,
                    )
                    settleBounds(mapView, reportBounds)
                }
            },
        )
    }

    // The old map goes dark at night too, because it is still the DEFAULT -
    // the MapLibre map is behind a test switch that is off on every launch, so
    // "the night map" that almost every user will actually see is this one.
    //
    // Darkened, not reddened. osmdroid draws into the ordinary view canvas, so
    // it is inside the app-wide night filter's layer and is already being
    // collapsed to red along with everything else. What the filter cannot fix
    // is that an OpenStreetMap basemap is paper-white: run that through a
    // luminance filter and you get a bright salmon sheet, which is the glare
    // night mode exists to remove. So the tiles are dimmed BEFORE the filter
    // sees them, and the filter supplies the hue.
    //
    // On the tiles overlay only. The camera dots and the location dot are drawn
    // by our own overlays above it and are left at full strength: they are the
    // signal, and the point of dimming the basemap is to let them stand out
    // from it rather than to dim everything equally.
    LaunchedEffect(mapView, night) {
        mapView.overlayManager.tilesOverlay?.setColorFilter(
            if (night) NightTiles.DARKEN else null,
        )
        mapView.invalidate()
    }

    // Hand the Compose zoom buttons something to call. Cleared on dispose so a
    // stale lambda cannot outlive the map it drives.
    DisposableEffect(mapView, zoomControls) {
        zoomControls.zoomIn = { mapView.controller.zoomIn() }
        zoomControls.zoomOut = { mapView.controller.zoomOut() }
        zoomControls.moveTo = { latitude, longitude ->
            // Or the next fix would pull the map straight back off the place.
            locationOverlay.disableFollowLocation()
            smoothRecenter(mapView, latitude, longitude)
            settleBounds(mapView, reportBounds)
        }
        onDispose {
            zoomControls.zoomIn = null
            zoomControls.zoomOut = null
            zoomControls.moveTo = null
        }
    }

    // Cameras go in beneath the location overlay so the "you are here" dot
    // is never hidden under a camera dot.
    DisposableEffect(mapView) {
        if (!mapView.overlays.contains(cameraOverlay)) {
            mapView.overlays.add(0, cameraOverlay)
        }
        onDispose { mapView.overlays.remove(cameraOverlay) }
    }

    // Every pan and zoom, coalesced: a drag fires these continuously.
    DisposableEffect(mapView) {
        val listener = DelayedMapListener(
            object : MapListener {
                override fun onScroll(event: ScrollEvent?): Boolean {
                    reportBounds()
                    return false
                }

                override fun onZoom(event: ZoomEvent?): Boolean {
                    reportBounds()
                    return false
                }
            },
            Tuning.VIEWPORT_DEBOUNCE_MS,
        )
        mapView.addMapListener(listener)
        // First report once the view has been measured, so the count is right
        // before the user touches anything.
        mapView.post { reportBounds() }
        onDispose { mapView.removeMapListener(listener) }
    }

    LaunchedEffect(clusters) {
        cameraOverlay.clusters = clusters
        mapView.invalidate()
    }

    // A finished save (or a delete) changes what the saved-areas module can
    // answer with. osmdroid caches the tiles it already resolved, including
    // the upscaled approximations, so the cache has to be dropped or the area
    // the user just downloaded would keep drawing blurry until a restart.
    LaunchedEffect(savedRevision) {
        if (savedRevision > 0) {
            mapView.tileProvider.clearTileCache()
            mapView.invalidate()
        }
    }

    LaunchedEffect(selected) {
        cameraOverlay.selected = selected
        mapView.invalidate()
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> mapView.onResume()
                Lifecycle.Event.ON_PAUSE -> mapView.onPause()
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            locationOverlay.disableMyLocation()
            locationOverlay.disableFollowLocation()
            mapView.onDetach()
        }
    }

    // Re-runs on grant and on every "Locate me" / retry tap. Re-enabling the
    // provider is what asks the platform for a fresh fix, and re-arms
    // runOnFirstFix so the next one re-centres.
    LaunchedEffect(locationGranted, locateRequest) {
        if (!locationGranted) {
            locationOverlay.disableMyLocation()
            locationOverlay.disableFollowLocation()
            return@LaunchedEffect
        }
        if (!mapView.overlays.contains(locationOverlay)) {
            mapView.overlays.add(locationOverlay)
        }
        if (locateRequest > 0) {
            // Drop the current listener so the provider is asked again.
            locationOverlay.disableMyLocation()
        }
        locationOverlay.enableMyLocation()
        locationOverlay.enableFollowLocation()
        locationOverlay.runOnFirstFix {
            val fix = locationOverlay.myLocation ?: return@runOnFirstFix
            mapView.post {
                smoothRecenter(mapView, fix.latitude, fix.longitude)
                settleBounds(mapView, reportBounds)
            }
        }
        // A cached fix is available immediately; centre on it rather than
        // waiting for the next provider callback.
        locationOverlay.myLocation?.let { fix ->
            smoothRecenter(mapView, fix.latitude, fix.longitude)
            settleBounds(mapView, reportBounds)
        }
        mapView.invalidate()
    }

    // A covered map does no work. osmdroid draws whenever the view is
    // invalidated - by a tile arriving, by an overlay change, by Compose
    // re-laying it out - and each draw asks the provider for every visible
    // tile. INVISIBLE skips the draw entirely, which is the one place all of
    // that stops. The pool of recycled tile bitmaps is unbounded in osmdroid
    // 6.1.20 (BitmapPool.returnDrawableToPool adds without a cap), so it is
    // emptied each time the map goes under; it refills from the next draws.
    LaunchedEffect(mapView, showing) {
        mapView.visibility = if (showing) android.view.View.VISIBLE else android.view.View.INVISIBLE
        if (!showing) BitmapPool.getInstance().clearBitmapPool() else mapView.invalidate()
    }

    AndroidView(
        factory = { mapView },
        modifier = modifier,
    )
}

/**
 * One animated move instead of a "snap the zoom, then pan" pair, which is what
 * made the recenter look glitchy: `animateTo` takes the target zoom and the
 * duration together, so pan and zoom interpolate as a single motion.
 */
private fun smoothRecenter(mapView: MapView, latitude: Double, longitude: Double) {
    mapView.controller.animateTo(
        org.osmdroid.util.GeoPoint(latitude, longitude),
        Tuning.RECENTER_ZOOM,
        Tuning.RECENTER_ANIMATION_MS,
    )
}

/**
 * Re-read the viewport once a programmatic re-centre has finished.
 *
 * The animation does emit scroll events, but the last one arrives mid-flight;
 * without this the in-view count describes a viewport the map has already
 * left.
 */
private fun settleBounds(mapView: MapView, report: () -> Unit) {
    mapView.postDelayed(
        { report() },
        Tuning.RECENTER_ANIMATION_MS + Tuning.VIEWPORT_SETTLE_MS,
    )
}

private fun hasLocationPermission(context: Context): Boolean {
    val fine = ContextCompat.checkSelfPermission(
        context,
        Manifest.permission.ACCESS_FINE_LOCATION,
    ) == PackageManager.PERMISSION_GRANTED
    val coarse = ContextCompat.checkSelfPermission(
        context,
        Manifest.permission.ACCESS_COARSE_LOCATION,
    ) == PackageManager.PERMISSION_GRANTED
    return fine || coarse
}

/**
 * True when the platform has a location provider we can actually use. Needs no
 * permission of its own, so it is safe to call before the grant.
 */
private fun hasLocationProvider(context: Context): Boolean {
    val manager = context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager
        ?: return false
    val gps = runCatching { manager.isProviderEnabled(LocationManager.GPS_PROVIDER) }
        .getOrDefault(false)
    val network = runCatching { manager.isProviderEnabled(LocationManager.NETWORK_PROVIDER) }
        .getOrDefault(false)
    return gps || network
}

/**
 * The kinds that get a count chip and a legend entry, in a fixed order.
 *
 * [CameraKind.OTHER] is deliberately absent: "other / unspecified" is the
 * bucket for nodes whose tagging said nothing useful about the device, and a
 * count of them would invite reading it as a fifth category of surveillance
 * rather than as the residue it is. Those points are still drawn on the map in
 * their own grey.
 */
private val MAP_COUNT_KINDS = listOf(
    CameraKind.ALPR,
    CameraKind.CAMERA,
    CameraKind.GUNSHOT,
    CameraKind.SPEED,
    CameraKind.RED_LIGHT,
    CameraKind.TRAFFIC,
)

/**
 * The Map screen's own top chrome.
 *
 * Carries the proximity alert that the old shared banner used to: the same
 * [AlertLevel] drives the status light's halo and, when it is not clear, a
 * verdict band. In the calm state the band is absent and the screen opens on
 * what is actually mapped nearby, which is what the user came for - but an
 * amber or red reading still gets a full-width statement rather than being
 * demoted to a coloured dot.
 */
@Composable
private fun MapTopChrome(
    banner: BannerState,
    perKind: Map<CameraKind, Int>,
    /**
     * The one listening signal, resolved once by [rememberRadioScan].
     *
     * This chrome used to render `RadioScanState.scanning` directly, which
     * follows the 8 s on / 7 s off duty cycle - so the Map said "paused" for
     * seven seconds in every fifteen on a scan that was working perfectly,
     * while the Scan screen beside it said "listening". Worse, it said
     * "scanning" with Bluetooth switched off, because a duty-cycle flag cannot
     * know whether a radio is even on.
     */
    listening: ListeningStatus,
    /** Age of the camera list in days, or null when none is loaded. */
    datasetAgeDays: Long?,
    datasetBuiltIn: Boolean = false,
    datasetDate: String? = null,
    datasetDownloadedOn: String? = null,
    /** True while a refresh is in flight, so the button can say so. */
    datasetUpdating: Boolean,
    /** Whether the loaded file predates the direction/maker fields. */
    datasetHasDetails: Boolean,
    onUpdateList: () -> Unit,
    /**
     * A radio match that is allowed to alert, or null.
     *
     * Rendered BELOW the camera band rather than in place of it. A body
     * camera and a mapped camera can both be near you at once, and showing
     * only one of them is how a police car beside the owner produced nothing
     * on screen at all.
     */
    radioAlert: RadioAlertBanner?,
    /** Several weak clues that together suggest one police vehicle. */
    policeVehicle: PoliceVehicleClues.Verdict = PoliceVehicleClues.Verdict(show = false),
    onOpenRadioAlert: () -> Unit,
    /**
     * Fires a synthetic body-camera advertisement through the real path.
     *
     * On the Map on purpose. The Map is where the original failure was seen -
     * a police car beside the owner and nothing on screen - so the control
     * that proves the path works belongs on the same screen, not buried in a
     * settings page nobody opens while driving.
     */
    onTestAlert: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val compact = LocalDensity.current.fontScale >= COMPACT_CHROME_FONT_SCALE
    val verdict = when (banner.level) {
        AlertLevel.RED -> Verdict.ALERT
        AlertLevel.AMBER -> Verdict.WORTH_A_LOOK
        else -> Verdict.CLEAR
    }
    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(KatydidColors.BackgroundBase)
            .padding(start = 16.dp, end = 16.dp, top = 10.dp, bottom = 10.dp),
    ) {
        KatydidStatusBar(
            verdict = verdict,
            // The SAME chip Scan renders, from the same value through the same
            // mapping. Two screens cannot disagree about one value.
            chips = listOf(listeningChip(listening)),
        )
        Spacer(modifier = Modifier.height(12.dp))
        // "in view", not "near you". The chips below are counted over the map's
        // current bounds by CameraIndex.clusterInBounds, so a "near you" title
        // above them was a straight contradiction: it invited reading a count of
        // what is on screen as a count of what is around the user, and the two
        // are completely different numbers at any zoom wider than a street.
        // No 22 sp title line any more: on a phone the map was getting about a
        // quarter of the screen, and this block is most of why. The chips say
        // "in view" themselves, which is the whole of what the title said;
        // TalkBack still hears the heading through the row's description.
        Spacer(modifier = Modifier.height(4.dp))

        // Horizontally scrollable so a long label can never clip a count. The
        // three kinds are always all present, including the zeros.
        if (!compact) Row(
            horizontalArrangement = Arrangement.spacedBy(7.dp),
            modifier = Modifier
                .fillMaxWidth()
                .semantics { contentDescription = "What's mapped in view" }
                .horizontalScroll(rememberScrollState()),
        ) {
            for (kind in MAP_COUNT_KINDS) {
                val count = perKind[kind] ?: 0
                CountChip(
                    label = "${"%,d".format(count)} ${kind.countLabel(count)}",
                    dotColor = lensColorOf(kind),
                    zero = count == 0,
                )
            }
        }

        // The camera list's age, and the way to do something about it.
        //
        // The age was already in the banner's detail line, but only as a
        // statement - there was no way to act on it. An old list is the one
        // staleness in this app the user can actually fix, so the fix sits
        // next to the fact.
        if (!compact) Spacer(modifier = Modifier.height(6.dp))
        if (!compact) Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = DatasetWording.settingsLine(datasetAgeDays, datasetBuiltIn, datasetDate, datasetDownloadedOn),
                color = KatydidColors.TextMuted,
                fontSize = 11.sp,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = "Test alert",
                color = Tuning.AmberBanner,
                fontSize = 11.sp,
                fontWeight = FontWeight.Medium,
                modifier = Modifier
                    .clip(RoundedCornerShape(6.dp))
                    .clickable { onTestAlert() }
                    .semantics {
                        contentDescription =
                            "Send a test alert through the real detection path"
                    }
                    .padding(horizontal = 8.dp, vertical = 4.dp),
            )
            Text(
                text = when {
                    datasetUpdating -> "Updating\u2026"
                    !datasetHasDetails -> "Update camera list"
                    else -> "Update"
                },
                color = if (datasetUpdating) {
                    KatydidColors.TextMuted
                } else {
                    Tuning.GreenBanner
                },
                fontSize = 11.sp,
                fontWeight = FontWeight.Medium,
                modifier = Modifier
                    .clip(RoundedCornerShape(6.dp))
                    // Disabled while a refresh runs, so a second tap cannot
                    // start a competing download.
                    .clickable(enabled = !datasetUpdating) { onUpdateList() }
                    .semantics { contentDescription = "Update the camera list" }
                    .padding(horizontal = 8.dp, vertical = 4.dp),
            )
        }

        if (verdict != Verdict.CLEAR) {
            Spacer(modifier = Modifier.height(10.dp))
            VerdictBand(
                verdict = verdict,
                headline = banner.headline,
                subline = banner.detail,
            )
        }

        // The radio warning, independent of the camera verdict above.
        //
        // Always ALERT-toned: a body camera within radio range is not a
        // "worth a look". Tapping opens Scan, where the device is listed with
        // its evidence - the banner is a pointer, not the whole story.
        PoliceVehicleBanner(
            verdict = policeVehicle,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
        )

        radioAlert?.let { alert ->
            Spacer(modifier = Modifier.height(10.dp))
            VerdictBand(
                verdict = Verdict.ALERT,
                headline = alert.headline,
                // "+1 more" so a second active alert is never silently
                // hidden behind the one that won the slot.
                subline = alert.detailWithOthers(),
                onClick = onOpenRadioAlert,
            )
        }
    }
}

/**
 * Legend, the honest coverage line, and the two map actions.
 *
 * The coverage line is not decoration. A map of surveillance that shows three
 * pins reads as "there are three cameras here", and the true statement is "we
 * know of three" - so the screen says which one it means, every time.
 */
@Composable
private fun MapBottomChrome(
    onSaveArea: () -> Unit,
    onStateMaps: () -> Unit,
    onPlaces: () -> Unit,
    newMapEnabled: Boolean,
    /** Set while the old map is standing in for the new one this session. */
    fallbackLine: String?,
    modifier: Modifier = Modifier,
) {
    // The coverage caveat lives behind an info button now. It is still one
    // tap away and still says the same thing; it just no longer costs three
    // lines of map on every open.
    var coverageOpen by remember { mutableStateOf(false) }
    val compact = LocalDensity.current.fontScale >= COMPACT_CHROME_FONT_SCALE
    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(KatydidColors.BackgroundBase)
            .padding(start = 16.dp, end = 16.dp, top = 6.dp),
    ) {
        // The credits, first thing under the map. A licence requirement, so
        // it is never hidden - and here it can never hide a camera either:
        // it used to float over the map's bottom edge and sit on dots.
        MapAttribution(
            newMap = newMapEnabled,
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(modifier = Modifier.height(6.dp))
        if (!compact) Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(14.dp),
                modifier = Modifier
                    .weight(1f)
                    .horizontalScroll(rememberScrollState()),
            ) {
                LegendEntry("Plate reader", lensColorOf(CameraKind.ALPR))
                LegendEntry("Camera", lensColorOf(CameraKind.CAMERA))
                LegendEntry("Gunshot", lensColorOf(CameraKind.GUNSHOT))
                LegendEntry("Speed", lensColorOf(CameraKind.SPEED))
                LegendEntry("Red-light", lensColorOf(CameraKind.RED_LIGHT))
                // "Road monitoring" rather than a bare "Traffic", because "Traffic"
                // beside "Speed" and "Red-light" reads as a third kind of
                // enforcement. The word that separates it is what it does.
                LegendEntry("Road monitoring", lensColorOf(CameraKind.TRAFFIC))
            }
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                text = "\u24d8",
                color = if (coverageOpen) KatydidColors.TextPrimary else KatydidColors.TextFaint,
                fontSize = 17.sp,
                modifier = Modifier
                    .clip(RoundedCornerShape(12.dp))
                    .clickable { coverageOpen = !coverageOpen }
                    .semantics { contentDescription = if (coverageOpen) "Hide what this map covers" else "What this map covers" }
                    .size(40.dp)
                    .wrapContentSize(Alignment.Center),
            )
        }
        if (coverageOpen && !compact) {
            Text(
                text = MAP_COVERAGE_NOTE,
                color = KatydidColors.TextFaint,
                fontFamily = Inter,
                fontWeight = FontWeight.Normal,
                fontSize = 11.sp,
                lineHeight = 15.sp,
                modifier = Modifier.fillMaxWidth().padding(top = 2.dp, bottom = 4.dp),
            )
        }
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(
                text = "State maps \u203a",
                color = KatydidColors.TextPrimary,
                fontFamily = Inter,
                fontWeight = FontWeight.Medium,
                fontSize = 12.5.sp,
                modifier = Modifier
                    .clip(RoundedCornerShape(6.dp))
                    .clickable { onStateMaps() }
                    .semantics { contentDescription = "State maps: download a whole state for offline use" }
                    .heightIn(min = 40.dp)
                    .padding(horizontal = 4.dp, vertical = 10.dp),
            )
            // Also here, not only as the pin on the map: at the largest text
            // size the map can be too short to hold its buttons.
            Text(
                text = "Places \u203a",
                color = KatydidColors.TextPrimary,
                fontFamily = Inter,
                fontWeight = FontWeight.Medium,
                fontSize = 12.5.sp,
                modifier = Modifier
                    .padding(start = 12.dp)
                    .clip(RoundedCornerShape(6.dp))
                    .clickable { onPlaces() }
                    .semantics { contentDescription = "Places: hospitals, gas, pharmacies and more" }
                    .heightIn(min = 40.dp)
                    .padding(horizontal = 4.dp, vertical = 10.dp),
            )
            Spacer(modifier = Modifier.weight(1f))
            // The test switch and the fps readout are gone from here. The map
            // style is a setting (Settings -> Map style), and a fallback is
            // said in one plain line.
            fallbackLine?.let {
                Text(
                    text = it,
                    color = Tuning.AmberBanner,
                    fontFamily = Inter,
                    fontSize = 11.sp,
                    modifier = Modifier.weight(2f),
                )
            }
        }
        // "Add a camera" is hidden until it does something. A disabled button
        // plus a note explaining that it is disabled was two more lines of
        // map; the feature will bring its own button back when it lands.
        // At very large text it gives way to the map and the tabs below; the
        // offline button on the map opens the same panel.
        if (!compact) KatydidGhostButton(
            label = "Save this area",
            onClick = onSaveArea,
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(modifier = Modifier.height(4.dp))
    }
}

/**
 * From this font scale the map screen keeps only its warnings, credits, links
 * and tabs. With everything shown, the largest text left the map no height and
 * pushed the bottom tabs off the screen, so there was no way to leave the map.
 */
const val COMPACT_CHROME_FONT_SCALE: Float = 1.5f

/** The coverage caveat under the map, behind the info button. */
const val MAP_COVERAGE_NOTE: String =
    "Shows mapped surveillance only \u2014 not every camera is here yet. " +
        "Traffic / road-monitoring cameras come from OpenStreetMap, whose coverage of " +
        "them is partial \u2014 some real ones are not mapped."
