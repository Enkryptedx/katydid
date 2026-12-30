package com.katydid.screentest

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.width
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
import kotlinx.coroutines.delay

/** The one screen: what to do, a Start button, and the last results. */
class MainActivity : ComponentActivity() {

    private val askPermissions =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { MaterialTheme { Screen(onAsk = { askPermissions.launch(needed()) }) } }
    }

    private fun needed(): Array<String> = buildList {
        add(Manifest.permission.BLUETOOTH_SCAN)
        add(Manifest.permission.ACCESS_FINE_LOCATION)
        add(Manifest.permission.ACCESS_COARSE_LOCATION)
        if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.POST_NOTIFICATIONS)
    }.toTypedArray()
}

private val Ink = Color(0xFFE9EFE9)
private val Faint = Color(0xFF9FB09F)
private val Panel = Color(0xFF14201A)
private val Back = Color(0xFF0B120E)

@Composable
private fun Screen(onAsk: () -> Unit) {
    val context = LocalContext.current
    var charging by remember { mutableStateOf(isCharging(context)) }
    var running by remember { mutableStateOf(ScreenTestService.running) }
    var status by remember { mutableStateOf(ScreenTestService.statusLine) }
    var last by remember { mutableStateOf(ResultsStore.load(context)) }

    LaunchedEffect(Unit) {
        while (true) {
            charging = isCharging(context)
            running = ScreenTestService.running
            status = ScreenTestService.statusLine
            ScreenTestService.lastFinished?.let { last = it }
            if (!running) last = ResultsStore.load(context) ?: last
            delay(1000)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Back)
            // Without this the title is drawn under the status bar and the
            // clock sits on top of the first word.
            .windowInsetsPadding(WindowInsets.systemBars)
            .verticalScroll(rememberScrollState())
            .padding(18.dp),
    ) {
        Text(
            "Katydid Screen Test",
            color = Ink,
            fontSize = 22.sp,
            fontWeight = FontWeight.Bold,
        )
        Spacer(Modifier.height(4.dp))
        Text(
            "Measures what this phone can hear with the screen off. " +
                "Numbers only - it saves no addresses, no names and no location.",
            color = Faint,
            fontSize = 13.sp,
        )
        Spacer(Modifier.height(14.dp))

        Panel {
            Text("What to do", color = Ink, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(6.dp))
            Text(
                "Unplug the phone. Put a tracker right on top of it. Tap Start, then turn " +
                    "the screen off when it asks. It buzzes when it is done.",
                color = Ink,
                fontSize = 14.sp,
            )
            Spacer(Modifier.height(8.dp))
            Text(
                "The whole run takes about 13 minutes of listening, plus however long it " +
                    "waits for the screen.",
                color = Faint,
                fontSize = 12.5.sp,
            )
        }

        if (charging) {
            Spacer(Modifier.height(12.dp))
            Panel(tint = Color(0xFF2A1F10)) {
                Text(
                    "The phone is plugged in.",
                    color = Color(0xFFFFC46B),
                    fontSize = 14.5.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    "Please unplug it before you start. On charge, Android keeps the phone " +
                        "awake and gives it more leeway, so the numbers would be better " +
                        "than real life.",
                    color = Color(0xFFE6D3B0),
                    fontSize = 13.sp,
                )
            }
        }

        Spacer(Modifier.height(14.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Button(
                onClick = {
                    onAsk()
                    context.startForegroundService(
                        Intent(context, ScreenTestService::class.java)
                            .setAction(ScreenTestService.ACTION_START),
                    )
                },
                enabled = !running,
            ) { Text(if (running) "Running" else "Start") }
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
        if (running && status.isNotEmpty()) {
            Spacer(Modifier.height(8.dp))
            Text(status, color = Color(0xFF7FE3A1), fontSize = 13.5.sp)
        }

        Spacer(Modifier.height(18.dp))
        Results(last)
    }
}

@Composable
private fun Panel(tint: Color = com.katydid.screentest.Panel, body: @Composable () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(tint)
            .padding(14.dp),
    ) { body() }
}

@Composable
private fun Results(run: RunResults?) {
    if (run == null) {
        Text("No run yet.", color = Faint, fontSize = 14.sp)
        return
    }
    Text("Results", color = Ink, fontSize = 17.sp, fontWeight = FontWeight.Bold)
    Spacer(Modifier.height(2.dp))
    Text(
        "${run.phoneModel} · Android ${run.androidRelease} (API ${run.sdkInt}) · " +
            "battery saver ${if (run.batterySaverOn) "ON" else "off"} · " +
            "battery used ${run.batteryUsedPercent}%",
        color = Faint,
        fontSize = 12.sp,
    )
    run.filterCaveat?.let {
        Spacer(Modifier.height(6.dp))
        Text(it, color = Color(0xFFFFC46B), fontSize = 12.5.sp)
    }
    Spacer(Modifier.height(8.dp))

    Row(modifier = Modifier.fillMaxWidth()) {
        HeadCell("Step", 34f)
        HeadCell("Heard", 16f)
        HeadCell("Yours", 14f)
        HeadCell("Devices", 19f)
        HeadCell("Gap s", 17f)
    }
    Spacer(Modifier.height(4.dp))
    run.steps.forEach { step ->
        Row(modifier = Modifier.fillMaxWidth().padding(vertical = 5.dp)) {
            Column(modifier = Modifier.weight(34f)) {
                Text("${step.number}. ${step.title}", color = Ink, fontSize = 12.sp)
                val tag = when (step.outcome) {
                    StepOutcome.COMPLETED -> if (step.heardNothing) "heard nothing" else null
                    StepOutcome.INTERRUPTED -> "interrupted"
                    StepOutcome.FAILED -> "could not run"
                    StepOutcome.NOT_RUN -> "not run"
                }
                tag?.let {
                    Text(
                        it,
                        color = if (step.outcome == StepOutcome.COMPLETED) Faint else Color(0xFFFFC46B),
                        fontSize = 11.sp,
                    )
                }
            }
            Cell(if (step.heardNothing) "none" else "${step.results}", 16f)
            Cell("${step.trackerResults}", 14f)
            Cell("${step.distinctDevices}", 19f)
            Cell("${step.longestSilentGapSeconds}", 17f)
        }
    }
    val notes = run.steps.mapNotNull { s -> s.note?.let { "${s.number}. $it" } }
    if (notes.isNotEmpty()) {
        Spacer(Modifier.height(10.dp))
        notes.forEach {
            Text(it, color = Faint, fontSize = 11.5.sp)
            Spacer(Modifier.height(3.dp))
        }
    }
}

@Composable
private fun RowScope.HeadCell(text: String, share: Float) {
    Text(
        text,
        color = Faint,
        fontSize = 11.sp,
        fontWeight = FontWeight.SemiBold,
        maxLines = 1,
        modifier = Modifier.weight(share),
    )
}

@Composable
private fun RowScope.Cell(text: String, share: Float) {
    Text(text, color = Ink, fontSize = 13.sp, maxLines = 1, modifier = Modifier.weight(share))
}

private fun isCharging(context: Context): Boolean {
    val status = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        ?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0
    return status != 0
}
