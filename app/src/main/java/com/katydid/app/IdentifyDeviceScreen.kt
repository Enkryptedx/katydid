package com.katydid.app

import android.os.SystemClock
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.katydid.app.design.Inter
import com.katydid.app.design.KatydidColors
import com.katydid.app.design.KatydidGhostButton
import com.katydid.app.design.KatydidPrimaryButton
import com.katydid.app.design.SpaceGrotesk
import kotlinx.coroutines.delay

/**
 * UI state for the identify wizard. One run at a time, nothing persisted.
 */
class IdentifyState internal constructor(
    /**
     * Held by the state rather than reached through a module-level hook.
     *
     * An earlier cut parked the feed callback in a top-level `var`, which is
     * the same mistake as keying callbacks by instance: it outlives the
     * composition that set it, and two screens would fight over one slot.
     */
    private val correlator: IdentifyCorrelator,
) {
    var phase by mutableStateOf(IdentifyPhase.IDLE)
        internal set

    /** 0f..1f within the current phase, for the progress bar. */
    var progress by mutableStateOf(0f)
        internal set

    /** Distinct Bluetooth devices heard so far in this phase. */
    var heard by mutableStateOf(0)
        internal set

    var outcome by mutableStateOf<IdentifyOutcome?>(null)
        internal set

    internal var beginHold: () -> Unit = {}
    internal var beginAway: () -> Unit = {}
    internal var reset: () -> Unit = {}

    /** True while the wizard wants every advertisement it can get. */
    val collecting: Boolean
        get() = phase == IdentifyPhase.HOLD || phase == IdentifyPhase.AWAY

    /**
     * Hands in one sighting from the live scan.
     *
     * Safe to call always: it is a no-op unless a phase is actually running,
     * so the caller's sighting hook needs no knowledge of the wizard's state.
     */
    fun offer(device: DetectedDevice) {
        if (!collecting) return
        correlator.offer(device, SystemClock.elapsedRealtime())
        heard = correlator.heardInPhase
    }
}

/**
 * Owns the correlator and drives the two timed phases.
 *
 * Note what this deliberately does NOT do: pause the live scan. The Deep-scan
 * feature pauses it because a Classic inquiry competes for the radio; this
 * wizard is the opposite case - it is built entirely out of the live BLE
 * scan's own advertisements and would be blind without them.
 */
@Composable
fun rememberIdentify(): IdentifyState {
    val correlator = remember { IdentifyCorrelator() }
    val state = remember(correlator) { IdentifyState(correlator) }

    state.beginHold = {
        correlator.beginHold()
        state.outcome = null
        state.progress = 0f
        state.heard = 0
        state.phase = IdentifyPhase.HOLD
    }
    state.beginAway = {
        correlator.beginAway()
        state.progress = 0f
        state.heard = 0
        state.phase = IdentifyPhase.AWAY
    }
    state.reset = {
        correlator.reset()
        state.phase = IdentifyPhase.IDLE
        state.outcome = null
        state.progress = 0f
        state.heard = 0
    }

    // Phase timer. The hold phase deliberately does NOT advance itself: it
    // fills its bar and then waits for the user to tap, because moving the
    // device is a physical act and the app cannot know when they are ready.
    // Starting the away phase on a timer would measure the first seconds with
    // the device still sitting on the phone.
    LaunchedEffect(state.phase) {
        when (state.phase) {
            IdentifyPhase.HOLD -> {
                runPhase(Tuning.IDENTIFY_HOLD_MS) { state.progress = it }
                state.progress = 1f
            }

            IdentifyPhase.AWAY -> {
                runPhase(Tuning.IDENTIFY_AWAY_MS) { state.progress = it }
                state.outcome = correlator.conclude()
                state.phase = IdentifyPhase.RESULT
            }

            else -> Unit
        }
    }

    DisposableEffect(Unit) {
        onDispose { correlator.reset() }
    }

    return state
}

private suspend fun runPhase(durationMs: Long, onProgress: (Float) -> Unit) {
    val started = SystemClock.elapsedRealtime()
    while (true) {
        val elapsed = SystemClock.elapsedRealtime() - started
        if (elapsed >= durationMs) break
        onProgress((elapsed.toFloat() / durationMs).coerceIn(0f, 1f))
        delay(80)
    }
    onProgress(1f)
}

/**
 * The wizard.
 *
 * Full screen, because each step is an instruction the user physically carries
 * out and a card competing with a device list would be read wrong.
 */
@Composable
fun IdentifyDeviceScreen(
    state: IdentifyState,
    onClose: () -> Unit,
    /** Adopt the identified device: name it and drop into the Locate meter. */
    onAdopt: (DetectedDevice) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .background(KatydidColors.BackgroundBase)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 14.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = "Identify my device",
                color = KatydidColors.TextPrimary,
                fontFamily = SpaceGrotesk,
                fontWeight = FontWeight.Bold,
                fontSize = 17.sp,
            )
            KatydidGhostButton(label = "Close", fillWidth = false, onClick = onClose)
        }
        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = "A crowded room shows a dozen rows that all say the same thing, " +
                "and nothing in the signal tells them apart. This works it out by " +
                "movement instead: hold your device against the phone, then carry " +
                "it away, and Katydid looks for the signal that followed the move.",
            color = KatydidColors.TextFaint,
            fontFamily = Inter,
            fontSize = 11.sp,
            lineHeight = 15.sp,
        )

        Spacer(modifier = Modifier.height(10.dp))
        BluetoothOnlyNote()

        Spacer(modifier = Modifier.height(12.dp))

        when (state.phase) {
            IdentifyPhase.IDLE -> StepCard(
                step = "Step 1 of 2",
                headline = "Hold your device right against the phone",
                body = "Touch it to the back of this phone and keep it still. " +
                    "Katydid watches which signals surge to very strong.",
            ) {
                KatydidPrimaryButton(
                    label = "Start",
                    onClick = { state.beginHold() },
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            IdentifyPhase.HOLD -> StepCard(
                step = "Step 1 of 2",
                headline = if (state.progress >= 1f) {
                    "Now carry it across the room"
                } else {
                    "Hold it against the phone\u2026"
                },
                body = if (state.progress >= 1f) {
                    "Keep hold of this phone. Walk your device well away \u2014 across " +
                        "the room, or around a corner \u2014 then tap below as you go."
                } else {
                    "Keep it still and touching the phone."
                },
            ) {
                PhaseProgress(progress = state.progress, heard = state.heard)
                if (state.progress >= 1f) {
                    Spacer(modifier = Modifier.height(9.dp))
                    KatydidPrimaryButton(
                        label = "I'm moving it now",
                        onClick = { state.beginAway() },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }

            IdentifyPhase.AWAY -> StepCard(
                step = "Step 2 of 2",
                headline = "Keep moving away\u2026",
                body = "Katydid is looking for the signal that dropped in step with " +
                    "your move.",
            ) {
                PhaseProgress(progress = state.progress, heard = state.heard)
            }

            IdentifyPhase.RESULT -> IdentifyResultCard(
                outcome = state.outcome,
                onRetry = { state.reset() },
                onAdopt = onAdopt,
            )
        }
    }
}

@Composable
private fun BluetoothOnlyNote() {
    val shape = RoundedCornerShape(10.dp)
    Text(
        text = "Bluetooth only. Android throttles WiFi scans to about one every " +
            "30 seconds, which is far too slow to correlate a move \u2014 so WiFi " +
            "devices are not candidates here and are not being judged.",
        color = KatydidColors.TextFaint,
        fontFamily = Inter,
        fontSize = 10.sp,
        lineHeight = 14.sp,
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(KatydidColors.CardSurface)
            .border(1.dp, KatydidColors.CardBorder, shape)
            .padding(horizontal = 10.dp, vertical = 8.dp),
    )
}

@Composable
private fun StepCard(
    step: String,
    headline: String,
    body: String,
    content: @Composable () -> Unit,
) {
    val shape = RoundedCornerShape(15.dp)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(KatydidColors.CardSurface)
            .border(1.dp, KatydidColors.CardBorder, shape)
            .padding(horizontal = 14.dp, vertical = 13.dp),
    ) {
        Text(
            text = step,
            color = KatydidColors.TextFaint,
            fontFamily = Inter,
            fontWeight = FontWeight.Medium,
            fontSize = 10.sp,
        )
        Spacer(modifier = Modifier.height(3.dp))
        Text(
            text = headline,
            color = KatydidColors.TextPrimary,
            fontFamily = SpaceGrotesk,
            fontWeight = FontWeight.SemiBold,
            fontSize = 14.sp,
        )
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            text = body,
            color = KatydidColors.TextFaint,
            fontFamily = Inter,
            fontSize = 11.sp,
            lineHeight = 15.sp,
        )
        Spacer(modifier = Modifier.height(10.dp))
        content()
    }
}

@Composable
private fun PhaseProgress(progress: Float, heard: Int) {
    Column(modifier = Modifier.fillMaxWidth()) {
        val track = RoundedCornerShape(99.dp)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(7.dp)
                .clip(track)
                .background(Tuning.LocateTrack)
                .border(1.dp, Tuning.LocateTrackEdge, track),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth(progress.coerceIn(0f, 1f))
                    .height(7.dp)
                    .clip(track)
                    .background(Tuning.LocateWarm),
            ) {}
        }
        Spacer(modifier = Modifier.height(5.dp))
        Text(
            text = "$heard Bluetooth ${if (heard == 1) "device" else "devices"} heard",
            color = KatydidColors.TextFaint,
            fontFamily = Inter,
            fontSize = 10.sp,
        )
    }
}

@Composable
private fun IdentifyResultCard(
    outcome: IdentifyOutcome?,
    onRetry: () -> Unit,
    onAdopt: (DetectedDevice) -> Unit,
) {
    val shape = RoundedCornerShape(15.dp)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(KatydidColors.CardSurface)
            .border(1.dp, KatydidColors.CardBorder, shape)
            .padding(horizontal = 14.dp, vertical = 13.dp),
    ) {
        when (outcome) {
            is IdentifyOutcome.Identified -> {
                val candidate = outcome.candidate
                Text(
                    text = "That looks like yours",
                    color = KatydidColors.TextPrimary,
                    fontFamily = SpaceGrotesk,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 14.sp,
                )
                Spacer(modifier = Modifier.height(5.dp))
                Text(
                    text = "${candidate.label} \u00b7 ${candidate.key.takeLast(5)}",
                    color = KatydidColors.TextPrimary,
                    fontFamily = Inter,
                    fontWeight = FontWeight.Medium,
                    fontSize = 12.sp,
                )
                Spacer(modifier = Modifier.height(5.dp))
                // The actual numbers, so the user can judge the call rather
                // than take it on faith.
                Text(
                    text = "Matched on movement: ${candidate.holdRssi} dBm while held, " +
                        "${candidate.awayRssi} dBm after you moved \u2014 a drop of " +
                        "${candidate.dropDb} dB" +
                        (outcome.marginDb?.let { ", ${it} dB more than the next closest signal" }
                            ?: ", and the only signal that qualified") +
                        ". ${outcome.consideredCount} devices were considered.",
                    color = KatydidColors.TextFaint,
                    fontFamily = Inter,
                    fontSize = 10.5.sp,
                    lineHeight = 14.sp,
                )
                Spacer(modifier = Modifier.height(7.dp))
                Text(
                    text = "Best-effort: this is a correlation, not proof. Signal " +
                        "strength is noisy, so check it behaves as you expect before " +
                        "relying on it.",
                    color = KatydidColors.TextFaint,
                    fontFamily = Inter,
                    fontSize = 10.sp,
                    lineHeight = 14.sp,
                )
                Spacer(modifier = Modifier.height(5.dp))
                Text(
                    text = IDENTIFY_ROTATION_NOTE,
                    color = KatydidColors.TextFaint,
                    fontFamily = Inter,
                    fontSize = 10.sp,
                    lineHeight = 14.sp,
                )
                Spacer(modifier = Modifier.height(11.dp))
                candidate.device?.let { device ->
                    KatydidPrimaryButton(
                        label = "This one's mine \u2014 name it and find it",
                        onClick = { onAdopt(device) },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(modifier = Modifier.height(7.dp))
                } ?: run {
                    Text(
                        text = "It stopped advertising before the end, so it cannot be " +
                            "opened in the finder right now. Try again while it is awake.",
                        color = KatydidColors.TextFaint,
                        fontFamily = Inter,
                        fontSize = 10.sp,
                        lineHeight = 14.sp,
                    )
                    Spacer(modifier = Modifier.height(9.dp))
                }
                KatydidGhostButton(
                    label = "Run it again",
                    onClick = onRetry,
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            is IdentifyOutcome.Ambiguous -> {
                Text(
                    text = "Couldn't single one out",
                    color = KatydidColors.TextPrimary,
                    fontFamily = SpaceGrotesk,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 14.sp,
                )
                Spacer(modifier = Modifier.height(5.dp))
                Text(
                    text = outcome.reason,
                    color = KatydidColors.TextFaint,
                    fontFamily = Inter,
                    fontSize = 11.sp,
                    lineHeight = 15.sp,
                )
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    // Said explicitly, because "no result" is the honest answer
                    // and must not read as a malfunction.
                    text = "Katydid will not pick one at random. Nothing was named.",
                    color = KatydidColors.TextFaint,
                    fontFamily = Inter,
                    fontWeight = FontWeight.Medium,
                    fontSize = 10.5.sp,
                    lineHeight = 14.sp,
                )
                Spacer(modifier = Modifier.height(11.dp))
                KatydidPrimaryButton(
                    label = "Try again",
                    onClick = onRetry,
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            null -> Text(
                text = "No result.",
                color = KatydidColors.TextFaint,
                fontFamily = Inter,
                fontSize = 11.sp,
            )
        }
    }
}
