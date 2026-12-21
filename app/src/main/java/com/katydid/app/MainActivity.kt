package com.katydid.app

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SmallFloatingActionButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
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
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.osmdroid.config.Configuration
import org.osmdroid.tileprovider.tilesource.TileSourceFactory
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.mylocation.GpsMyLocationProvider
import org.osmdroid.views.overlay.mylocation.IMyLocationProvider
import org.osmdroid.views.overlay.mylocation.MyLocationNewOverlay
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * Katydid V1 — Stage 4.
 *
 * Proximity banner on top, full-screen OpenStreetMap below with the user's
 * position, nearby surveillance cameras, a locate-me button and the required
 * OSM attribution.
 *
 * **The user's location never leaves the device.** There is no per-location
 * query anywhere in this app. Camera positions come from a static dataset
 * downloaded from one fixed URL that is byte-identical for every user, cached
 * in app-private storage, and matched entirely on-device. The only other
 * network traffic is the background map tiles, which osmdroid fetches by tile
 * coordinate (offline tiles are a separate, later stage).
 *
 * Foreground location only — no ACCESS_BACKGROUND_LOCATION.
 */
class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        configureOsmdroid(applicationContext)
        setContent {
            MaterialTheme {
                KatydidScreen()
            }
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

@Composable
fun KatydidScreen() {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()

    var locationGranted by remember { mutableStateOf(hasLocationPermission(context)) }
    var providerEnabled by remember { mutableStateOf(hasLocationProvider(context)) }

    /** Latest fix. Stays in this process: never serialised, never transmitted. */
    var userLocation by remember { mutableStateOf<Location?>(null) }

    // Bumped to ask the map for a fresh fix + re-centre.
    var locateRequest by remember { mutableIntStateOf(0) }

    val dataset = remember { CameraDatasetRepository(context.applicationContext) }

    // Local match results, recomputed off the main thread.
    var nearestMeters by remember { mutableStateOf<Double?>(null) }
    var visibleCameras by remember { mutableStateOf<List<SurveillanceCamera>>(emptyList()) }
    var matchedIndex by remember { mutableStateOf<CameraIndex?>(null) }
    var lastMatchLat by remember { mutableStateOf(Double.NaN) }
    var lastMatchLon by remember { mutableStateOf(Double.NaN) }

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
    LaunchedEffect(userLocation, index) {
        val fix = userLocation
        val current = index
        if (fix == null || current == null) {
            nearestMeters = null
            visibleCameras = emptyList()
            return@LaunchedEffect
        }
        val indexChanged = current !== matchedIndex
        val moved = if (indexChanged || lastMatchLat.isNaN()) {
            Double.MAX_VALUE
        } else {
            metersBetween(lastMatchLat, lastMatchLon, fix.latitude, fix.longitude)
        }
        if (moved < Tuning.REMATCH_AFTER_MOVE_METERS) return@LaunchedEffect

        val outcome = withContext(Dispatchers.Default) {
            val nearest = current.nearestMeters(
                fix.latitude,
                fix.longitude,
                Tuning.NEAREST_SEARCH_METERS,
            )
            val drawn = current.within(
                fix.latitude,
                fix.longitude,
                Tuning.MARKER_RADIUS_METERS,
                Tuning.MARKER_LIMIT,
            )
            nearest to drawn
        }
        nearestMeters = outcome.first
        visibleCameras = outcome.second
        matchedIndex = current
        lastMatchLat = fix.latitude
        lastMatchLon = fix.longitude
    }

    /** Locate-me: fresh fix, clean re-centre, and a dataset refresh if due. */
    val locateMe: () -> Unit = {
        providerEnabled = hasLocationProvider(context)
        if (!locationGranted) {
            requestPermission()
        } else {
            locateRequest++
            dataset.ensureReady(scope)
        }
    }

    val ageDays = remember(dataset.updatedAt) {
        dataset.updatedAt.takeIf { it > 0L }?.let {
            TimeUnit.MILLISECONDS.toDays(System.currentTimeMillis() - it)
        }
    }

    val banner = remember(userLocation, index, nearestMeters, dataset.isWorking, dataset.lastError, ageDays) {
        resolveBanner(
            user = userLocation,
            index = index,
            nearestMeters = nearestMeters,
            downloading = dataset.isWorking,
            error = dataset.lastError,
            ageDays = ageDays,
        )
    }

    // Haptics on escalation only. Effects do not subscribe to snapshot reads,
    // so holding the previous level in state here cannot loop recomposition.
    val vibrator = remember { Haptics.vibratorOf(context) }
    val previousLevel = remember { mutableStateOf(AlertLevel.UNKNOWN) }
    LaunchedEffect(banner.level) {
        val before = previousLevel.value
        previousLevel.value = banner.level
        if (banner.level.ordinal > before.ordinal) {
            Haptics.pulseFor(vibrator, banner.level)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .safeDrawingPadding(),
    ) {
        ProximityBanner(banner)
        Box(modifier = Modifier.weight(1f)) {
            OsmMap(
                locationGranted = locationGranted,
                locateRequest = locateRequest,
                cameras = visibleCameras,
                onLocation = { userLocation = it },
                modifier = Modifier.fillMaxSize(),
            )

            GpsStatusPill(
                locationGranted = locationGranted,
                providerEnabled = providerEnabled,
                hasFix = userLocation != null,
                onRetry = locateMe,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = 8.dp),
            )

            MapAttribution(
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .padding(4.dp),
            )

            // Bottom-right, lifted clear of the attribution strip.
            LocateMeButton(
                onClick = locateMe,
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(end = 16.dp, bottom = 32.dp),
            )
        }
    }
}

/**
 * The Stage 1 banner, now driven by proximity. Colour fades between states so
 * a change reads as a transition rather than a flash.
 */
@Composable
private fun ProximityBanner(state: BannerState) {
    val color by animateColorAsState(targetValue = state.color, label = "bannerColor")
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(96.dp)
            .background(color),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
            modifier = Modifier.padding(horizontal = 16.dp),
        ) {
            Text(
                text = state.headline,
                color = Tuning.BannerText,
                fontSize = if (state.level == AlertLevel.CLEAR) 40.sp else 26.sp,
                fontWeight = FontWeight.Bold,
                textAlign = TextAlign.Center,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = state.detail,
                color = Tuning.BannerText.copy(alpha = 0.85f),
                fontSize = 12.sp,
                textAlign = TextAlign.Center,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** Required OpenStreetMap attribution — must stay visible over the map. */
@Composable
private fun MapAttribution(modifier: Modifier = Modifier) {
    Text(
        text = "Map data © OpenStreetMap contributors",
        color = Color.Black,
        fontSize = 11.sp,
        modifier = modifier
            .background(Color(0xCCFFFFFF))
            .padding(horizontal = 6.dp, vertical = 3.dp),
    )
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
private fun LocateMeButton(onClick: () -> Unit, modifier: Modifier = Modifier) {
    SmallFloatingActionButton(
        onClick = onClick,
        containerColor = Color.White,
        contentColor = Tuning.GreenBanner,
        modifier = modifier.semantics { contentDescription = "Locate me" },
    ) {
        // Drawn rather than imported so we add no material-icons-extended dependency.
        Canvas(modifier = Modifier.size(22.dp)) {
            val stroke = 2.dp.toPx()
            val half = size.minDimension / 2f
            val center = Offset(size.width / 2f, size.height / 2f)
            val tick = half * 0.3f
            drawCircle(
                color = Tuning.GreenBanner,
                radius = half * 0.55f,
                center = center,
                style = Stroke(width = stroke),
            )
            drawCircle(color = Tuning.GreenBanner, radius = stroke * 0.9f, center = center)
            drawLine(Tuning.GreenBanner, Offset(center.x, 0f), Offset(center.x, tick), stroke)
            drawLine(
                Tuning.GreenBanner,
                Offset(center.x, size.height - tick),
                Offset(center.x, size.height),
                stroke,
            )
            drawLine(Tuning.GreenBanner, Offset(0f, center.y), Offset(tick, center.y), stroke)
            drawLine(
                Tuning.GreenBanner,
                Offset(size.width - tick, center.y),
                Offset(size.width, center.y),
                stroke,
            )
        }
    }
}

/**
 * Forwards every fix up to Compose while leaving osmdroid's own follow
 * behaviour untouched.
 */
private class ReportingLocationOverlay(
    provider: GpsMyLocationProvider,
    private val map: MapView,
    private val onFix: (Location) -> Unit,
) : MyLocationNewOverlay(provider, map) {

    override fun onLocationChanged(location: Location?, source: IMyLocationProvider?) {
        super.onLocationChanged(location, source)
        // Arrives on a provider thread; hop to the main thread before touching
        // Compose state.
        if (location != null) map.post { onFix(location) }
    }
}

@Composable
private fun OsmMap(
    locationGranted: Boolean,
    locateRequest: Int,
    cameras: List<SurveillanceCamera>,
    onLocation: (Location) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val density = LocalDensity.current.density
    val currentOnLocation by rememberUpdatedState(onLocation)

    val mapView = remember {
        MapView(context).apply {
            setTileSource(TileSourceFactory.MAPNIK)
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

            // osmdroid draws its own attribution-free tiles; ours is the Compose overlay.
            controller.setZoom(Tuning.INITIAL_ZOOM)
        }
    }

    val cameraOverlay = remember { CameraMarkersOverlay(density) }

    val locationOverlay = remember {
        ReportingLocationOverlay(GpsMyLocationProvider(context), mapView) {
            currentOnLocation(it)
        }
    }

    // Cameras go in beneath the location overlay so the "you are here" marker
    // is never hidden under a camera dot.
    DisposableEffect(mapView) {
        if (!mapView.overlays.contains(cameraOverlay)) {
            mapView.overlays.add(0, cameraOverlay)
        }
        onDispose { mapView.overlays.remove(cameraOverlay) }
    }

    LaunchedEffect(cameras) {
        cameraOverlay.cameras = cameras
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
            mapView.post { smoothRecenter(mapView, fix.latitude, fix.longitude) }
        }
        // A cached fix is available immediately; centre on it rather than
        // waiting for the next provider callback.
        locationOverlay.myLocation?.let { fix ->
            smoothRecenter(mapView, fix.latitude, fix.longitude)
        }
        mapView.invalidate()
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
