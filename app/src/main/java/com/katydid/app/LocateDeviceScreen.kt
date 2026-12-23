package com.katydid.app

import android.os.Vibrator
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay

/**
 * The full-screen "find this device" view.
 *
 * ## What this screen promises, and what it refuses to
 *
 * It promises one thing: whether the chosen device's signal is getting
 * stronger or weaker as the user moves. That is genuinely useful — it is the
 * children's hot/cold game, and it converges on a hidden transmitter
 * surprisingly well.
 *
 * It refuses to imply anything about *direction*. There is no arrow, no
 * compass rose, no bearing, no "it's 4 metres that way", and the device is
 * never drawn at a point on the map. A phone has one omnidirectional antenna
 * per radio and no way to derive a bearing from it, so any of those would be
 * a fabrication. The instruction line on screen says this in plain words
 * rather than leaving the user to infer it from an absence.
 *
 * ## Why it looks like a thermometer
 *
 * Because that is what it is. A vertical bar that rises and falls, coloured
 * cold-blue through amber to hot-red, maps onto "warmer / colder" with no
 * explanation needed and — crucially — carries no directional suggestion at
 * all. An arrow or a radar sweep would both be lies in the shape of a widget.
 *
 * Readings arrive already smoothed (see [ProximitySmoother]); the bar is then
 * animated between them so it glides rather than stepping.
 */
@Composable
fun LocateDeviceScreen(
    target: LocateTarget,
    reading: LocateReading?,
    vibrator: Vibrator?,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    // On by default: the whole point of the haptic is that it works with the
    // phone at your side, and a user who taps "Find this" has asked to hunt.
    // Still a visible, one-tap toggle, because a buzzing phone is not always
    // welcome in the room you are searching.
    var buzz by remember { mutableStateOf(true) }

    // A reading that has gone stale keeps its last level rather than dropping
    // to the floor, so the bar never implies the device shot off into the
    // distance when in fact it just stopped advertising.
    val level = reading?.level ?: 0f
    val stale = reading?.stale == true
    val animatedLevel by animateFloatAsState(
        targetValue = level,
        animationSpec = tween(durationMillis = 320),
        label = "locateMeterLevel",
    )
    val meterColor = locateColorFor(level)

    LocateHaptics(
        enabled = buzz,
        vibrator = vibrator,
        level = level,
        quiet = stale || reading == null,
    )

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(Color(0xFF0B0F13)),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .safeDrawingPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp),
        ) {
            LocateTopBar(onClose = onClose)

            Spacer(modifier = Modifier.size(4.dp))

            // What it is. Kept at the top and never moved, so the screen still
            // says what it is hunting for once the signal drops out.
            TargetIdentity(target = target)

            Spacer(modifier = Modifier.size(18.dp))

            // The live part: Near/Medium/Far, the trend word, and the bar.
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ProximityMeter(
                    level = animatedLevel,
                    color = meterColor,
                    dimmed = stale || reading == null,
                )
                Spacer(modifier = Modifier.width(20.dp))
                Column(modifier = Modifier.weight(1f)) {
                    ClosenessHeadline(
                        reading = reading,
                        stale = stale,
                        color = meterColor,
                    )
                    Spacer(modifier = Modifier.size(10.dp))
                    TrendReadout(reading = reading, stale = stale)
                }
            }

            Spacer(modifier = Modifier.size(20.dp))

            InstructionCard()

            Spacer(modifier = Modifier.size(10.dp))

            BuzzToggle(enabled = buzz, onToggle = { buzz = !buzz })

            if (target.kind == RadioKind.WIFI) {
                Spacer(modifier = Modifier.size(10.dp))
                WifiPaceNote()
            }

            Spacer(modifier = Modifier.size(10.dp))

            HonestyNote(target = target, reading = reading)

            Spacer(modifier = Modifier.size(28.dp))
        }
    }
}

/**
 * Back control plus title.
 *
 * A wide tap target on the left rather than a bare chevron: this screen is
 * used while walking, which is the worst possible time to need precision.
 */
@Composable
private fun LocateTopBar(onClose: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 10.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .clip(RoundedCornerShape(10.dp))
                .background(Color(0xFF1A222A))
                .clickable { onClose() }
                .padding(horizontal = 12.dp, vertical = 10.dp),
        ) {
            Text(text = "‹", color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.Bold)
            Spacer(modifier = Modifier.width(7.dp))
            Text(text = "Back", color = Color.White, fontSize = 14.sp)
        }
        Spacer(modifier = Modifier.width(12.dp))
        Text(
            text = "Find this device",
            color = Color.White.copy(alpha = 0.55f),
            fontSize = 13.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** Label, advertised name, which radio heard it, and the short address. */
@Composable
private fun TargetIdentity(target: LocateTarget) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(if (target.flagged) Color(0xFF241518) else Color(0xFF151B21))
            .padding(horizontal = 12.dp, vertical = 11.dp),
    ) {
        Text(
            text = target.label,
            color = if (target.flagged) Color(0xFFFF9FA8) else Color.White,
            fontSize = 17.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        target.name?.let { name ->
            Spacer(modifier = Modifier.size(2.dp))
            Text(
                text = name,
                color = Color.White.copy(alpha = 0.8f),
                fontSize = 13.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(modifier = Modifier.size(4.dp))
        Text(
            text = "${target.radioLabel} · ${target.shortId}",
            color = Color.White.copy(alpha = 0.45f),
            fontSize = 11.sp,
        )
        if (target.bestEffort) {
            Spacer(modifier = Modifier.size(4.dp))
            Text(
                text = "Best-effort match — a guess about what this is, not proof.",
                color = Tuning.AmberBanner,
                fontSize = 11.sp,
                lineHeight = 15.sp,
            )
        }
    }
}

/** Near / Medium / Far, big, from the smoothed reading. */
@Composable
private fun ClosenessHeadline(
    reading: LocateReading?,
    stale: Boolean,
    color: Color,
) {
    val headline = when {
        reading == null -> "Listening…"
        stale -> "Signal lost"
        else -> reading.closeness.label
    }
    Column {
        Text(
            text = headline.uppercase(),
            color = if (reading == null || stale) Color.White.copy(alpha = 0.55f) else color,
            fontSize = 30.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            text = when {
                reading == null -> "waiting for a broadcast"
                stale -> "not heard for a few seconds"
                else -> "approximate closeness"
            },
            color = Color.White.copy(alpha = 0.4f),
            fontSize = 11.sp,
        )
    }
}

/**
 * The warmer / colder line — the actual answer this screen exists to give.
 *
 * Coloured only for warmer and colder. "Holding steady" and "settling" stay
 * neutral grey on purpose: a colour there would suggest a verdict where there
 * is none.
 */
@Composable
private fun TrendReadout(reading: LocateReading?, stale: Boolean) {
    val trend = if (reading == null || stale) ProximityTrend.SETTLING else reading.trend
    val tint = when (trend) {
        ProximityTrend.WARMER -> Tuning.LocateHot
        ProximityTrend.COLDER -> Tuning.LocateCold
        else -> Color.White.copy(alpha = 0.5f)
    }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .clip(RoundedCornerShape(9.dp))
            .background(Color(0xFF151B21))
            .padding(horizontal = 10.dp, vertical = 8.dp),
    ) {
        Text(text = trend.glyph, color = tint, fontSize = 15.sp, fontWeight = FontWeight.Bold)
        Spacer(modifier = Modifier.width(8.dp))
        Text(
            text = trend.label,
            color = tint,
            fontSize = 15.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/**
 * The meter: a vertical bar that fills from the bottom as the signal rises.
 *
 * Drawn rather than composed from a progress indicator so the fill can be a
 * single solid colour that moves hot-to-cold with the level, which is what
 * makes it readable from arm's length at a glance.
 */
@Composable
private fun ProximityMeter(
    level: Float,
    color: Color,
    dimmed: Boolean,
) {
    Canvas(
        modifier = Modifier
            .width(64.dp)
            .height(232.dp),
    ) {
        val radius = CornerRadius(size.width / 2f, size.width / 2f)
        val inset = 3.dp.toPx()

        drawRoundRect(
            color = Tuning.LocateTrack,
            topLeft = Offset.Zero,
            size = size,
            cornerRadius = radius,
        )

        val innerWidth = size.width - inset * 2f
        val innerHeight = size.height - inset * 2f
        val fillHeight = (innerHeight * level.coerceIn(0f, 1f))
        if (fillHeight > 0f) {
            drawRoundRect(
                color = if (dimmed) color.copy(alpha = 0.35f) else color,
                topLeft = Offset(inset, inset + innerHeight - fillHeight),
                size = Size(innerWidth, fillHeight),
                cornerRadius = CornerRadius(innerWidth / 2f, innerWidth / 2f),
            )
        }

        // Gridlines at the Near and Medium boundaries, so the bar reads as a
        // scale with named bands rather than an unlabelled quantity.
        for (threshold in intArrayOf(Tuning.RSSI_NEAR_DBM, Tuning.RSSI_MEDIUM_DBM)) {
            val mark = meterLevel(threshold.toDouble())
            val y = inset + innerHeight - innerHeight * mark
            drawLine(
                color = Color.White.copy(alpha = 0.22f),
                start = Offset(inset + innerWidth * 0.2f, y),
                end = Offset(inset + innerWidth * 0.8f, y),
                strokeWidth = 1.2.dp.toPx(),
            )
        }

        drawRoundRect(
            color = Tuning.LocateTrackEdge,
            topLeft = Offset.Zero,
            size = size,
            cornerRadius = radius,
            style = androidx.compose.ui.graphics.drawscope.Stroke(width = 1.2.dp.toPx()),
        )
    }
}

/** The instruction, in the exact plain words the feature was specified in. */
@Composable
private fun InstructionCard() {
    Text(
        text = "Walk slowly and watch the meter. Move in the direction that makes it " +
            "“warmer.” Katydid can tell you if you're getting closer, not which " +
            "direction to face.",
        color = Color.White.copy(alpha = 0.78f),
        fontSize = 13.sp,
        lineHeight = 19.sp,
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(Color(0xFF151B21))
            .padding(horizontal = 12.dp, vertical = 11.dp),
    )
}

@Composable
private fun BuzzToggle(enabled: Boolean, onToggle: () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(Color(0xFF151B21))
            .clickable { onToggle() }
            .padding(horizontal = 12.dp, vertical = 11.dp),
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = "Buzz as it gets warmer",
                color = Color.White.copy(alpha = 0.85f),
                fontSize = 13.sp,
                fontWeight = FontWeight.Bold,
            )
            Text(
                text = "Pulses faster the stronger the signal, so you can hunt without " +
                    "staring at the screen. Stops when you leave this screen.",
                color = Color.White.copy(alpha = 0.5f),
                fontSize = 11.sp,
                lineHeight = 15.sp,
            )
        }
        Spacer(modifier = Modifier.width(10.dp))
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .clip(RoundedCornerShape(8.dp))
                .background(if (enabled) Tuning.LocateWarm else Color(0xFF222A32))
                .padding(horizontal = 12.dp, vertical = 7.dp),
        ) {
            Text(
                text = if (enabled) "On" else "Off",
                color = if (enabled) Color(0xFF1A1206) else Color.White.copy(alpha = 0.6f),
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
            )
        }
    }
}

/**
 * WiFi only: say the refresh rate out loud.
 *
 * A meter that steps once every half-minute looks broken unless the user is
 * told why. The platform limits an app to four scans per two minutes, and
 * Katydid is not going to pretend otherwise.
 */
@Composable
private fun WifiPaceNote() {
    Text(
        text = "This is a WiFi device, so the meter updates roughly every 30 seconds — " +
            "Android limits how often any app may scan WiFi. Expect it to step rather " +
            "than glide. Bluetooth devices update several times a second.",
        color = Tuning.AmberBanner,
        fontSize = 11.sp,
        lineHeight = 16.sp,
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(Color(0xFF1C1710))
            .padding(horizontal = 12.dp, vertical = 10.dp),
    )
}

/** The limits, kept on screen rather than hidden behind a tap. */
@Composable
private fun HonestyNote(target: LocateTarget, reading: LocateReading?) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(Color(0xFF12171C))
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        NoteLine(
            "Closeness is approximate. Walls, furniture, your own body and the device's " +
                "own transmit power all distort it — a strong far-away transmitter can " +
                "read closer than a weak nearby one.",
        )
        NoteLine(
            "There is no direction here. A phone radio measures strength, not bearing, " +
                "so Katydid will never point or place this device on the map.",
        )
        NoteLine("Still listen-only. Locating reads the same public broadcasts; it never connects or pairs.")
        NoteLine("Nothing is saved. This reading is live only and is gone when you leave.")
        reading?.let {
            Spacer(modifier = Modifier.size(2.dp))
            Text(
                text = "Smoothed signal ${it.smoothedRssi} dBm · ${it.samples} readings · " +
                    "${target.radioLabel} (not a distance)",
                color = Color.White.copy(alpha = 0.32f),
                fontSize = 10.sp,
                lineHeight = 14.sp,
            )
        }
    }
}

@Composable
private fun NoteLine(text: String) {
    Row {
        Text(text = "•", color = Color.White.copy(alpha = 0.4f), fontSize = 11.sp)
        Spacer(modifier = Modifier.width(6.dp))
        Text(
            text = text,
            color = Color.White.copy(alpha = 0.55f),
            fontSize = 11.sp,
            lineHeight = 15.sp,
        )
    }
}

/**
 * The pulse loop.
 *
 * Lives in a [LaunchedEffect] keyed on the toggle, so leaving the Locate view
 * cancels it by construction rather than by remembering to stop it — and the
 * [DisposableEffect] below additionally cancels anything already playing, so
 * the phone cannot be left buzzing on the way out.
 *
 * Level and quiet are read through [rememberUpdatedState] rather than being
 * effect keys: a key would restart the loop on every 200ms reading and the
 * pulse would never land. Reading the state inside the loop picks up the
 * latest value without restarting anything.
 */
@Composable
private fun LocateHaptics(
    enabled: Boolean,
    vibrator: Vibrator?,
    level: Float,
    quiet: Boolean,
) {
    val liveLevel by rememberUpdatedState(level)
    val liveQuiet by rememberUpdatedState(quiet)

    LaunchedEffect(enabled, vibrator) {
        if (!enabled || vibrator == null) return@LaunchedEffect
        while (true) {
            val current = liveLevel
            // A device we have stopped hearing must stop tapping out a signal
            // it no longer has, and a reading at the floor of the meter is not
            // worth a buzz either.
            if (liveQuiet || current < Tuning.LOCATE_HAPTIC_MIN_LEVEL) {
                delay(Tuning.LOCATE_HAPTIC_SLOWEST_MS)
            } else {
                Haptics.pulseLocateTick(vibrator)
                delay(locateTickIntervalMs(current))
            }
        }
    }

    DisposableEffect(vibrator) {
        onDispose { vibrator?.let { device -> runCatching { device.cancel() } } }
    }
}

/**
 * Cold-blue → amber → hot-red across the meter's range.
 *
 * Two linear segments rather than one, so the amber midpoint lands where
 * "Medium" does instead of being wherever a straight blue-to-red blend
 * happened to put a muddy purple.
 */
fun locateColorFor(level: Float): Color {
    val clamped = level.coerceIn(0f, 1f)
    return if (clamped <= 0.5f) {
        lerp(Tuning.LocateCold, Tuning.LocateWarm, clamped / 0.5f)
    } else {
        lerp(Tuning.LocateWarm, Tuning.LocateHot, (clamped - 0.5f) / 0.5f)
    }
}
