package com.katydid.app

import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import com.katydid.app.design.LocalNightMode
import com.katydid.app.design.NightPalette
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.util.concurrent.TimeUnit
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.material3.Icon
import androidx.compose.ui.res.painterResource
import com.katydid.app.design.ChipTone
import com.katydid.app.design.FootnoteWithIcon
import com.katydid.app.design.Inter
import com.katydid.app.design.KatydidBottomNav
import com.katydid.app.design.KatydidColors
import com.katydid.app.design.KatydidGhostButton
import com.katydid.app.design.KatydidPrimaryButton
import com.katydid.app.design.KatydidStatusBar
import com.katydid.app.design.OccasionRow
import com.katydid.app.design.ScreenTitle
import com.katydid.app.design.SectionLabel
import com.katydid.app.design.SpaceGrotesk
import com.katydid.app.design.StatCell
import com.katydid.app.design.StatusChip
import com.katydid.app.design.StatusChipSpec
import com.katydid.app.design.TimelineStrip
import com.katydid.app.design.Verdict
import com.katydid.app.design.katydidBackground
import com.katydid.app.design.katydidNavItems
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * The "Following me" area.
 *
 * Five states, in order of the user's journey through them:
 *
 * 1. **Off** - the default, and what every install starts in. A short
 *    explanation and one button that leads to the consent screen.
 * 2. **Consent** - the agreed wording, verbatim, an explicit confirm, and a
 *    cancel that is as easy to hit as the confirm.
 * 3. **Lock setup** - Stage B. Follows the consent confirm immediately, so the
 *    feature is never on for even a moment without a secret in front of it.
 * 4. **Locked** - on, but shut. Where every app start lands.
 * 5. **On and open** - the watched list.
 *
 * The screen never turns itself on, never pre-ticks a box, and never treats
 * arriving on the tab as interest. Opening this tab out of curiosity must cost
 * the user nothing, because the thing on the other side of the switch is the
 * first data this app has ever written down.
 */
@Composable
fun FollowMePanel(
    state: FollowMeState,
    onSetUp: (secret: String, kind: FollowMeSecret.Kind, withRecovery: Boolean) -> Unit,
    onRecoveryAcknowledged: () -> Unit,
    onUnlock: (entry: String, viaRecovery: Boolean) -> Unit,
    onRelock: () -> Unit,
    onDisable: () -> Unit,
    onClearHistory: () -> Unit,
    onForget: (String) -> Unit,
    onSend: () -> Unit,
    onDismissNudge: () -> Unit,
    onInjectTestSighting: () -> Unit,
    /** Drives the "GPS lock" chip only; this screen asks for no location. */
    locationFix: Boolean = false,
    /** The owner's whitelist, so a tracker can be claimed from its own card. */
    isMine: (String) -> Boolean = { false },
    /** The user's own name for a claimed tracker, when they gave one. */
    nameOf: (String) -> String? = { null },
    mineRevision: Int = 0,
    onMarkMine: (WatchedTracker) -> Unit = {},
    onUnmarkMine: (String) -> Unit = {},
    onOpenScan: () -> Unit = {},
    onOpenMap: () -> Unit = {},
    onOpenSettings: () -> Unit = {},
    /**
     * Tells the host whether the recovery code is on screen. While it is,
     * leaving (tab or Back) must ask first: the code is shown once and is
     * gone for good if the app is closed before it is saved.
     */
    onRecoveryShowing: (Boolean) -> Unit = {},
    /**
     * Bumped by the host when system Back is pressed on Following while the
     * recovery code is showing; the panel asks the question and calls
     * [onLeaveConfirmed] if the user chooses to leave.
     */
    backRequest: Int = 0,
    onLeaveConfirmed: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    // Which sub-screen is showing. Session state: a user who backs out of the
    // consent screen and comes back should see the explanation again, not land
    // mid-flow at a confirm button.
    var showingEnable by remember { mutableStateOf(false) }
    var showingLockSetup by remember { mutableStateOf(false) }

    val recoveryShowing = state.recoveryCode != null
    LaunchedEffect(recoveryShowing) { onRecoveryShowing(recoveryShowing) }
    DisposableEffect(Unit) { onDispose { onRecoveryShowing(false) } }

    // The leave question, asked only on the recovery-code screen.
    var leaveTarget by remember { mutableStateOf<(() -> Unit)?>(null) }
    fun guarded(action: () -> Unit) {
        if (recoveryShowing) leaveTarget = action else action()
    }
    LaunchedEffect(backRequest) {
        if (backRequest > 0 && recoveryShowing) leaveTarget = onLeaveConfirmed
    }

    // The tabs are drawn HERE, under every Following screen - off, consent,
    // lock setup, recovery code, locked and unlocked alike - so there is
    // always a visible way out. They used to live inside the unlocked list
    // only, which left the locked screen and the password setup as dead
    // ends: no tab bar, and system Back closed the whole app.
    Column(
        modifier = modifier
            .fillMaxSize()
            .background(Color(0xFF0E1216)),
    ) {
    Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
        when {
            // Outranks everything: the recovery code exists in memory for this
            // one screen and must not be skipped past by the feature having
            // just become enabled underneath it.
            state.recoveryCode != null -> FollowMeLockSetup(
                busy = state.busy,
                error = state.unlockError,
                recoveryCode = state.recoveryCode,
                onCreate = onSetUp,
                onRecoveryAcknowledged = {
                    showingLockSetup = false
                    onRecoveryAcknowledged()
                },
                onCancel = { showingLockSetup = false },
            )

            // Still reading the log. Deliberately blank rather than briefly
            // drawing "Off", which would read as a setting having been lost.
            state.enabled == null -> Unit

            // On, but shut. The normal state on every app start.
            state.enabled == true && !state.unlocked -> FollowMeUnlockScreen(
                state = state,
                onUnlock = onUnlock,
            )

            state.enabled == true -> FollowMeWatchList(
                state = state,
                locationFix = locationFix,
                isMine = isMine,
                nameOf = nameOf,
                mineRevision = mineRevision,
                onMarkMine = onMarkMine,
                onUnmarkMine = onUnmarkMine,
                onRelock = onRelock,
                onDisable = {
                    showingEnable = false
                    showingLockSetup = false
                    onDisable()
                },
                onClearHistory = onClearHistory,
                onForget = onForget,
                onSend = onSend,
                onDismissNudge = onDismissNudge,
                onInjectTestSighting = onInjectTestSighting,
                onOpenScan = onOpenScan,
                onOpenMap = onOpenMap,
            )

            showingLockSetup -> FollowMeLockSetup(
                busy = state.busy,
                error = state.unlockError,
                recoveryCode = null,
                onCreate = onSetUp,
                onRecoveryAcknowledged = onRecoveryAcknowledged,
                onCancel = { showingLockSetup = false },
            )

            showingEnable -> FollowMeEnableScreen(
                busy = state.busy,
                onConfirm = {
                    // Straight into the lock, with nothing written yet. The
                    // feature is not on until the secret exists.
                    showingEnable = false
                    showingLockSetup = true
                },
                onCancel = { showingEnable = false },
            )

            else -> FollowMeOffScreen(onStart = { showingEnable = true })
        }
    }
        KatydidBottomNav(
            items = katydidNavItems(settingsEnabled = true),
            selectedIndex = FOLLOWING_TAB_INDEX,
            onSelect = { index ->
                when (index) {
                    0 -> guarded(onOpenScan)
                    1 -> guarded(onOpenMap)
                    3 -> guarded(onOpenSettings)
                    else -> Unit
                }
            },
        )
    }

    leaveTarget?.let { go ->
        RecoveryLeaveDialog(
            onGoBack = { leaveTarget = null },
            onLeave = {
                leaveTarget = null
                go()
            },
        )
    }
}

/** The words on the recovery-code leave question. Constants so the test holds them exactly. */
object RecoveryLeaveWording {
    const val QUESTION = "Have you saved your recovery code? It won't be shown again."
    const val GO_BACK = "Go back"
    const val LEAVE = "Leave"
}

@Composable
private fun RecoveryLeaveDialog(onGoBack: () -> Unit, onLeave: () -> Unit) {
    val night = LocalNightMode.current.enabled
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onGoBack,
        containerColor = if (night) NightPalette.CONTROL_FILL_NIGHT else Color(0xFF1A2027),
        title = {
            Box(Modifier.nightVisionDialog(night)) {
                Text(
                    text = RecoveryLeaveWording.QUESTION,
                    color = Color.White,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    lineHeight = 21.sp,
                )
            }
        },
        confirmButton = {
            Box(Modifier.nightVisionDialog(night)) {
                PrimaryButton(label = RecoveryLeaveWording.GO_BACK, onClick = onGoBack, tone = Color(0xFF2EA66B))
            }
        },
        dismissButton = {
            Box(Modifier.nightVisionDialog(night)) {
                SmallAction(label = RecoveryLeaveWording.LEAVE, tone = Color(0xFFE08A00), enabled = true, onClick = onLeave)
            }
        },
    )
}

/** Following's position in the bottom tabs; the same index MainActivity uses. */
const val FOLLOWING_TAB_INDEX = 2

/**
 * The default state: off, and explaining itself before asking for anything.
 */
@Composable
private fun FollowMeOffScreen(onStart: () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp),
    ) {
        Spacer(modifier = Modifier.height(16.dp))
        Text(
            text = "Following me",
            color = Color.White,
            fontSize = 18.sp,
            fontWeight = FontWeight.Bold,
        )
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            text = "Off",
            color = Color.White.copy(alpha = 0.5f),
            fontSize = 13.sp,
        )
        Spacer(modifier = Modifier.height(16.dp))
        Text(
            text = "Katydid can watch for a tracker that keeps turning up near you " +
                "over time — the pattern that looks like being followed, rather " +
                "than one tracker you happened to walk past.",
            color = Color.White.copy(alpha = 0.8f),
            fontSize = 14.sp,
            lineHeight = 20.sp,
        )
        Spacer(modifier = Modifier.height(12.dp))
        Text(
            text = "Noticing that pattern means remembering what was seen earlier, " +
                "so this is the one part of Katydid that saves anything. It is off " +
                "until you turn it on.",
            color = Color.White.copy(alpha = 0.8f),
            fontSize = 14.sp,
            lineHeight = 20.sp,
        )
        Spacer(modifier = Modifier.height(12.dp))
        Text(
            text = "If you turn it on, you pick a code or a safe word. Nothing can " +
                "open, erase or switch off that record without it — not on this " +
                "phone, not anywhere.",
            color = Color.White.copy(alpha = 0.8f),
            fontSize = 14.sp,
            lineHeight = 20.sp,
        )
        Spacer(modifier = Modifier.height(20.dp))
        PrimaryButton(
            label = "Set up Following me",
            onClick = onStart,
            tone = Tuning.LensCamera,
        )
        Spacer(modifier = Modifier.height(16.dp))
        Text(
            text = "Everything else in Katydid stays as it is: nothing on the map or " +
                "the Nearby screen is saved, now or after you turn this on.",
            color = Color.White.copy(alpha = 0.45f),
            fontSize = 12.sp,
            lineHeight = 17.sp,
        )
        Spacer(modifier = Modifier.height(24.dp))
    }
}

/**
 * The consent screen.
 *
 * ## The rules this screen follows
 *
 * The headline paragraph is the agreed wording, verbatim, and is the first
 * thing read. It is not a link, not behind a "learn more", and not summarised
 * into a checkbox label.
 *
 * Confirm and cancel are the same size and sit side by side. A consent screen
 * whose "no" is a small grey word in a corner is not asking a question, and the
 * one thing this screen must not do is harvest a yes from somebody who meant to
 * look around.
 */
@Composable
fun FollowMeEnableScreen(
    busy: Boolean,
    onConfirm: () -> Unit,
    onCancel: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp),
    ) {
        Spacer(modifier = Modifier.height(16.dp))
        Text(
            text = "Turn on Following me?",
            color = Color.White,
            fontSize = 18.sp,
            fontWeight = FontWeight.Bold,
        )
        Spacer(modifier = Modifier.height(16.dp))

        // The agreed wording, verbatim and unadorned.
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(10.dp))
                .background(Color(0xFF181F26))
                .padding(14.dp),
        ) {
            Text(
                text = CONSENT_TEXT,
                color = Color.White,
                fontSize = 15.sp,
                lineHeight = 22.sp,
            )
        }

        Spacer(modifier = Modifier.height(16.dp))
        Text(
            text = "What that means in practice",
            color = Color.White.copy(alpha = 0.85f),
            fontSize = 13.sp,
            fontWeight = FontWeight.Bold,
        )
        Spacer(modifier = Modifier.height(8.dp))
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            FollowMeNote(
                "Saved for each sighting: which tracker, when, and where you were. " +
                    "Nothing else.",
            )
            FollowMeNote(
                "Next you will choose a code or a safe word. The record is encrypted " +
                    "with it *and* with a key locked inside this phone's hardware, so " +
                    "both are needed to open it — someone who copies the file off the " +
                    "phone has nothing they can work on.",
            )
            FollowMeNote(
                "Looking at the record, clearing it, and turning it off all need that " +
                    "code. There is no way round it from inside Katydid.",
            )
            FollowMeNote(
                "If you forget it, nobody can recover the record — including us. You " +
                    "will be asked to confirm you understand that.",
            )
            FollowMeNote(
                "Sightings older than a day are dropped automatically. You can wipe " +
                    "the lot, or one tracker, whenever you like.",
            )
            FollowMeNote(
                "Turning this back off deletes everything it saved.",
            )
            FollowMeNote(
                "This only works while Katydid is open. It does not run in the " +
                    "background, and it needs no new permissions.",
            )
        }

        Spacer(modifier = Modifier.height(20.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Box(modifier = Modifier.weight(1f)) {
                PrimaryButton(
                    label = "Not now",
                    onClick = onCancel,
                    tone = Color.White.copy(alpha = 0.35f),
                )
            }
            Box(modifier = Modifier.weight(1f)) {
                PrimaryButton(
                    label = if (busy) "Working…" else "Turn it on",
                    onClick = { if (!busy) onConfirm() },
                    tone = Tuning.GreenBanner,
                )
            }
        }
        Spacer(modifier = Modifier.height(24.dp))
    }
}

/**
 * The watched list.
 *
 * Reads top-down as evidence then conclusion: the summary card states how many
 * separate occasions and over how long, the timeline shows each one (hollow
 * where there was no position), the occasion list spells them out, and only
 * then does the screen say "not proof someone's following you, but worth
 * knowing". The caveat is attached to the claim rather than two screens away.
 */
@Composable
private fun FollowMeWatchList(
    state: FollowMeState,
    locationFix: Boolean,
    isMine: (String) -> Boolean,
    nameOf: (String) -> String?,
    mineRevision: Int,
    onMarkMine: (WatchedTracker) -> Unit,
    onUnmarkMine: (String) -> Unit,
    onRelock: () -> Unit,
    onDisable: () -> Unit,
    onClearHistory: () -> Unit,
    onForget: (String) -> Unit,
    onSend: () -> Unit,
    onDismissNudge: () -> Unit,
    onInjectTestSighting: () -> Unit,
    onOpenScan: () -> Unit,
    onOpenMap: () -> Unit,
) {
    var confirmingClear by remember { mutableStateOf(false) }
    var confirmingOff by remember { mutableStateOf(false) }

    // Which occasions have had their coordinates revealed by a tap. Keyed by
    // tracker+timestamp so a list refresh cannot re-hide what the user opened.
    val revealedCoords = remember { mutableStateMapOf<String, Boolean>() }

    // Which tracker the occasion list below is describing. Defaults to the
    // first, which is the flagged one when there is one, because the store
    // already sorts flagged to the front.
    var selectedId by remember { mutableStateOf<String?>(null) }
    val selected = state.trackers.firstOrNull { it.id == selectedId } ?: state.trackers.firstOrNull()

    val verdict = if (state.flaggedCount > 0) Verdict.ALERT else Verdict.CLEAR

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(katydidBackground),
    ) {
        LazyColumn(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 10.dp, bottom = 12.dp),
        ) {
            item {
                KatydidStatusBar(
                    verdict = verdict,
                    chips = listOf(
                        StatusChipSpec("unlocked", ChipTone.GREEN),
                        StatusChipSpec(
                            if (locationFix) "GPS lock" else "no GPS",
                            ChipTone.NEUTRAL,
                        ),
                    ),
                )
                Spacer(modifier = Modifier.height(14.dp))
                ScreenTitle(
                    title = "Following me",
                    subtitle = "Tags that keep showing up wherever you go.",
                )
                Spacer(modifier = Modifier.height(14.dp))
            }

            if (state.nudgeVisible) {
                item {
                    FollowMeNudge(
                        sharing = state.sharing,
                        onSend = onSend,
                        onDismiss = onDismissNudge,
                    )
                    Spacer(modifier = Modifier.height(12.dp))
                }
            }

            if (state.trackers.isEmpty()) {
                item {
                    Text(
                        text = "No tracker sightings yet.\n\nThis fills in as Katydid hears " +
                            "trackers while you use it. An empty list means none have been " +
                            "heard while the app was open — not that none are there.",
                        color = KatydidColors.TextMuted,
                        fontFamily = Inter,
                        fontSize = 13.sp,
                        lineHeight = 19.sp,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth().padding(vertical = 20.dp),
                    )
                }
            }

            items(state.trackers, key = { it.id }) { tracker ->
                TrackerSummaryCard(
                    tracker = tracker,
                    sightings = state.sightings.filter { it.trackerId == tracker.id },
                    selected = tracker.id == selected?.id && state.trackers.size > 1,
                    showSelection = state.trackers.size > 1,
                    busy = state.busy,
                    isMine = mineRevision.let { isMine(tracker.id) },
                    customName = mineRevision.let { nameOf(tracker.id) },
                    onSelect = { selectedId = tracker.id },
                    onForget = { onForget(tracker.id) },
                    onMarkMine = { onMarkMine(tracker) },
                    onUnmarkMine = { onUnmarkMine(tracker.id) },
                )
                Spacer(modifier = Modifier.height(10.dp))
            }

            val occasions = selected
                ?.let { t -> state.sightings.filter { it.trackerId == t.id }.sortedBy { it.atMs } }
                .orEmpty()

            if (occasions.isNotEmpty()) {
                item {
                    Spacer(modifier = Modifier.height(4.dp))
                    SectionLabel(
                        if (state.trackers.size > 1) {
                            "Every time ${selected?.type?.label ?: "it"} was near you"
                        } else {
                            "Every time it was near you"
                        },
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    // One line, so the two statuses below never need guessing
                    // at. "located"/"heard" were engine words wearing a UI
                    // costume: they told the user which code path ran, not
                    // what happened to them.
                    Text(
                        text = "“Seen here” had a GPS fix. “Near you — location unknown” " +
                            "means it was detected but no fix was available.",
                        color = KatydidColors.TextFaint,
                        fontFamily = Inter,
                        fontWeight = FontWeight.Normal,
                        fontSize = 10.5.sp,
                        lineHeight = 15.sp,
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                }
                items(occasions, key = { "occ:" + it.trackerId + ":" + it.atMs }) { sighting ->
                    val placed = sighting.latitude != null && sighting.longitude != null
                    val occKey = sighting.trackerId + ":" + sighting.atMs
                    val revealed = revealedCoords[occKey] == true
                    OccasionRow(
                        time = occasionTime(sighting.atMs),
                        // Plain status by default. A column of raw decimal
                        // degrees told the user nothing they could act on and
                        // made a log of their own movements look like a dump
                        // of someone else's surveillance data.
                        place = when {
                            !placed -> "near you — location unknown"
                            revealed -> coarseCoordsOf(sighting)
                            else -> "seen here"
                        },
                        closeness = if (placed && !revealed) "tap for coords" else "",
                        placed = placed,
                        // Only a placed occasion has anything to reveal; an
                        // unplaced row is not clickable rather than clickable
                        // and inert.
                        onClick = if (placed) {
                            { revealedCoords[occKey] = !revealed }
                        } else {
                            null
                        },
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                }
            }

            item {
                Spacer(modifier = Modifier.height(12.dp))
                Text(
                    // "Repeatedly" for a tag seen once was simply untrue.
                    text = if (state.trackers.all { it.windows <= 1 }) {
                        "Seen near you once — not proof someone's following you, " +
                            "but worth knowing."
                    } else {
                        "Seen near you repeatedly — not proof someone's following you, " +
                            "but worth knowing."
                    },
                    color = KatydidColors.TextMuted,
                    fontFamily = Inter,
                    fontWeight = FontWeight.Normal,
                    fontSize = 12.sp,
                    lineHeight = 17.sp,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp),
                )
                Spacer(modifier = Modifier.height(12.dp))
            }

            item {
                KatydidPrimaryButton(
                    label = when {
                        state.sharing -> "Preparing…"
                        else -> "Send somewhere safe"
                    },
                    icon = R.drawable.ic_send,
                    enabled = state.canSend && !state.sharing && !state.busy,
                    onClick = onSend,
                )
                if (!state.canSend) {
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = "Nothing flagged yet, so there is nothing to send. This " +
                            "switches on when a tracker crosses the threshold.",
                        color = KatydidColors.TextFaint,
                        fontFamily = Inter,
                        fontSize = 11.sp,
                        lineHeight = 15.sp,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                state.shareError?.let { message ->
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = message,
                        color = KatydidColors.Amber,
                        fontFamily = Inter,
                        fontSize = 11.5.sp,
                        lineHeight = 16.sp,
                    )
                }
                Spacer(modifier = Modifier.height(9.dp))
                if (confirmingClear) {
                    Text(
                        text = "This wipes every sighting. Tap “Confirm clear” again to do it.",
                        color = KatydidColors.Amber,
                        fontFamily = Inter,
                        fontSize = 11.5.sp,
                        lineHeight = 16.sp,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                }
                KatydidGhostButton(
                    label = when {
                        state.busy -> "Working…"
                        confirmingClear -> "Confirm clear"
                        else -> "Clear history"
                    },
                    tone = if (confirmingClear) KatydidColors.Red else KatydidColors.TextPrimary,
                    enabled = !state.busy,
                    onClick = {
                        if (confirmingClear) {
                            confirmingClear = false
                            onClearHistory()
                        } else {
                            confirmingClear = true
                        }
                    },
                )
                Spacer(modifier = Modifier.height(14.dp))
            }

            // Lock / turn off. Kept from the previous build: locking is never
            // the destructive direction, turning off destroys the key.
            item {
                Row(modifier = Modifier.fillMaxWidth()) {
                    KatydidGhostButton(
                        label = "Lock now",
                        enabled = !state.busy,
                        onClick = onRelock,
                        modifier = Modifier.weight(1f),
                    )
                    Spacer(modifier = Modifier.width(9.dp))
                    KatydidGhostButton(
                        label = if (confirmingOff) "Confirm off" else "Turn off",
                        tone = if (confirmingOff) KatydidColors.Red else KatydidColors.TextMuted,
                        enabled = !state.busy,
                        onClick = {
                            if (confirmingOff) onDisable() else confirmingOff = true
                        },
                        modifier = Modifier.weight(1f),
                    )
                }
                if (confirmingOff) {
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = "Turning this off deletes everything it has saved, and " +
                            "destroys the key with it. Tap “Confirm off” again to do it.",
                        color = KatydidColors.Amber,
                        fontFamily = Inter,
                        fontSize = 11.5.sp,
                        lineHeight = 16.sp,
                    )
                }
                Spacer(modifier = Modifier.height(14.dp))
            }

            // Debug builds only; the whole block compiles out of a release one
            // Gated on DebugTestTracker.AVAILABLE rather than
            // BuildConfig.DEBUG so the control and the behaviour it triggers
            // are governed by the same switch: in a release build the injector
            // is not merely disabled, it is a different source file that does
            // nothing, and this constant is false in that same file. They
            // cannot drift apart into a visible button that does nothing.
            if (DebugTestTracker.AVAILABLE) {
                item {
                    KatydidGhostButton(
                        label = "DEBUG: add test tracker",
                        tone = KatydidColors.Amber,
                        enabled = !state.busy,
                        onClick = onInjectTestSighting,
                    )
                    Spacer(modifier = Modifier.height(14.dp))
                }
            }

            // The honest limits. Every one changes what an empty list means.
            item {
                val shape = RoundedCornerShape(15.dp)
                Column(
                    verticalArrangement = Arrangement.spacedBy(5.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(shape)
                        .background(KatydidColors.CardSurface)
                        .border(1.dp, KatydidColors.CardBorder, shape)
                        .padding(13.dp),
                ) {
                    FollowMeNote(
                        "A tracker is flagged after it turns up on " +
                            "${Tuning.FOLLOW_MIN_WINDOWS} or more separate occasions " +
                            "spanning at least ${minutesOf(Tuning.FOLLOW_MIN_SPAN_MS)} " +
                            "minutes.",
                    )
                    FollowMeNote(
                        "Katydid keeps the screen on while this is running, because it " +
                            "only works while the app is open and in front of you. " +
                            "Android stops sending fixes to an app that is not on " +
                            "screen, and Katydid asks for no permission that would " +
                            "change that - so a tracker following you with the phone in " +
                            "your pocket would not be seen. Expect the battery to drain " +
                            "faster, and turn this off when you are done.",
                    )
                    FollowMeNote(FollowMeCrypto.describe(state.backing))
                    FollowMeNote(
                        "This closes again whenever you leave Katydid, so someone " +
                            "picking up your unlocked phone cannot simply open the tab.",
                    )
                    if (state.hasRecovery) {
                        FollowMeNote(
                            "You have a recovery code. Keep it off this phone and away " +
                                "from anyone you are hiding from.",
                        )
                    }
                }
                Spacer(modifier = Modifier.height(16.dp))
                FootnoteWithIcon(
                    icon = R.drawable.ic_lock,
                    text = "Encrypted on this phone · auto-locks when you leave",
                )
            }
        }
    }
}

/**
 * One watched tracker, as the summary card.
 *
 * The counts come first and the verdict second, so the user reads the evidence
 * before the label rather than being handed a conclusion to trust. "5 times
 * over 52 minutes" is something they can check against their own memory of
 * where they have been; "may be following you" is only ever a reading of it.
 */
@Composable
private fun TrackerSummaryCard(
    tracker: WatchedTracker,
    sightings: List<FollowMeLog.Record.Sighting>,
    selected: Boolean,
    showSelection: Boolean,
    busy: Boolean,
    isMine: Boolean,
    customName: String?,
    onSelect: () -> Unit,
    onForget: () -> Unit,
    onMarkMine: () -> Unit,
    onUnmarkMine: () -> Unit,
) {
    var confirming by remember { mutableStateOf(false) }
    val accent = if (tracker.flagged) KatydidColors.Amber else KatydidColors.TextDimmer
    val shape = RoundedCornerShape(17.dp)

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(if (tracker.flagged) KatydidColors.AmberTint else KatydidColors.CardSurface)
            .border(
                if (selected) 2.dp else 1.dp,
                if (tracker.flagged) accent.copy(alpha = 0.45f) else KatydidColors.CardBorder,
                shape,
            )
            .then(if (showSelection) Modifier.clickable { onSelect() } else Modifier)
            .padding(14.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(38.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(accent.copy(alpha = 0.16f)),
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_tag),
                    contentDescription = null,
                    tint = accent,
                    modifier = Modifier.size(19.dp),
                )
            }
            Spacer(modifier = Modifier.width(11.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = customName ?: tracker.type.label,
                    color = KatydidColors.TextPrimary,
                    fontFamily = Inter,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 15.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    // The detected family stays visible when a name replaces
                    // it in the title - the name is what it is to the user,
                    // the family is what Katydid actually matched.
                    text = if (customName != null) {
                        "${tracker.type.label} \u00b7 ID ${tracker.shortId}"
                    } else {
                        "ID ${tracker.shortId}"
                    },
                    color = KatydidColors.TextMuted,
                    fontFamily = Inter,
                    fontSize = 12.sp,
                    maxLines = 1,
                )
            }
            // Injected test data is labelled as such, so a fabricated tracker
            // can never be mistaken for a real sighting while debugging. The
            // AVAILABLE guard means this comparison is dead code in a release
            // build, and TRACKER_ID is empty there so it could not match a
            // genuine device even if the guard were dropped.
            if (DebugTestTracker.AVAILABLE && tracker.id == DebugTestTracker.TRACKER_ID) {
                Spacer(modifier = Modifier.width(8.dp))
                StatusChip(label = "TEST", tone = ChipTone.NEUTRAL)
            }
            if (tracker.flagged) {
                Spacer(modifier = Modifier.width(8.dp))
                StatusChip(label = "Flagged", tone = ChipTone.AMBER)
            }
        }

        Spacer(modifier = Modifier.height(13.dp))

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .background(KatydidColors.BackgroundBase.copy(alpha = 0.55f))
                .padding(vertical = 11.dp),
        ) {
            StatCell(
                value = tracker.windows.toString(),
                label = if (tracker.windows == 1) "time" else "times",
                tone = accent,
                modifier = Modifier.weight(1f),
            )
            StatCell(
                value = minutesOf(tracker.spanMs).toString(),
                label = if (minutesOf(tracker.spanMs) == 1L) "minute" else "minutes",
                tone = accent,
                modifier = Modifier.weight(1f),
            )
            StatCell(
                value = movedWithYou(sightings),
                label = "moved with you",
                tone = accent,
                modifier = Modifier.weight(1f),
            )
        }

        Spacer(modifier = Modifier.height(12.dp))

        TimelineStrip(
            hasFix = sightings.sortedBy { it.atMs }
                .map { it.latitude != null && it.longitude != null },
            tone = accent,
        )

        Spacer(modifier = Modifier.height(7.dp))

        Text(
            text = "first seen ${occasionTime(tracker.firstSeenMs)} · " +
                "last seen ${occasionTime(tracker.lastSeenMs)} · hollow = no location",
            color = KatydidColors.TextFaint,
            fontFamily = Inter,
            fontSize = 10.5.sp,
            lineHeight = 15.sp,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth(),
        )

        if (tracker.flagged) {
            Spacer(modifier = Modifier.height(10.dp))
            Text(
                text = "May be following you — best-effort, not proof.",
                color = accent,
                fontFamily = SpaceGrotesk,
                fontWeight = FontWeight.SemiBold,
                fontSize = 12.5.sp,
                lineHeight = 17.sp,
            )
            Text(
                text = "A tracker can turn up repeatedly for innocent reasons: a " +
                    "neighbor on the same commute, a tag in a bag on the same bus. " +
                    "This says the pattern is there, not that someone put it there.",
                color = KatydidColors.TextMuted,
                fontFamily = Inter,
                fontSize = 11.sp,
                lineHeight = 16.sp,
            )
        } else {
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = "Not flagged — below the threshold so far.",
                color = KatydidColors.TextDimmer,
                fontFamily = Inter,
                fontSize = 11.sp,
            )
        }

        // Claiming the tracker sits above deleting it, because they are not
        // alternatives and the quieter one is almost always what the user
        // wants. Deleting clears the record and the tracker simply starts
        // accumulating occasions again from zero; claiming it stops it
        // counting toward the verdict at all. Without both on screen together,
        // "delete" reads as "make this stop", which it does not.
        Spacer(modifier = Modifier.height(12.dp))
        OwnershipActions(
            isMine = isMine,
            snoozedUntilMs = null,
            onMarkMine = onMarkMine,
            onUnmarkMine = onUnmarkMine,
            onSnooze = { },
            // No snooze here. A tracker reaches this card by having recurred
            // over tens of minutes, so an hour of quiet would elapse before it
            // could say anything again - the honest choices are "this is mine"
            // or leave it alone.
            showSnooze = false,
        )

        Spacer(modifier = Modifier.height(10.dp))
        SmallAction(
            label = if (confirming) "Confirm delete" else "Delete this tracker",
            tone = if (confirming) KatydidColors.Red else KatydidColors.TextFaint,
            enabled = !busy,
            onClick = {
                if (confirming) {
                    confirming = false
                    onForget()
                } else {
                    confirming = true
                }
            },
        )
    }
}

/**
 * Local wall-clock time, e.g. "2:14 PM".
 *
 * Deliberately local and deliberately not the evidence report's format: the
 * report anchors every time to UTC because it is handed to a third party who
 * cannot be assumed to share a timezone, whereas this screen is read by the
 * person who was there, for whom "2:14 PM" is the only version that means
 * anything.
 */
private fun occasionTime(atMs: Long): String {
    // A bare clock time is ambiguous the moment a record spans midnight:
    // "2:14 PM" could be today or a week ago. The day comes with it, in both
    // the summary and the sightings list, since both read this.
    val time = SimpleDateFormat("h:mm a", Locale.getDefault()).format(Date(atMs))
    return if (android.text.format.DateUtils.isToday(atMs)) {
        "Today $time"
    } else {
        SimpleDateFormat("MMM d", Locale.getDefault()).format(Date(atMs)) + ", $time"
    }
}

/**
 * Where an occasion happened, in the only terms this app can honestly use.
 *
 * **There is no street name here and there cannot be one.** Turning a
 * coordinate into "Oak St & 3rd" needs a geocoder, every geocoder is a network
 * service, and sending the user's positions to one would break the single
 * promise this whole app is built on. So a placed occasion shows its own
 * coordinate and an unplaced one says so plainly.
 *
 * Precision is trimmed to four decimals — roughly 11 m, which is finer than
 * the fix itself and keeps the row readable.
 */
private fun coarseCoordsOf(sighting: FollowMeLog.Record.Sighting): String {
    val lat = sighting.latitude
    val lon = sighting.longitude
    return if (lat != null && lon != null) {
        String.format(Locale.US, "%.4f, %.4f", lat, lon)
    } else {
        "no location fix"
    }
}

/**
 * Whether the tracker actually travelled with the user, or merely sat where it
 * was first heard.
 *
 * Answers **"unknown" rather than "no"** when fewer than two occasions carried
 * a position — a tracker seen five times with no fixes has not been shown to
 * stay put, it has simply not been observed moving, and those are different
 * claims. Display only: nothing here feeds the flagging decision.
 */
private fun movedWithYou(sightings: List<FollowMeLog.Record.Sighting>): String {
    val placed = sightings.filter { it.latitude != null && it.longitude != null }
    if (placed.size < 2) return "unknown"
    val lats = placed.mapNotNull { it.latitude }
    val lons = placed.mapNotNull { it.longitude }
    // Rough metres: 111_320 m per degree of latitude, scaled for longitude.
    val latSpan = (lats.max() - lats.min()) * 111_320.0
    val midLat = Math.toRadians((lats.max() + lats.min()) / 2.0)
    val lonSpan = (lons.max() - lons.min()) * 111_320.0 * kotlin.math.cos(midLat)
    val moved = kotlin.math.hypot(latSpan, lonSpan) > MOVED_THRESHOLD_METERS
    return if (moved) "yes" else "no"
}

/**
 * How far apart two occasions must be before the tracker counts as having
 * moved with the user. Set well above a typical GPS error so a stationary tag
 * jittering between fixes is not reported as travelling.
 */
private const val MOVED_THRESHOLD_METERS = 150.0


/**
 * "Seen on 3 separate occasions over 47 minutes".
 *
 * Occasions rather than sightings, because one record is one
 * [Tuning.FOLLOW_WINDOW_MS] window and a tracker in the next seat advertises
 * thousands of times inside one of those. Reporting the raw count would make an
 * ordinary encounter look overwhelming - see [FollowMeEngine].
 */
private fun occasionsLine(tracker: WatchedTracker): String {
    val occasions = if (tracker.windows == 1) {
        "Seen once"
    } else {
        "Seen on ${tracker.windows} separate occasions"
    }
    val span = tracker.spanMs
    return if (span < TimeUnit.MINUTES.toMillis(1)) {
        "$occasions, within a minute"
    } else {
        "$occasions over ${durationOf(span)}"
    }
}

private fun durationOf(millis: Long): String {
    val minutes = TimeUnit.MILLISECONDS.toMinutes(millis)
    if (minutes < 60) return "$minutes minutes"
    val hours = minutes / 60
    val rest = minutes % 60
    val hourPart = if (hours == 1L) "1 hour" else "$hours hours"
    return if (rest == 0L) hourPart else "$hourPart ${rest}m"
}

private fun agoOf(atMs: Long): String {
    val delta = System.currentTimeMillis() - atMs
    val minutes = TimeUnit.MILLISECONDS.toMinutes(delta)
    return when {
        minutes < 1 -> "just now"
        minutes < 60 -> "$minutes minutes ago"
        else -> "${durationOf(delta)} ago"
    }
}

private fun minutesOf(millis: Long): Long = TimeUnit.MILLISECONDS.toMinutes(millis)

/**
 * The "send somewhere safe" action.
 *
 * ## Why it is one tap
 *
 * Reaching this screen already cost the user their code or safe word, so a
 * confirmation here would be asking the same question twice. The share sheet is
 * the confirmation: tapping this draws the report and opens the phone's own
 * chooser, and nothing goes anywhere until an app is picked in it.
 *
 * ## Why there is no account and no upload
 *
 * The point of the native sheet is that the user sends through something they
 * already have and already trust - Messages, their own email, Signal, a notes
 * app, a cloud drive. Katydid adds no destination of its own, so there is
 * nothing to sign up for, nothing to configure, and no server of ours that ever
 * holds a copy. It also means the app never learns where the copy went, which
 * for this feature's users is the more important half.
 */
@Composable
private fun FollowMeSendBlock(
    state: FollowMeState,
    onSend: () -> Unit,
) {
    // Both halves matter: nothing to report on, or a report already being
    // drawn. Either way the tap would do nothing, so the button says so.
    val ready = state.canSend && !state.sharing

    PrimaryButton(
        label = when {
            state.sharing -> "Preparing the report…"
            else -> "Send somewhere safe"
        },
        // Guarded here as well as by `enabled`, so the "never open an empty
        // share sheet" rule does not rest on the button's appearance alone.
        // FollowMeEngine.shareReport refuses on an empty flagged set too.
        onClick = { if (ready) onSend() },
        tone = if (ready) Tuning.FollowSend else Tuning.FollowSend.copy(alpha = 0.5f),
        enabled = ready,
    )

    Spacer(modifier = Modifier.height(7.dp))
    Text(
        text = if (state.canSend) {
            "Creates a clear, printable record of what has been flagged — what the " +
                "tracker was, when it turned up, and where you were — and opens your " +
                "phone's usual share sheet so you can send it with Messages, email, " +
                "Signal, or anything else you already use."
        } else {
            "Nothing is flagged yet, so there is nothing to send. This turns on by " +
                "itself as soon as a tracker meets the repeat threshold."
        },
        color = Color.White.copy(alpha = 0.5f),
        fontSize = 12.sp,
        lineHeight = 17.sp,
    )

    state.shareError?.let { error ->
        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = error,
            color = Tuning.AmberBanner,
            fontSize = 12.sp,
            lineHeight = 17.sp,
        )
    }

    state.lastSendAtMs?.let { at ->
        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = "You last sent a copy ${agoOf(at)}.",
            color = Color.White.copy(alpha = 0.45f),
            fontSize = 12.sp,
        )
    }
}

/**
 * The reminder prompt, shown only when there is something new to send.
 *
 * ## The rules it follows
 *
 * It appears when a tracker has been flagged that the last sent copy did not
 * cover, or when one that was already flagged has turned up again since - see
 * [FollowMeEngine.hasNewEvidence]. It does not appear merely because evidence
 * exists, and it never appears twice for the same evidence.
 *
 * "Not now" is the same size as "Send a copy" and sits beside it, for the same
 * reason the consent screen's cancel does: a prompt whose dismissal is a small
 * grey word in a corner is not offering a choice. Dismissing it is remembered
 * for this evidence only, and only for this session - nothing about a
 * dismissal is written down.
 */
@Composable
private fun FollowMeNudge(
    sharing: Boolean,
    onSend: () -> Unit,
    onDismiss: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(Tuning.FollowNudgeFill)
            .border(1.dp, Tuning.FollowSend.copy(alpha = 0.55f), RoundedCornerShape(10.dp))
            .padding(12.dp),
    ) {
        Text(
            text = "You have new tracker evidence",
            color = Color.White,
            fontSize = 14.sp,
            fontWeight = FontWeight.Bold,
        )
        Spacer(modifier = Modifier.height(5.dp))
        Text(
            text = "Send a copy somewhere safe? Keeping a record off this phone means " +
                "it still exists if the phone is lost, taken or wiped. It stays here " +
                "as well — sending does not remove anything.",
            color = Color.White.copy(alpha = 0.75f),
            fontSize = 12.sp,
            lineHeight = 17.sp,
        )
        Spacer(modifier = Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            SmallAction(
                label = if (sharing) "Preparing…" else "Send a copy",
                tone = Tuning.FollowSend,
                enabled = !sharing,
                onClick = onSend,
            )
            SmallAction(
                label = "Not now",
                tone = Color.White.copy(alpha = 0.3f),
                enabled = true,
                onClick = onDismiss,
            )
        }
    }
}

/**
 * The consent wording, verbatim as agreed.
 *
 * A raw string rather than a concatenation precisely so that it stays verbatim:
 * nobody editing the layout around it can quietly re-wrap a line or drop an em
 * dash, and a diff against the agreed text is a straight comparison. The blank
 * lines are part of it.
 */
private val CONSENT_TEXT = """
    Katydid saves the camera map and the map areas you download — that's public map data, nothing about you.

    Following me is the only part that keeps a record about you — the trackers near you and where you were — so it can spot the pattern that looks like you are being followed, not one tracker you walked past once.

    That record stays on your phone and never leaves your device — not to us, not to anyone. Opening it, or erasing it, needs a code or safe word only you know — so no one can get into it on your phone but you. Delete it anytime.

    It's off until you turn it on.
""".trimIndent()

@Composable
fun FollowMeNote(text: String) {
    Row(verticalAlignment = Alignment.Top) {
        Text(
            text = "•",
            color = Color.White.copy(alpha = 0.35f),
            fontSize = 12.sp,
            lineHeight = 17.sp,
            modifier = Modifier.width(12.dp),
        )
        Text(
            text = text,
            color = Color.White.copy(alpha = 0.6f),
            fontSize = 12.sp,
            lineHeight = 17.sp,
            modifier = Modifier.weight(1f),
        )
    }
}

/**
 * A full-width button, outlined in its tone rather than filled.
 *
 * [enabled] defaults to true so the seventeen existing call sites are
 * unaffected. When false the button is genuinely inert rather than merely
 * dimmed: `clickable(enabled = false)` takes it out of the gesture and
 * accessibility trees entirely, so there is no ripple, no click, and nothing
 * for a screen reader to offer. A button that looks pressable, animates when
 * pressed and then does nothing is worse than one that is plainly off - which
 * is exactly the confusion this parameter was added to fix.
 */
@Composable
fun PrimaryButton(
    label: String,
    onClick: () -> Unit,
    tone: Color,
    enabled: Boolean = true,
) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .fillMaxWidth()
            .height(48.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(if (enabled) Color(0xFF181F26) else Color(0xFF131820))
            .border(
                1.5.dp,
                if (enabled) tone else tone.copy(alpha = 0.25f),
                RoundedCornerShape(10.dp),
            )
            .clickable(enabled = enabled) { onClick() },
    ) {
        Text(
            text = label,
            color = if (enabled) Color.White else Color.White.copy(alpha = 0.32f),
            fontSize = 14.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** A compact outlined action, for the destructive bits on a row. */
@Composable
fun SmallAction(
    label: String,
    tone: Color,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .height(34.dp)
            .clip(RoundedCornerShape(8.dp))
            .border(1.dp, tone, RoundedCornerShape(8.dp))
            .clickable(enabled = enabled) { onClick() }
            .padding(horizontal = 12.dp),
    ) {
        Text(
            text = label,
            color = Color.White.copy(alpha = if (enabled) 0.85f else 0.4f),
            fontSize = 12.sp,
            maxLines = 1,
        )
    }
}
