package com.katydid.screentest

import android.Manifest
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.location.LocationManager
import android.os.BatteryManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import kotlinx.coroutines.delay

/**
 * The one screen: what to do, a Start button, and the last results.
 *
 * The Start button does **not** start the service. On Android 14 and later a
 * foreground service with the location or connectedDevice type throws
 * SecurityException if its permissions are not already granted, so starting
 * one in the same breath as asking for them crashes on the very first tap of a
 * fresh install. The service is started only from the permission **result**,
 * and only when the ones it actually needs came back granted.
 */
class MainActivity : ComponentActivity() {

    /** Set by the permission result, read by the screen. */
    private var refusal by mutableStateOf<String?>(null)

    private val askPermissions =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { granted ->
            val scan = granted[Manifest.permission.BLUETOOTH_SCAN] == true ||
                hasPermission(Manifest.permission.BLUETOOTH_SCAN)
            val fine = granted[Manifest.permission.ACCESS_FINE_LOCATION] == true ||
                hasPermission(Manifest.permission.ACCESS_FINE_LOCATION)
            val coarse = granted[Manifest.permission.ACCESS_COARSE_LOCATION] == true ||
                hasPermission(Manifest.permission.ACCESS_COARSE_LOCATION)

            refusal = when {
                !scan && !fine -> "Nearby devices and precise location are both needed. " +
                    "Without them the scan cannot run at all."
                !scan -> "Nearby devices permission is missing, so there is nothing to scan with."
                // Approximate is not enough: a BLE scan with only coarse
                // location returns nothing on most phones, which would look
                // like a quiet radio rather than a missing permission.
                !fine && coarse -> "Only approximate location was allowed. This test needs " +
                    "precise location, or the scan returns nothing and the result would be " +
                    "a lie about the radio."
                !fine -> "Precise location is missing, so the scan would return nothing."
                else -> null
            }
            if (refusal == null) startRun()
        }

    private fun hasPermission(name: String) =
        ContextCompat.checkSelfPermission(this, name) == PackageManager.PERMISSION_GRANTED

    private fun startRun() {
        startForegroundService(
            Intent(this, ScreenTestService::class.java)
                .setAction(ScreenTestService.ACTION_START),
        )
    }

    /** What the radios are doing, checked before anything is asked for. */
    private fun radioProblem(): String? {
        val bluetoothOn = (getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)
            ?.adapter?.isEnabled == true
        val locationOn = (getSystemService(Context.LOCATION_SERVICE) as? LocationManager)
            ?.isLocationEnabled == true
        return when {
            !bluetoothOn && !locationOn -> "Bluetooth and Location are both switched off. " +
                "Turn both on first - this app never switches them on for you."
            !bluetoothOn -> "Bluetooth is switched off. Turn it on first."
            !locationOn -> "Location is switched off. Android will not return scan results " +
                "without it, even with permission granted."
            else -> null
        }
    }

    private fun onStartTapped() {
        refusal = radioProblem()
        if (refusal != null) return
        if (hasPermission(Manifest.permission.BLUETOOTH_SCAN) &&
            hasPermission(Manifest.permission.ACCESS_FINE_LOCATION)
        ) {
            startRun()
            return
        }
        askPermissions.launch(needed())
    }

    private fun needed(): Array<String> = buildList {
        add(Manifest.permission.BLUETOOTH_SCAN)
        add(Manifest.permission.ACCESS_FINE_LOCATION)
        add(Manifest.permission.ACCESS_COARSE_LOCATION)
        if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.POST_NOTIFICATIONS)
    }.toTypedArray()

    override fun onResume() {
        super.onResume()
        ScreenTestService.appInForeground = true
    }

    override fun onPause() {
        super.onPause()
        ScreenTestService.appInForeground = false
        restoreBrightness()
    }

    private fun restoreBrightness() {
        window.attributes = window.attributes.apply {
            screenBrightness = android.view.WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
        }
    }

    /** Step 6 asks for the dimmest the phone allows; afterwards it is put back. */
    private fun applyDim(dim: Boolean) {
        window.attributes = window.attributes.apply {
            screenBrightness = if (dim) 0.01f
            else android.view.WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme {
                Screen(
                    onStart = { onStartTapped() },
                    refusal = refusal,
                    onDim = { applyDim(it) },
                )
            }
        }
    }
}

private val Ink = Color(0xFFE9EFE9)
private val Faint = Color(0xFF9FB09F)
private val PanelFill = Color(0xFF14201A)
private val Back = Color(0xFF0B120E)
private val Warn = Color(0xFFFFC46B)

@Composable
private fun Screen(onStart: () -> Unit, refusal: String?, onDim: (Boolean) -> Unit) {
    val context = LocalContext.current
    var charging by remember { mutableStateOf(isCharging(context)) }
    var running by remember { mutableStateOf(ScreenTestService.running) }
    var status by remember { mutableStateOf(ScreenTestService.statusLine) }
    var waiting by remember { mutableStateOf(ScreenTestService.waitingFor) }
    var last by remember { mutableStateOf(ResultsStore.load(context)) }

    LaunchedEffect(Unit) {
        while (true) {
            charging = isCharging(context)
            running = ScreenTestService.running
            status = ScreenTestService.statusLine
            waiting = ScreenTestService.waitingFor
            onDim(ScreenTestService.wantsDim)
            ScreenTestService.lastFinished?.let { last = it }
            if (!running) last = ResultsStore.load(context) ?: last
            delay(1000)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Back)
            .windowInsetsPadding(WindowInsets.systemBars)
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
    ) {
        Text("Katydid Screen Test", color = Ink, fontSize = 21.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(3.dp))
        Text(
            "Measures what this phone can hear with the screen off. Numbers only - " +
                "it saves no addresses, no names and no location.",
            color = Faint,
            fontSize = 12.5.sp,
        )
        Spacer(Modifier.height(12.dp))

        Panel {
            Text("What to do", color = Ink, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(5.dp))
            Text(
                "Unplug the phone. Put a tracker right on top of it. Tap Start, then turn " +
                    "the screen off when it asks. It buzzes when it is done.",
                color = Ink,
                fontSize = 13.5.sp,
            )
        }

        if (charging) {
            Spacer(Modifier.height(10.dp))
            Panel(Color(0xFF2A1F10)) {
                Text("The phone is plugged in.", color = Warn, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(3.dp))
                Text(
                    "Please unplug it first. On charge Android keeps the phone awake and " +
                        "gives it more leeway, so the numbers would be better than real life.",
                    color = Color(0xFFE6D3B0),
                    fontSize = 12.5.sp,
                )
            }
        }

        refusal?.let {
            Spacer(Modifier.height(10.dp))
            Panel(Color(0xFF2A1010)) {
                Text("Cannot start", color = Warn, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(3.dp))
                Text(it, color = Color(0xFFF0CFCF), fontSize = 12.5.sp)
            }
        }

        Spacer(Modifier.height(12.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Button(onClick = onStart, enabled = !running) {
                Text(if (running) "Running" else "Start")
            }
            Spacer(Modifier.width(10.dp))
            if (running) {
                Button(onClick = {
                    context.startService(
                        Intent(context, ScreenTestService::class.java)
                            .setAction(ScreenTestService.ACTION_STOP),
                    )
                }) { Text("Stop") }
            }
        }
        if (running) {
            Spacer(Modifier.height(7.dp))
            Text(status, color = Color(0xFF7FE3A1), fontSize = 13.sp)
            if (waiting.isNotEmpty()) {
                Spacer(Modifier.height(3.dp))
                Text(waiting, color = Warn, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
            }
        }

        Spacer(Modifier.height(14.dp))
        Results(last)
    }
}

@Composable
private fun Panel(tint: Color = PanelFill, body: @Composable () -> Unit) {
    Column(modifier = Modifier.fillMaxWidth().background(tint).padding(12.dp)) { body() }
}

@Composable
private fun Results(run: RunResults?) {
    if (run == null) {
        Text("No run yet.", color = Faint, fontSize = 13.5.sp)
        return
    }
    Text("Results", color = Ink, fontSize = 16.sp, fontWeight = FontWeight.Bold)
    Spacer(Modifier.height(3.dp))

    // The one line that answers the question, built from the numbers only.
    Text(run.summary, color = Color(0xFF7FE3A1), fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
    Spacer(Modifier.height(5.dp))

    Text(
        "${run.phoneModel} · Android ${run.androidRelease} (API ${run.sdkInt}) · " +
            "saver ${if (run.batterySaverOn) "ON" else "off"} · battery ${run.batteryUsedPercent}%",
        color = Faint,
        fontSize = 11.sp,
    )
    if (run.trackerChosen) {
        Text(
            "Your tracker: ${run.trackerTypeLabel}, ${run.trackerRssi} dBm, " +
                "heard ${run.trackerSightings}x in step 1",
            color = Faint,
            fontSize = 11.sp,
        )
    }
    if (run.trackerTooWeak) {
        Spacer(Modifier.height(3.dp))
        Text(MOVE_CLOSER, color = Warn, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold)
    }
    run.filterCaveat?.let {
        Spacer(Modifier.height(3.dp))
        Text(it, color = Warn, fontSize = 11.5.sp)
    }
    Spacer(Modifier.height(7.dp))

    Row(modifier = Modifier.fillMaxWidth()) {
        HeadCell("Step", 36f)
        HeadCell("Heard", 15f)
        HeadCell("Yours", 14f)
        HeadCell("Same", 13f)
        HeadCell("Dev", 11f)
        HeadCell("Gap", 11f)
    }
    run.steps.forEach { step ->
        Row(
            modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(36f)) {
                Text("${step.number}. ${step.title}", color = Ink, fontSize = 11.sp, maxLines = 2)
                val tag = when (step.outcome) {
                    StepOutcome.COMPLETED -> if (step.heardNothing) "heard nothing" else null
                    StepOutcome.INTERRUPTED -> "interrupted"
                    StepOutcome.FAILED -> "could not run"
                    StepOutcome.NOT_RUN -> "not run"
                }
                tag?.let {
                    Text(
                        it,
                        color = if (step.outcome == StepOutcome.COMPLETED) Faint else Warn,
                        fontSize = 10.sp,
                    )
                }
            }
            Cell(if (step.heardNothing) "none" else "${step.results}", 15f)
            Cell("${step.trackerResults}", 14f)
            Cell("${step.sameTypeResults}", 13f)
            Cell("${step.distinctDevices}", 11f)
            Cell("${step.longestSilentGapSeconds}", 11f)
        }
    }
    val notes = run.steps.mapNotNull { s -> s.note?.let { "${s.number}. $it" } }
    if (notes.isNotEmpty()) {
        Spacer(Modifier.height(6.dp))
        notes.forEach {
            Text(it, color = Faint, fontSize = 10.5.sp)
        }
    }
    Spacer(Modifier.height(4.dp))
    Text(
        "Same = same IDs and signal, different address. Dev = different devices. Gap = " +
            "longest silence, seconds.",
        color = Faint,
        fontSize = 10.sp,
    )
}

@Composable
private fun RowScope.HeadCell(text: String, share: Float) {
    Text(
        text,
        color = Faint,
        fontSize = 10.5.sp,
        fontWeight = FontWeight.SemiBold,
        maxLines = 1,
        modifier = Modifier.weight(share),
    )
}

@Composable
private fun RowScope.Cell(text: String, share: Float) {
    Text(text, color = Ink, fontSize = 12.sp, maxLines = 1, modifier = Modifier.weight(share))
}

private fun isCharging(context: Context): Boolean {
    val status = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        ?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0
    return status != 0
}
