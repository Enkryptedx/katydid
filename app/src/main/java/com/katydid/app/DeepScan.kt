package com.katydid.app

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.katydid.app.design.Inter
import com.katydid.app.design.KatydidColors
import com.katydid.app.design.KatydidPrimaryButton
import com.katydid.app.design.SpaceGrotesk
import kotlinx.coroutines.delay

/**
 * What a Deep scan is doing right now.
 */
enum class DeepScanStatus { IDLE, RUNNING, FINISHED }

/**
 * State for the on-demand Bluetooth Classic check.
 *
 * Deliberately NOT persisted and deliberately not started automatically. One
 * inquiry happens per tap, and leaving the screen cancels it - see
 * [ClassicBluetoothScanner] for why a Classic inquiry is never left running.
 */
class DeepScanState {
    var status by mutableStateOf(DeepScanStatus.IDLE)
        internal set

    /** Classic devices heard during the most recent inquiry, strongest first. */
    var devices by mutableStateOf<List<ClassicDevice>>(emptyList())
        internal set

    /** How the last inquiry ended, once it has. */
    var outcome by mutableStateOf<ClassicInquiryOutcome?>(null)
        internal set

    /** Elapsed-against-expected, 0f..1f, purely for the progress bar. */
    var progress by mutableStateOf(0f)
        internal set

    /** Set when the radio is missing or switched off. */
    var unavailable by mutableStateOf<String?>(null)
        internal set

    /**
     * Starts one inquiry. Assigned by [rememberDeepScan].
     *
     * Held on the state object itself rather than in any side table: the state
     * is already the thing the UI holds, and parking callbacks in a map keyed
     * by instance would outlive the composition that created them.
     */
    internal var starter: () -> Unit = {}

    /** Runs one inquiry. Safe to call when one is already running: it no-ops. */
    fun start() = starter()

    /** True while the live BLE scan is suspended for this inquiry. */
    val pausesLiveScan: Boolean get() = status == DeepScanStatus.RUNNING

    /** Matches in the skimmer family from the last inquiry. */
    val matches: List<ClassicDevice> get() = devices.filter { it.match != null }
}

/**
 * Owns the Classic scanner for the Nearby screen.
 *
 * @param onPausedChange raised with true for the duration of an inquiry, so the
 *   caller can suspend the live BLE scan. Both radios share one antenna and
 *   running a Classic inquiry alongside an LE scan degrades both, so the
 *   deliberate one-shot inquiry gets the radio to itself.
 * @param onFirstMatch raised **once per inquiry**, when the first skimmer-family
 *   match arrives. A Deep scan used to list its matches in silence, which meant
 *   the one buzz a person most wants in their pocket - standing at a fuel pump,
 *   not looking at the screen - could never play at all. Once per inquiry and
 *   not once per device: a pump forecourt can hold several modules and five
 *   identical buzzes say nothing the first one did not.
 */
@Composable
fun rememberDeepScan(
    onPausedChange: (Boolean) -> Unit,
    onFirstMatch: () -> Unit = {},
): DeepScanState {
    val context = LocalContext.current
    val state = remember { DeepScanState() }
    val scanner = remember { ClassicBluetoothScanner(context.applicationContext) }

    // Addresses heard in THIS inquiry, so a device broadcasting repeatedly is
    // one row rather than ten. Cleared at the start of each run; nothing
    // survives the inquiry.
    val seen = remember { mutableSetOf<String>() }

    // Whether this inquiry has already buzzed. Reset at the start of each run,
    // so a second Deep scan buzzes again but one scan never buzzes twice.
    val buzzed = remember { booleanArrayOf(false) }

    // Drives the progress bar while running. The platform publishes no real
    // progress, so this is elapsed-against-expected and is capped below full -
    // it must never look finished while the radio is still going.
    LaunchedEffect(state.status) {
        if (state.status != DeepScanStatus.RUNNING) return@LaunchedEffect
        val started = System.currentTimeMillis()
        while (state.status == DeepScanStatus.RUNNING) {
            val elapsed = (System.currentTimeMillis() - started).toFloat()
            state.progress = (elapsed / Tuning.DEEP_SCAN_NOMINAL_MS).coerceIn(0f, 0.95f)
            delay(100)
        }
    }

    // An inquiry must never outlive the screen that asked for it.
    DisposableEffect(Unit) {
        onDispose {
            if (scanner.isRunning) {
                scanner.cancel()
                onPausedChange(false)
            }
        }
    }

    state.starter = start@{
        if (state.status == DeepScanStatus.RUNNING) return@start
        if (!scanner.isSupported) {
            state.unavailable = "This phone has no Bluetooth radio."
            return@start
        }
        if (!scanner.isEnabled) {
            state.unavailable =
                "Bluetooth is switched off. Katydid never switches it on for you."
            return@start
        }
        state.unavailable = null
        seen.clear()
        buzzed[0] = false
        state.devices = emptyList()
        state.outcome = null
        state.progress = 0f
        state.status = DeepScanStatus.RUNNING
        onPausedChange(true)

        val began = scanner.startInquiry(
            onDevice = { device ->
                if (seen.add(device.address)) {
                    if (device.match != null && !buzzed[0]) {
                        buzzed[0] = true
                        onFirstMatch()
                    }
                    // Matches first, then strongest signal. Fixed as they
                    // arrive; the list does not re-sort under a reading finger.
                    state.devices = (state.devices + device).sortedWith(
                        compareByDescending<ClassicDevice> { it.match != null }
                            .thenByDescending { it.rssi ?: Int.MIN_VALUE },
                    )
                }
            },
            onFinished = { outcome ->
                state.outcome = outcome
                state.status = DeepScanStatus.FINISHED
                state.progress = 1f
                onPausedChange(false)
            },
        )
        if (!began && state.status == DeepScanStatus.RUNNING) {
            // startInquiry already reported REFUSED through onFinished in the
            // normal refusal path; this covers a refusal before the receiver
            // was armed, so the UI can never stick on a spinner.
            state.status = DeepScanStatus.FINISHED
            state.outcome = ClassicInquiryOutcome.REFUSED
            onPausedChange(false)
        }
    }

    return state
}

/**
 * The single most important string in this feature.
 *
 * A person reads this standing at a fuel pump, deciding whether to insert a
 * card. "No skimmer found" is not a thing this app can ever say, and a clear
 * result must not be allowed to imply it: a skimmer can use hardware this
 * does not know, a cellular uplink instead of Bluetooth, or no radio at all
 * and simply be collected later. Shown before the scan, and again on every
 * clear result.
 */
const val DEEP_SCAN_DISCLAIMER: String =
    "Checks for common Bluetooth skimmer modules only. A clear result does " +
        "NOT mean the reader is safe \u2014 skimmers can use other hardware, a " +
        "cellular link, or none at all."

/**
 * The Deep scan card.
 *
 * Sits on the Nearby screen as a deliberate, user-initiated action. It states
 * before the tap that it will pause live scanning, because a feature that
 * silently stops the app's main job for twelve seconds would otherwise look
 * like a bug.
 */
@Composable
fun DeepScanPanel(
    state: DeepScanState,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(15.dp)
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .background(KatydidColors.CardSurface)
            .border(1.dp, KatydidColors.CardBorder, shape)
            .padding(horizontal = 14.dp, vertical = 13.dp),
    ) {
        Text(
            text = "Deep scan \u00b7 skimmer check",
            color = KatydidColors.TextPrimary,
            fontFamily = SpaceGrotesk,
            fontWeight = FontWeight.SemiBold,
            fontSize = 13.sp,
        )
        Spacer(modifier = Modifier.height(3.dp))
        Text(
            text = "Katydid's normal scan is Bluetooth LE, which cannot see " +
                "older Bluetooth Classic devices at all. This runs one Classic " +
                "inquiry on demand \u2014 about 12 seconds, and it pauses live " +
                "scanning while it works.",
            color = KatydidColors.TextFaint,
            fontFamily = Inter,
            fontSize = 10.5.sp,
            lineHeight = 14.sp,
        )

        Spacer(modifier = Modifier.height(9.dp))
        DeepScanDisclaimer()

        Spacer(modifier = Modifier.height(10.dp))

        when (state.status) {
            DeepScanStatus.RUNNING -> {
                DeepScanProgress(progress = state.progress, found = state.devices.size)
            }

            else -> {
                KatydidPrimaryButton(
                    label = if (state.status == DeepScanStatus.FINISHED) {
                        "Run deep scan again"
                    } else {
                        "Run deep scan"
                    },
                    onClick = { state.start() },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }

        state.unavailable?.let { reason ->
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = reason,
                color = KatydidColors.TextFaint,
                fontFamily = Inter,
                fontSize = 10.5.sp,
                lineHeight = 14.sp,
            )
        }

        if (state.status == DeepScanStatus.FINISHED) {
            Spacer(modifier = Modifier.height(11.dp))
            DeepScanResult(state = state)
        }
    }
}

@Composable
private fun DeepScanDisclaimer() {
    val shape = RoundedCornerShape(10.dp)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            // Amber, not red and not green. This is a standing caveat, not an
            // alarm and emphatically not an all-clear.
            .background(Tuning.AmberBanner.copy(alpha = 0.13f))
            .border(1.dp, Tuning.AmberBanner.copy(alpha = 0.45f), shape)
            .padding(horizontal = 10.dp, vertical = 8.dp),
    ) {
        Text(
            text = DEEP_SCAN_DISCLAIMER,
            color = KatydidColors.TextPrimary,
            fontFamily = Inter,
            fontWeight = FontWeight.Medium,
            fontSize = 10.5.sp,
            lineHeight = 14.5.sp,
        )
    }
}

@Composable
private fun DeepScanProgress(progress: Float, found: Int) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Text(
            text = "Running Classic inquiry\u2026 live scanning is paused",
            color = KatydidColors.TextPrimary,
            fontFamily = Inter,
            fontWeight = FontWeight.Medium,
            fontSize = 11.sp,
        )
        Spacer(modifier = Modifier.height(6.dp))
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
                    .background(Tuning.AmberBanner),
            ) {}
        }
        Spacer(modifier = Modifier.height(5.dp))
        Text(
            text = "$found Classic ${if (found == 1) "device" else "devices"} heard so far",
            color = KatydidColors.TextFaint,
            fontFamily = Inter,
            fontSize = 10.sp,
        )
    }
}

@Composable
private fun DeepScanResult(state: DeepScanState) {
    val matches = state.matches
    val outcome = state.outcome

    // An incomplete inquiry must never be reported as a clean result: a
    // cancelled or refused scan looked at less than a full room.
    val incomplete = outcome != null && outcome != ClassicInquiryOutcome.COMPLETED

    Column(modifier = Modifier.fillMaxWidth()) {
        Text(
            text = when {
                incomplete -> "Scan did not finish"
                matches.isEmpty() -> "No known skimmer modules found"
                else -> "${matches.size} device${if (matches.size == 1) "" else "s"} " +
                    "using a skimmer-common module"
            },
            color = KatydidColors.TextPrimary,
            fontFamily = SpaceGrotesk,
            fontWeight = FontWeight.SemiBold,
            fontSize = 12.sp,
        )
        Spacer(modifier = Modifier.height(3.dp))
        Text(
            text = when {
                incomplete -> when (outcome) {
                    ClassicInquiryOutcome.REFUSED ->
                        "The system refused the inquiry. Nothing was checked \u2014 " +
                            "this is not a clear result."
                    ClassicInquiryOutcome.CANCELLED ->
                        "Stopped before it finished, so only part of the area was " +
                            "checked. Not a clear result."
                    else ->
                        "The radio never reported finishing, so the check may be " +
                            "incomplete. Not a clear result."
                }

                matches.isEmpty() ->
                    "${state.devices.size} Classic device" +
                        "${if (state.devices.size == 1) "" else "s"} heard, none " +
                        "matching a known skimmer module. Read the caveat above " +
                        "before trusting this."

                else ->
                    "A device nearby is using a Bluetooth serial module of the kind " +
                        "skimmers commonly use. These same modules are used in ordinary " +
                        "hobby electronics, so this is a reason to look closely, not " +
                        "proof of a skimmer."
            },
            color = KatydidColors.TextFaint,
            fontFamily = Inter,
            fontSize = 10.5.sp,
            lineHeight = 14.sp,
        )

        if (matches.isNotEmpty()) {
            Spacer(modifier = Modifier.height(8.dp))
            for (device in matches) {
                ClassicMatchRow(device)
                Spacer(modifier = Modifier.height(6.dp))
            }
        }

        // Everything else heard, so the result is inspectable rather than a
        // bare verdict.
        val others = state.devices.filter { it.match == null }
        if (others.isNotEmpty()) {
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = "Also heard (no signature match)",
                color = KatydidColors.TextFaint,
                fontFamily = Inter,
                fontWeight = FontWeight.Medium,
                fontSize = 10.sp,
            )
            Spacer(modifier = Modifier.height(3.dp))
            for (device in others) {
                Text(
                    text = "\u00b7 ${device.name ?: "(unnamed)"} \u00b7 ${device.shortId}" +
                        (device.rssi?.let { " \u00b7 $it dBm" } ?: ""),
                    color = KatydidColors.TextFaint,
                    fontFamily = Inter,
                    fontSize = 10.sp,
                    lineHeight = 14.sp,
                )
            }
        }
    }
}

@Composable
private fun ClassicMatchRow(device: ClassicDevice) {
    val match = device.match ?: return
    val shape = RoundedCornerShape(11.dp)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(Color(0xFF1A1410))
            .border(1.dp, Tuning.AmberBanner.copy(alpha = 0.5f), shape)
            .padding(horizontal = 10.dp, vertical = 8.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = match.label,
                color = KatydidColors.TextPrimary,
                fontFamily = Inter,
                fontWeight = FontWeight.SemiBold,
                fontSize = 11.sp,
            )
            Text(
                text = match.tier.label,
                color = Tuning.AmberBanner,
                fontFamily = Inter,
                fontWeight = FontWeight.Medium,
                fontSize = 10.sp,
            )
        }
        Spacer(modifier = Modifier.height(3.dp))
        Text(
            text = "${device.name ?: "(unnamed)"} \u00b7 ${device.shortId}" +
                (device.rssi?.let { " \u00b7 $it dBm (approximate, not a distance)" } ?: ""),
            color = KatydidColors.TextFaint,
            fontFamily = Inter,
            fontSize = 10.sp,
            lineHeight = 14.sp,
        )
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            text = "Matched on: ${match.evidence}",
            color = KatydidColors.TextFaint,
            fontFamily = Inter,
            fontSize = 10.sp,
            lineHeight = 14.sp,
        )
        Spacer(modifier = Modifier.height(3.dp))
        Text(
            // The limit of this check, stated on the row itself rather than
            // only in the help text.
            text = "Serial Port Profile is not checked \u2014 confirming it needs a " +
                "connection to the device, which Katydid never makes.",
            color = KatydidColors.TextFaint,
            fontFamily = Inter,
            fontSize = 9.5.sp,
            lineHeight = 13.sp,
        )
    }
}
