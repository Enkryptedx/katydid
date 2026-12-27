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
import androidx.compose.foundation.layout.ColumnScope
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
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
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
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import androidx.compose.foundation.border
import androidx.compose.material3.Icon
import androidx.compose.ui.res.painterResource
import android.os.SystemClock
import kotlin.math.roundToInt
import androidx.compose.ui.text.style.TextAlign
import com.katydid.app.design.Inter
import com.katydid.app.design.KatydidColors
import com.katydid.app.design.KatydidGhostButton
import com.katydid.app.design.KatydidPrimaryButton
import com.katydid.app.design.ProximityMeter
import com.katydid.app.design.SpaceGrotesk
import com.katydid.app.design.StatusChip
import com.katydid.app.design.ChipTone
import com.katydid.app.design.TrendPill
import com.katydid.app.design.katydidBackground


/**
 * The hot/cold hunting screen.
 *
 * ## The rule this screen exists under
 *
 * A phone radio measures **signal strength** and cannot measure **bearing**.
 * Everything here is built so that nothing implies otherwise: the meter is a
 * ring because a ring is a familiar "more or less", the caption says in plain
 * words that it cannot tell you a direction, and the instruction is to *walk
 * and watch the number move* — which is the only way a strength-only device
 * can actually find anything.
 *
 * ## Why the dBm figure is allowed here
 *
 * It is banned on the Scan screen, where it would be jargon crowding out the
 * one thing a passer-by needs to read. Here the user has deliberately entered
 * a hunting mode and the raw number genuinely helps them judge whether a step
 * made a difference, so it sits under the plain-language word rather than
 * replacing it.
 */
@Composable
fun LocateDeviceScreen(
    target: LocateTarget,
    reading: LocateReading?,
    vibrator: Vibrator?,
    onClose: () -> Unit,
    /** The user's own name for this device, when they have given one. */
    displayName: String? = null,
    modifier: Modifier = Modifier,
) {
    // On by default: the whole point of the haptic is that it works with the
    // phone at your side, and a user who taps "Find this" has asked to hunt.
    // Still a visible, one-tap toggle, because a buzzing phone is not always
    // welcome in the room you are searching.
    var buzz by remember { mutableStateOf(true) }

    // A reading that has gone stale keeps its last level rather than dropping
    // to the floor, so the meter never implies the device shot off into the
    // distance when in fact it just stopped advertising.
    val level = reading?.level ?: 0f
    // Judged against the radio that produced it: a WiFi target is scanned on
    // the platform's own throttle, so the BLE timeout would call it lost for
    // almost the whole gap between two perfectly good scans.
    val stale = reading?.staleFor(target.kind) == true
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
        // dBm, not the meter fill: the fill clamps at the ceiling, so a
        // level-based gain check would go blind in the last few feet.
        smoothedRssi = reading?.smoothedRssi,
        trend = reading?.trend,
        quiet = stale || reading == null,
    )

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(katydidBackground),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .safeDrawingPadding(),
        ) {
            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp),
            ) {
                LocateTopBar(onClose = onClose)

                Spacer(modifier = Modifier.size(14.dp))

                // What it is. Kept at the top and never moved, so the screen
                // still says what it is hunting for once the signal drops out.
                TargetIdentityCard(target = target, displayName = displayName)

                Spacer(modifier = Modifier.size(18.dp))

                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    TrendPill(
                        label = trendLabel(reading, stale),
                        tone = trendTone(reading, stale),
                        icon = if (!stale && reading?.trend == ProximityTrend.WARMER) {
                            R.drawable.ic_trend_up
                        } else {
                            null
                        },
                    )
                }

                Spacer(modifier = Modifier.size(10.dp))

                ProximityMeter(
                    fraction = animatedLevel,
                    headline = meterHeadline(reading, stale),
                    reading = meterReading(reading, stale),
                    tone = if (stale || reading == null) {
                        meterColor.copy(alpha = 0.45f)
                    } else {
                        meterColor
                    },
                    modifier = Modifier.fillMaxWidth(),
                )

                Spacer(modifier = Modifier.size(12.dp))

                Text(
                    text = if (target.kind == RadioKind.BLUETOOTH) {
                        "The meter tells you it's close, not which way to face. " +
                            "Walk a few steps and watch it move — or sweep below for a " +
                            "rough direction."
                    } else {
                        "Katydid can tell you it's close — not which direction. " +
                            "Walk a few steps and watch this move."
                    },
                    color = KatydidColors.TextMuted,
                    fontFamily = Inter,
                    fontWeight = FontWeight.Normal,
                    fontSize = 12.5.sp,
                    lineHeight = 18.sp,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp),
                )

                Spacer(modifier = Modifier.size(16.dp))

                // Direction finding sits directly under the meter, because the
                // two answer different halves of the same question and a user
                // who is hunting wants both in one glance.
                SweepSection(
                    target = target,
                    reading = reading,
                    stale = stale,
                )

                Spacer(modifier = Modifier.size(18.dp))

                BuzzToggle(enabled = buzz, onToggle = { buzz = !buzz })

                if (target.kind == RadioKind.WIFI) {
                    Spacer(modifier = Modifier.size(10.dp))
                    WifiPaceNote()
                }

                Spacer(modifier = Modifier.size(10.dp))

                HonestyNote(target = target, reading = reading)

                Spacer(modifier = Modifier.size(20.dp))
            }

            // Pinned actions. Reachable with a thumb while walking, which is
            // the only posture this screen is ever used in.
            Column(modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 14.dp)) {
                KatydidPrimaryButton(
                    label = "Watch under Following me",
                    icon = R.drawable.ic_nav_following,
                    // Still not wired, deliberately: it is a separate feature.
                    // Disabled through `clickable(enabled = ...)` rather than
                    // only greyed, so it is not offered to a screen reader as
                    // actionable and does not animate a press going nowhere.
                    enabled = false,
                    onClick = { },
                )
                Spacer(modifier = Modifier.size(8.dp))
                Text(
                    // Locate is for physically finding a device, not for
                    // disowning one. "This one's mine" and "Snooze" used to
                    // live here and have moved to where the user actually
                    // meets the flag - the Scan device card and the Following
                    // me tracker card - because a user who has opened the
                    // hot/cold meter has already decided to go and look for it.
                    text = "“Watch under Following me” is a separate feature and is not " +
                        "wired yet. To stop your own gear flagging, use “This one's mine” " +
                        "on the device card in Scan or on the tracker in Following me.",
                    color = KatydidColors.TextFaint,
                    fontFamily = Inter,
                    fontWeight = FontWeight.Normal,
                    fontSize = 10.5.sp,
                    lineHeight = 15.sp,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }
}

/** "Getting warmer" and friends, in the user's words rather than the enum's. */
private fun trendLabel(reading: LocateReading?, stale: Boolean): String = when {
    reading == null -> "Listening…"
    // The pill says what the app is doing, the headline says what it knows:
    // "Searching…" over "Signal lost". Both saying "Signal lost" was just the
    // same sentence twice, and it read as final when the radio is in fact
    // still listening and will pick the device straight back up.
    stale -> "Searching…"
    else -> when (reading.trend) {
        ProximityTrend.WARMER -> "Getting warmer"
        ProximityTrend.COLDER -> "Getting colder"
        ProximityTrend.HOLDING -> "Holding steady"
        ProximityTrend.SETTLING -> "Settling…"
    }
}

private fun trendTone(reading: LocateReading?, stale: Boolean): Color = when {
    reading == null || stale -> KatydidColors.TextDimmer
    else -> when (reading.trend) {
        ProximityTrend.WARMER -> KatydidColors.Amber
        ProximityTrend.COLDER -> KatydidColors.CategoryCamera
        ProximityTrend.HOLDING -> KatydidColors.TextMuted
        ProximityTrend.SETTLING -> KatydidColors.TextDimmer
    }
}

/** Plain language in the middle of the ring. Never a number on its own. */
private fun meterHeadline(reading: LocateReading?, stale: Boolean): String = when {
    reading == null -> "Searching…"
    // A stale reading must stop making a claim about the present. This used
    // to fall through and keep saying "Very close" from the last sample it
    // saw, which is the single most misleading thing this screen could do:
    // the user walks on believing the device is beside them when the truth is
    // only that we have stopped hearing it.
    stale -> "Signal lost"
    else -> when (reading.closeness) {
        Closeness.NEAR -> "Very close"
        Closeness.MEDIUM -> "Nearby"
        Closeness.FAR -> "Far"
    }
}

/**
 * The honest technical line under the word.
 *
 * When the reading is stale this says so rather than printing a dBm figure
 * that is no longer true — a number with no timestamp reads as current.
 */
private fun meterReading(reading: LocateReading?, stale: Boolean): String = when {
    reading == null -> "no advertisement heard yet"
    stale -> "last heard ${reading.sinceLastSeenMs / 1000}s ago"
    else -> "signal · ${reading.smoothedRssi} dBm"
}

/**
 * Back control plus title.
 *
 * A wide tap target on the left rather than a bare chevron: this screen is
 * used while walking, which is the worst possible time to need precision.
 */
@Composable
private fun LocateTopBar(onClose: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(40.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(KatydidColors.CardSurface)
                .clickable { onClose() },
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_back),
                contentDescription = "Close",
                tint = KatydidColors.TextPrimary,
                modifier = Modifier.size(19.dp),
            )
        }
        Spacer(modifier = Modifier.width(12.dp))
        Text(
            text = "Locate",
            color = KatydidColors.TextPrimary,
            fontFamily = SpaceGrotesk,
            fontWeight = FontWeight.Bold,
            fontSize = 20.sp,
        )
    }
}

/** What we are hunting: the label, the short id, and whether it is flagged. */
@Composable
private fun TargetIdentityCard(target: LocateTarget, displayName: String? = null) {
    val shape = RoundedCornerShape(15.dp)
    val accent = if (target.flagged) KatydidColors.Amber else KatydidColors.TextDimmer
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(KatydidColors.CardSurface)
            .border(1.dp, KatydidColors.CardBorder, shape)
            .padding(horizontal = 13.dp, vertical = 12.dp),
    ) {
        Icon(
            painter = painterResource(
                if (target.kind == RadioKind.BLUETOOTH) {
                    R.drawable.ic_dev_bluetooth
                } else {
                    R.drawable.ic_dev_wifi
                },
            ),
            contentDescription = null,
            tint = accent,
            modifier = Modifier.size(18.dp),
        )
        Spacer(modifier = Modifier.width(11.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = displayName ?: target.label,
                color = KatydidColors.TextPrimary,
                fontFamily = Inter,
                fontWeight = FontWeight.SemiBold,
                fontSize = 14.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                // When the user named it, keep the detected label visible here
                // rather than replacing it - the name says what it is to them,
                // the label still says what Katydid actually heard.
                text = if (displayName != null) {
                    "${target.label} \u00b7 ID ${target.shortId}"
                } else {
                    "ID ${target.shortId}"
                },
                color = KatydidColors.TextMuted,
                fontFamily = Inter,
                fontWeight = FontWeight.Normal,
                fontSize = 12.sp,
                maxLines = 1,
            )
        }
        if (target.flagged) {
            Spacer(modifier = Modifier.width(10.dp))
            StatusChip(label = "Flagged", tone = ChipTone.AMBER)
        }
    }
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
            if (target.kind == RadioKind.BLUETOOTH) {
                "The radio itself gives no direction — it measures strength, not bearing. " +
                    "“Find direction” works only because your body blocks the signal as you " +
                    "turn, so it is a general direction and never a map position."
            } else {
                "There is no direction here. A phone radio measures strength, not bearing, " +
                    "so Katydid will never point or place this device on the map."
            },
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
    smoothedRssi: Int?,
    trend: ProximityTrend?,
    quiet: Boolean,
) {
    val liveLevel by rememberUpdatedState(level)
    val liveRssi by rememberUpdatedState(smoothedRssi)
    val liveTrend by rememberUpdatedState(trend)
    val liveQuiet by rememberUpdatedState(quiet)

    LaunchedEffect(enabled, vibrator) {
        if (!enabled || vibrator == null) return@LaunchedEffect

        // When the current run of WARMER began, or 0 while not warming, plus
        // the smoothed signal as it stood at that moment. The two are set and
        // cleared together and mean nothing apart.
        var warmingSince = 0L
        var warmStartRssi = 0
        var lastPulse = 0L

        while (true) {
            val now = SystemClock.elapsedRealtime()
            val rssi = liveRssi

            // The buzz means ONE thing: the smoothed signal is sustainedly
            // strengthening. It used to be paced by absolute level alone,
            // which meant standing still beside a strong device buzzed every
            // 220 ms forever - the phone congratulating the user for not
            // moving - and a single multipath reflection read as "warmer" and
            // earned a pulse. Both are gone: no trend, no pulse.
            val warming = !liveQuiet &&
                liveTrend == ProximityTrend.WARMER &&
                liveLevel >= Tuning.LOCATE_HAPTIC_MIN_LEVEL &&
                rssi != null

            if (!warming) {
                // Every way a run can end lands here: COLDER, HOLDING,
                // SETTLING, a stale or absent reading (both arrive as
                // `quiet`), or the level dropping back under the gate. One
                // reset point for all of them, so a run can never survive the
                // condition that should have ended it and resume counting from
                // a baseline it set minutes ago.
                warmingSince = 0L
                warmStartRssi = 0
            } else if (warmingSince == 0L) {
                warmingSince = now
                warmStartRssi = rssi
            }

            val sustained = warmingSince != 0L &&
                now - warmingSince >= Tuning.LOCATE_HAPTIC_WARM_HOLD_MS

            // The structural guard. Sustained WARMER only says the fast
            // average has stayed above the slow one; both can be separated and
            // *falling* at once, which is how a long wall reflection earned a
            // "getting warmer" buzz while walking away from the tag. Requiring
            // real net gain in dBm since this run began asks the question that
            // actually matters - am I closer than when this started - and a
            // reflection that leaves the user no nearer cannot answer yes.
            val netWarmer = warmingSince != 0L && rssi != null &&
                rssi - warmStartRssi >= Tuning.LOCATE_HAPTIC_WARM_GAIN_DB

            // Pacing still gets faster as it gets hotter, but only ever while
            // actually warming, and never below the hard floor.
            val due = now - lastPulse >= locateTickIntervalMs(liveLevel)

            if (sustained && netWarmer && due) {
                Haptics.pulseLocateTick(vibrator)
                lastPulse = now
            }
            delay(Tuning.LOCATE_HAPTIC_POLL_MS)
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

// ---------------------------------------------------------------------------
// Find direction (sweep)
// ---------------------------------------------------------------------------

/**
 * The direction-finding block that sits under the meter.
 *
 * Owns the whole sweep lifecycle, because a sweep is a property of this one
 * visit to this one device: leaving the screen must end it, and
 * [SweepPhase.IDLE] is the only state it may be resumed from. Keeping it in
 * composition here rather than hoisting it means that happens by construction.
 *
 * See [SweepDirection] for why a turn through a full circle contains direction
 * information that the radio on its own does not, and why most outcomes are
 * refusals.
 */
@Composable
private fun SweepSection(
    target: LocateTarget,
    reading: LocateReading?,
    stale: Boolean,
) {
    // WiFi is scanned on the platform's throttle - roughly one reading every
    // 30 seconds - so a full turn would collect two or three samples spread
    // across the circle. There is no sweep to be had, and offering a disabled
    // button with no explanation would just read as a broken feature.
    if (target.kind == RadioKind.WIFI) {
        SweepUnavailableCard()
        return
    }

    var phase by remember { mutableStateOf(SweepPhase.IDLE) }
    var result by remember { mutableStateOf<SweepResult?>(null) }
    var progress by remember { mutableFloatStateOf(0f) }
    var collected by remember { mutableIntStateOf(0) }
    val recorder = remember { SweepRecorder() }

    // The compass is only powered while it is being used. Registering a 50 Hz
    // sensor stream for the whole Locate session - which already holds a
    // continuous BLE scan open - would cost battery for a feature used in
    // ten-second bursts. RESULT keeps it alive because the arrow has to keep
    // pointing at the same place in the room while the user turns.
    val compassActive = phase == SweepPhase.SWEEPING || phase == SweepPhase.RESULT
    val compass by rememberCompass(active = compassActive)

    val liveReading by rememberUpdatedState(reading)
    val liveStale by rememberUpdatedState(stale)
    val liveHeading by rememberUpdatedState(compass.headingDeg)

    LaunchedEffect(phase) {
        if (phase != SweepPhase.SWEEPING) return@LaunchedEffect
        val startedAt = SystemClock.elapsedRealtime()
        recorder.reset(startedAt)
        progress = 0f
        collected = 0

        while (true) {
            val now = SystemClock.elapsedRealtime()
            val heading = liveHeading
            val current = liveReading

            // Three reasons to drop a tick, all of them the same mistake if
            // ignored: binning a strength that does not belong to the heading
            // it would be filed under. A stale reading predates the turn, and
            // a missing heading means the phone is flat or the compass is out.
            if (heading != null && current != null && !liveStale) {
                recorder.offer(heading, current.smoothedRssi.toDouble())
                progress = recorder.progress
                collected = recorder.samples
            }

            if (recorder.sweptEnough() || now - startedAt >= Tuning.SWEEP_TIMEOUT_MS) {
                result = recorder.evaluate()
                phase = SweepPhase.RESULT
                return@LaunchedEffect
            }
            delay(Tuning.SWEEP_SAMPLE_MS)
        }
    }

    when (phase) {
        SweepPhase.IDLE -> SweepIdleCard(
            // Nothing to sweep with until the device has actually been heard.
            enabled = reading != null && !stale,
            quiet = reading == null || stale,
            onStart = { phase = SweepPhase.INSTRUCTIONS },
        )

        SweepPhase.INSTRUCTIONS -> SweepInstructionCard(
            onBegin = { phase = SweepPhase.SWEEPING },
            onCancel = { phase = SweepPhase.IDLE },
        )

        SweepPhase.SWEEPING -> SweepRecordingCard(
            progress = progress,
            samples = collected,
            compass = compass,
            signalQuiet = reading == null || stale,
            onCancel = {
                recorder.reset()
                phase = SweepPhase.IDLE
            },
        )

        SweepPhase.RESULT -> SweepResultCard(
            result = result,
            liveHeading = compass.headingDeg,
            needsCalibration = compass.needsCalibration,
            onAgain = { phase = SweepPhase.SWEEPING },
            onDone = {
                recorder.reset()
                result = null
                phase = SweepPhase.IDLE
            },
        )
    }
}

/** Shared frame so every sweep state reads as one block rather than four cards. */
@Composable
private fun SweepFrame(content: @Composable ColumnScope.() -> Unit) {
    val shape = RoundedCornerShape(14.dp)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(KatydidColors.CardSurface)
            .border(1.dp, KatydidColors.CardBorder, shape)
            .padding(horizontal = 13.dp, vertical = 12.dp),
        content = content,
    )
}

@Composable
private fun SweepHeading(text: String) {
    Text(
        text = text,
        color = KatydidColors.TextPrimary,
        fontFamily = SpaceGrotesk,
        fontWeight = FontWeight.Bold,
        fontSize = 14.sp,
    )
}

@Composable
private fun SweepBody(text: String, tone: Color = KatydidColors.TextMuted) {
    Text(
        text = text,
        color = tone,
        fontFamily = Inter,
        fontWeight = FontWeight.Normal,
        fontSize = 12.sp,
        lineHeight = 17.sp,
    )
}

/**
 * WiFi targets: say why there is no sweep, rather than hiding the feature.
 *
 * A user who saw "Sweep for direction" on a Bluetooth tag and then cannot find
 * it on a WiFi camera will assume the app is broken. The reason is concrete
 * and worth one sentence.
 */
@Composable
private fun SweepUnavailableCard() {
    SweepFrame {
        SweepHeading("Find direction: not available for WiFi")
        Spacer(modifier = Modifier.size(5.dp))
        SweepBody(
            "Direction finding needs many signal readings taken while you turn, and " +
                "Android limits WiFi scans to about one every 30 seconds — a full circle " +
                "would collect two or three. Use the hot/cold meter above instead: walk a " +
                "few steps, see whether it warms.",
        )
    }
}

@Composable
private fun SweepIdleCard(enabled: Boolean, quiet: Boolean, onStart: () -> Unit) {
    SweepFrame {
        SweepHeading("Find direction")
        Spacer(modifier = Modifier.size(5.dp))
        SweepBody(
            "Turn in a full circle with the phone against your chest. Your body blocks " +
                "the signal behind you, so the direction it reads strongest is roughly " +
                "where the device is. A general direction — not a bearing.",
        )
        Spacer(modifier = Modifier.size(10.dp))
        KatydidPrimaryButton(
            label = "Sweep for direction",
            icon = R.drawable.ic_tag,
            enabled = enabled,
            onClick = onStart,
        )
        if (quiet) {
            Spacer(modifier = Modifier.size(6.dp))
            SweepBody(
                "Waiting to hear the device before a sweep can start.",
                tone = KatydidColors.TextFaint,
            )
        }
    }
}

/** The posture instruction. The whole method depends on getting this right. */
@Composable
private fun SweepInstructionCard(onBegin: () -> Unit, onCancel: () -> Unit) {
    SweepFrame {
        SweepHeading("Hold the phone flat against your chest")
        Spacer(modifier = Modifier.size(5.dp))
        SweepBody(
            "Screen facing out, phone upright. Then turn slowly through a full circle — " +
                "about ten seconds all the way round. Keep the phone still against you " +
                "and let your body do the turning.",
        )
        Spacer(modifier = Modifier.size(7.dp))
        SweepBody(
            "Your body is the instrument here: it shades the signal coming from behind " +
                "you, and that shadow is what gives the direction away.",
            tone = KatydidColors.TextFaint,
        )
        Spacer(modifier = Modifier.size(10.dp))
        KatydidPrimaryButton(
            label = "Start turning",
            icon = R.drawable.ic_trend_up,
            onClick = onBegin,
        )
        Spacer(modifier = Modifier.size(7.dp))
        KatydidGhostButton(label = "Cancel", onClick = onCancel)
    }
}

/** Live progress through the turn, plus whatever is currently going wrong. */
@Composable
private fun SweepRecordingCard(
    progress: Float,
    samples: Int,
    compass: CompassReading,
    signalQuiet: Boolean,
    onCancel: () -> Unit,
) {
    val animated by animateFloatAsState(
        targetValue = progress.coerceIn(0f, 1f),
        animationSpec = tween(durationMillis = 220),
        label = "sweepProgress",
    )
    SweepFrame {
        SweepHeading("Keep turning…")
        Spacer(modifier = Modifier.size(5.dp))
        SweepBody(
            "Slowly, all the way round. Phone flat against your chest.",
        )
        Spacer(modifier = Modifier.size(10.dp))

        // Coverage of the circle, not degrees turned: covering the circle is
        // what the maths needs, and a bar fed from rotation would fill up for
        // someone rocking back and forth and then produce a refusal.
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(8.dp)
                .clip(RoundedCornerShape(50))
                .background(Tuning.LocateTrack),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth(animated)
                    .height(8.dp)
                    .clip(RoundedCornerShape(50))
                    .background(Tuning.SweepArrow),
            )
        }
        Spacer(modifier = Modifier.size(7.dp))
        Text(
            text = "${(animated * 100f).roundToInt()}% of the circle covered · " +
                "$samples readings",
            color = KatydidColors.TextMuted,
            fontFamily = Inter,
            fontSize = 11.sp,
        )

        // Each of these stops readings being collected, so saying nothing
        // would leave the user turning in circles against a bar that is not
        // moving and no reason why.
        val problem = when {
            compass.unavailable ->
                "This phone has no usable compass, so a sweep can't be measured."
            compass.tooFlat ->
                "Hold the phone upright against your chest — it's too flat to read a " +
                    "heading right now."
            compass.needsCalibration ->
                "The compass needs calibrating: wave the phone in a figure-of-eight, and " +
                    "keep clear of magnets, speakers and steel."
            signalQuiet ->
                "Paused — the device has gone quiet. Readings resume when it advertises again."
            else -> null
        }
        problem?.let {
            Spacer(modifier = Modifier.size(8.dp))
            Text(
                text = it,
                color = Tuning.AmberBanner,
                fontFamily = Inter,
                fontSize = 11.sp,
                lineHeight = 16.sp,
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(9.dp))
                    .background(Color(0xFF1C1710))
                    .padding(horizontal = 10.dp, vertical = 8.dp),
            )
        }

        Spacer(modifier = Modifier.size(10.dp))
        KatydidGhostButton(label = "Stop sweep", onClick = onCancel)
    }
}

/**
 * The answer, or the refusal.
 *
 * The arrow is drawn only for [SweepVerdict.DIRECTION]. Every other verdict
 * gets words and no graphic at all, because an arrow is the thing users
 * believe and drawing a greyed-out one next to "can't tell" would be read as a
 * direction anyway.
 */
@Composable
private fun SweepResultCard(
    result: SweepResult?,
    liveHeading: Float?,
    needsCalibration: Boolean,
    onAgain: () -> Unit,
    onDone: () -> Unit,
) {
    SweepFrame {
        SweepHeading(sweepHeadline(result))
        Spacer(modifier = Modifier.size(5.dp))
        SweepBody(sweepDetail(result))

        if (result?.hasDirection == true && result.bearingDeg != null) {
            Spacer(modifier = Modifier.size(12.dp))
            BearingDial(
                bearingDeg = result.bearingDeg,
                liveHeading = liveHeading,
                point = result.point,
            )
            Spacer(modifier = Modifier.size(10.dp))
            SweepBody(
                "This is a general direction, not a bearing in degrees. It works best up " +
                    "close with a clear line of sight — walls, metal and reflections, and a " +
                    "tag that advertises slowly, all smear it.",
                tone = KatydidColors.TextFaint,
            )
            if (needsCalibration) {
                Spacer(modifier = Modifier.size(7.dp))
                SweepBody(
                    "Treat it with extra suspicion: the phone reports its compass as " +
                        "low-accuracy right now.",
                    tone = Tuning.AmberBanner,
                )
            }
        }

        result?.let {
            Spacer(modifier = Modifier.size(9.dp))
            Text(
                // The evidence behind the verdict, in the same spirit as the
                // dBm figure under the meter: the user has entered a hunting
                // mode and the numbers help them judge whether to trust it.
                text = "${it.samples} readings · " +
                    "${(it.coverage * 100f).roundToInt()}% of the circle · " +
                    "peak stood ${"%.1f".format(it.contrastDb)} dB above typical" +
                    (it.peakRssi?.let { peak -> " · strongest $peak dBm" } ?: ""),
                color = Color.White.copy(alpha = 0.32f),
                fontFamily = Inter,
                fontSize = 10.sp,
                lineHeight = 14.sp,
            )
        }

        Spacer(modifier = Modifier.size(11.dp))
        KatydidPrimaryButton(
            label = "Sweep again",
            icon = R.drawable.ic_trend_up,
            onClick = onAgain,
        )
        Spacer(modifier = Modifier.size(7.dp))
        KatydidGhostButton(label = "Done", onClick = onDone)
    }
}

/**
 * The bearing arrow, drawn against the live compass.
 *
 * The arrow is rotated by `bearing - liveHeading`, so it keeps pointing at the
 * same place in the *room* as the user turns rather than staying frozen on the
 * screen. That is the only presentation that is actually usable while walking,
 * and it is also the honest one: the thing being remembered is a direction in
 * the world, not a direction on the glass.
 *
 * When the compass drops out the arrow is parked pointing up and the compass
 * word carries the answer on its own, which is why the word is always drawn.
 */
@Composable
private fun BearingDial(bearingDeg: Float, liveHeading: Float?, point: CompassPoint?) {
    val relative = if (liveHeading == null) 0f else shortestTurnDeg(liveHeading, bearingDeg)
    val animated by animateFloatAsState(
        targetValue = relative,
        animationSpec = tween(durationMillis = 180),
        label = "sweepBearing",
    )

    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Canvas(modifier = Modifier.size(132.dp)) {
            val radius = size.minDimension / 2f
            val center = Offset(size.width / 2f, size.height / 2f)
            drawCircle(color = Tuning.SweepDial, radius = radius, center = center)
            drawCircle(
                color = Tuning.SweepDialEdge,
                radius = radius,
                center = center,
                style = Stroke(width = 1.5.dp.toPx()),
            )

            rotate(degrees = animated, pivot = center) {
                val tip = Offset(center.x, center.y - radius * 0.68f)
                val tail = Offset(center.x, center.y + radius * 0.42f)
                drawLine(
                    color = Tuning.SweepArrow,
                    start = tail,
                    end = tip,
                    strokeWidth = 5.dp.toPx(),
                    cap = StrokeCap.Round,
                )
                val head = Path().apply {
                    moveTo(tip.x, tip.y - 7.dp.toPx())
                    lineTo(tip.x - 11.dp.toPx(), tip.y + 11.dp.toPx())
                    lineTo(tip.x + 11.dp.toPx(), tip.y + 11.dp.toPx())
                    close()
                }
                drawPath(path = head, color = Tuning.SweepArrow)
            }
        }

        // The word, not the number. Sits in the dial so the two are read as one
        // claim rather than as a precise arrow with a label attached.
        Text(
            text = point?.label ?: "?",
            color = KatydidColors.TextPrimary,
            fontFamily = SpaceGrotesk,
            fontWeight = FontWeight.Bold,
            fontSize = 15.sp,
            modifier = Modifier.padding(top = 46.dp),
        )
    }
}
