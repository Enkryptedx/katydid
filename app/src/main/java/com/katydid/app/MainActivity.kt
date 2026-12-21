package com.katydid.app

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.location.LocationManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import org.osmdroid.config.Configuration
import org.osmdroid.tileprovider.tilesource.TileSourceFactory
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.mylocation.GpsMyLocationProvider
import org.osmdroid.views.overlay.mylocation.MyLocationNewOverlay
import java.io.File

/**
 * Katydid V1 — Stage 2.
 *
 * Green "Clear" banner on top, full-screen OpenStreetMap (osmdroid) below,
 * centered on the user's current location. A "Locate me" button re-centers on
 * demand, and a status pill reports GPS state instead of leaving the user
 * staring at the world map.
 *
 * Foreground location only — no ACCESS_BACKGROUND_LOCATION. Zero retention:
 * nothing is stored or transmitted except the map tiles osmdroid fetches.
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

    var locationGranted by remember { mutableStateOf(hasLocationPermission(context)) }
    var providerEnabled by remember { mutableStateOf(hasLocationProvider(context)) }
    var hasFix by remember { mutableStateOf(false) }

    // Bumped to ask the map for a fresh fix + re-centre. Any change re-runs the
    // effect in OsmMap, so one counter serves both the button and the retry pill.
    var locateRequest by remember { mutableIntStateOf(0) }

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
    }

    // The user can grant the permission or switch Location on from system
    // settings while we are backgrounded; re-read both on every resume so the
    // pill never reports a stale "unavailable".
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

    /** Fresh-fix request. Re-prompts first if we still have no permission. */
    val locateMe: () -> Unit = {
        providerEnabled = hasLocationProvider(context)
        if (!locationGranted) {
            requestPermission()
        } else {
            hasFix = false
            locateRequest++
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .safeDrawingPadding(),
    ) {
        ClearBanner()
        Box(modifier = Modifier.weight(1f)) {
            OsmMap(
                locationGranted = locationGranted,
                locateRequest = locateRequest,
                onFix = { hasFix = true },
                modifier = Modifier.fillMaxSize(),
            )

            GpsStatusPill(
                locationGranted = locationGranted,
                providerEnabled = providerEnabled,
                hasFix = hasFix,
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

/** Stage 1 banner, kept as a top band. Stage 3 will drive its state. */
@Composable
private fun ClearBanner() {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(96.dp)
            .background(ClearGreen),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = "Clear",
            color = Color.White,
            fontSize = 40.sp,
            fontWeight = FontWeight.Bold,
            textAlign = TextAlign.Center,
        )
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
        contentColor = ClearGreen,
        modifier = modifier.semantics { contentDescription = "Locate me" },
    ) {
        // Drawn rather than imported so we add no material-icons-extended dependency.
        Canvas(modifier = Modifier.size(22.dp)) {
            val stroke = 2.dp.toPx()
            val half = size.minDimension / 2f
            val center = Offset(size.width / 2f, size.height / 2f)
            val tick = half * 0.3f
            drawCircle(
                color = ClearGreen,
                radius = half * 0.55f,
                center = center,
                style = Stroke(width = stroke),
            )
            drawCircle(color = ClearGreen, radius = stroke * 0.9f, center = center)
            drawLine(ClearGreen, Offset(center.x, 0f), Offset(center.x, tick), stroke)
            drawLine(ClearGreen, Offset(center.x, size.height - tick), Offset(center.x, size.height), stroke)
            drawLine(ClearGreen, Offset(0f, center.y), Offset(tick, center.y), stroke)
            drawLine(ClearGreen, Offset(size.width - tick, center.y), Offset(size.width, center.y), stroke)
        }
    }
}

@Composable
private fun OsmMap(
    locationGranted: Boolean,
    locateRequest: Int,
    onFix: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val currentOnFix by rememberUpdatedState(onFix)

    val mapView = remember {
        MapView(context).apply {
            setTileSource(TileSourceFactory.MAPNIK)
            setMultiTouchControls(true)
            // osmdroid draws its own attribution-free tiles; ours is the Compose overlay.
            controller.setZoom(4.0)
        }
    }

    val locationOverlay = remember {
        MyLocationNewOverlay(GpsMyLocationProvider(context), mapView)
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
                currentOnFix()
                mapView.controller.setZoom(17.0)
                mapView.controller.animateTo(fix)
            }
        }
        // A cached fix is available immediately; centre on it rather than
        // waiting for the next provider callback.
        locationOverlay.myLocation?.let { fix ->
            currentOnFix()
            mapView.controller.setZoom(17.0)
            mapView.controller.animateTo(fix)
        }
        mapView.invalidate()
    }

    AndroidView(
        factory = { mapView },
        modifier = modifier,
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

private val ClearGreen = Color(0xFF1B8E3C)
