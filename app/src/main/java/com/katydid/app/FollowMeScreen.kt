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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.util.concurrent.TimeUnit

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
    modifier: Modifier = Modifier,
) {
    // Which sub-screen is showing. Session state: a user who backs out of the
    // consent screen and comes back should see the explanation again, not land
    // mid-flow at a confirm button.
    var showingEnable by remember { mutableStateOf(false) }
    var showingLockSetup by remember { mutableStateOf(false) }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(Color(0xFF0E1216)),
    ) {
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
}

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
 * One row per tracker, each saying how many separate occasions it has been seen
 * on and over how long. A flagged row says "may be following you" and
 * immediately qualifies it, because the honest version of this claim has the
 * caveat attached to it rather than two screens away.
 */
@Composable
private fun FollowMeWatchList(
    state: FollowMeState,
    onRelock: () -> Unit,
    onDisable: () -> Unit,
    onClearHistory: () -> Unit,
    onForget: (String) -> Unit,
    onSend: () -> Unit,
    onDismissNudge: () -> Unit,
    onInjectTestSighting: () -> Unit,
) {
    var confirmingClear by remember { mutableStateOf(false) }
    var confirmingOff by remember { mutableStateOf(false) }

    Column(modifier = Modifier.fillMaxSize()) {
        Column(modifier = Modifier.padding(horizontal = 16.dp)) {
            Spacer(modifier = Modifier.height(16.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Following me",
                        color = Color.White,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        text = if (state.flaggedCount > 0) {
                            "On · open · ${state.flaggedCount} flagged"
                        } else {
                            "On · open · watching"
                        },
                        color = if (state.flaggedCount > 0) {
                            Tuning.AmberBanner
                        } else {
                            Color.White.copy(alpha = 0.5f)
                        },
                        fontSize = 13.sp,
                    )
                }
                SmallAction(
                    label = if (confirmingOff) "Confirm off" else "Turn off",
                    tone = if (confirmingOff) Tuning.RedBanner else Color.White.copy(alpha = 0.3f),
                    enabled = !state.busy,
                    onClick = {
                        if (confirmingOff) onDisable() else confirmingOff = true
                    },
                )
            }

            if (confirmingOff) {
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = "Turning this off deletes everything it has saved, and " +
                        "destroys the key with it. Tap “Confirm off” again to do it.",
                    color = Tuning.AmberBanner,
                    fontSize = 12.sp,
                    lineHeight = 17.sp,
                )
            }

            Spacer(modifier = Modifier.height(8.dp))
            // Shutting it manually, rather than waiting for the app to leave
            // the foreground. One tap, no confirm: locking is never the
            // destructive direction.
            SmallAction(
                label = "Lock now",
                tone = Tuning.LensCamera,
                enabled = !state.busy,
                onClick = onRelock,
            )

            if (state.nudgeVisible) {
                Spacer(modifier = Modifier.height(12.dp))
                FollowMeNudge(
                    sharing = state.sharing,
                    onSend = onSend,
                    onDismiss = onDismissNudge,
                )
            }

            Spacer(modifier = Modifier.height(12.dp))
            FollowMeSendBlock(
                state = state,
                onSend = onSend,
            )

            // Debug builds only, and the whole block compiles out of a release
            // one because BuildConfig.DEBUG is a compile-time constant. The
            // engine re-checks it too - see FollowMeEngine.injectDebugSighting.
            if (BuildConfig.DEBUG) {
                Spacer(modifier = Modifier.height(10.dp))
                SmallAction(
                    label = "DEBUG: add test tracker",
                    tone = Tuning.AmberBanner,
                    enabled = !state.busy,
                    onClick = onInjectTestSighting,
                )
                Spacer(modifier = Modifier.height(5.dp))
                Text(
                    text = "Debug builds only. Writes one synthetic Apple Find My tag " +
                        "with ${Tuning.FOLLOW_MIN_WINDOWS}+ occasions over more than " +
                        "${minutesOf(Tuning.FOLLOW_MIN_SPAN_MS)} minutes, so it crosses " +
                        "the real threshold and “Send somewhere safe” switches on. " +
                        "Clear history removes it.",
                    color = Tuning.AmberBanner.copy(alpha = 0.7f),
                    fontSize = 11.sp,
                    lineHeight = 15.sp,
                )
            }

            Spacer(modifier = Modifier.height(12.dp))
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(Color(0xFF181F26))
                    .padding(10.dp),
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    FollowMeNote(
                        "A tracker is flagged after it turns up on " +
                            "${Tuning.FOLLOW_MIN_WINDOWS} or more separate occasions " +
                            "spanning at least ${minutesOf(Tuning.FOLLOW_MIN_SPAN_MS)} " +
                            "minutes.",
                    )
                    FollowMeNote(
                        "Only works while Katydid is open. A tracker following you " +
                            "while your phone is in your pocket will not be seen.",
                    )
                    FollowMeNote(
                        FollowMeCrypto.describe(state.backing),
                    )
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
            }
            Spacer(modifier = Modifier.height(10.dp))
        }

        if (state.trackers.isEmpty()) {
            Box(
                contentAlignment = Alignment.TopCenter,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(horizontal = 24.dp, vertical = 24.dp),
            ) {
                Text(
                    text = "No tracker sightings yet.\n\nThis fills in as Katydid hears " +
                        "trackers while you use it. An empty list means none have been " +
                        "heard while the app was open — not that none are there.",
                    color = Color.White.copy(alpha = 0.45f),
                    fontSize = 13.sp,
                    lineHeight = 19.sp,
                    textAlign = TextAlign.Center,
                )
            }
        } else {
            LazyColumn(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp),
            ) {
                items(state.trackers, key = { it.id }) { tracker ->
                    WatchedTrackerCard(
                        tracker = tracker,
                        busy = state.busy,
                        onForget = { onForget(tracker.id) },
                    )
                }
            }
        }

        Column(modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 16.dp)) {
            if (confirmingClear) {
                Text(
                    text = "This wipes every sighting. Tap “Confirm clear” again to do it.",
                    color = Tuning.AmberBanner,
                    fontSize = 12.sp,
                    lineHeight = 17.sp,
                )
                Spacer(modifier = Modifier.height(8.dp))
            }
            PrimaryButton(
                label = when {
                    state.busy -> "Working…"
                    confirmingClear -> "Confirm clear"
                    else -> "Clear history"
                },
                onClick = {
                    if (state.busy) return@PrimaryButton
                    if (confirmingClear) {
                        confirmingClear = false
                        onClearHistory()
                    } else {
                        confirmingClear = true
                    }
                },
                tone = if (confirmingClear) Tuning.RedBanner else Color.White.copy(alpha = 0.3f),
            )
        }
    }
}

/**
 * One watched tracker.
 *
 * The counts come first and the verdict second, so the user reads the evidence
 * before the label rather than being handed a conclusion to trust. "3 occasions
 * over 47 minutes" is something they can check against their own memory of
 * where they have been; "may be following you" is only ever a reading of it.
 */
@Composable
private fun WatchedTrackerCard(
    tracker: WatchedTracker,
    busy: Boolean,
    onForget: () -> Unit,
) {
    var confirming by remember { mutableStateOf(false) }
    val accent = if (tracker.flagged) Tuning.FollowFlagged else Tuning.FollowWatching

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 3.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(if (tracker.flagged) Color(0xFF241518) else Color(0xFF161C22))
            .padding(10.dp),
    ) {
        Row(verticalAlignment = Alignment.Top) {
            Box(
                modifier = Modifier
                    .padding(top = 3.dp)
                    .size(9.dp)
                    .clip(CircleShape)
                    .background(accent),
            )
            Spacer(modifier = Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = tracker.type.label,
                    color = if (tracker.flagged) Color(0xFFFF9FA8) else Color.White,
                    fontSize = 14.sp,
                    fontWeight = if (tracker.flagged) FontWeight.Bold else FontWeight.Normal,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = tracker.shortId,
                    color = Color.White.copy(alpha = 0.55f),
                    fontSize = 12.sp,
                )
                Spacer(modifier = Modifier.height(5.dp))
                Text(
                    text = occasionsLine(tracker),
                    color = Color.White.copy(alpha = 0.75f),
                    fontSize = 12.sp,
                    lineHeight = 17.sp,
                )
                Text(
                    text = "Last seen ${agoOf(tracker.lastSeenMs)}",
                    color = Color.White.copy(alpha = 0.45f),
                    fontSize = 11.sp,
                )

                if (tracker.flagged) {
                    Spacer(modifier = Modifier.height(7.dp))
                    Text(
                        text = "May be following you — best-effort, not proof.",
                        color = Color(0xFFFF9FA8),
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        lineHeight = 17.sp,
                    )
                    Text(
                        text = "A tracker can turn up repeatedly for innocent reasons: " +
                            "a neighbour on the same commute, a tag in a bag on the same " +
                            "bus. This says the pattern is there, not that someone put " +
                            "it there.",
                        color = Color.White.copy(alpha = 0.6f),
                        fontSize = 11.sp,
                        lineHeight = 16.sp,
                    )
                } else {
                    Spacer(modifier = Modifier.height(5.dp))
                    Text(
                        text = "Not flagged — below the threshold so far.",
                        color = Color.White.copy(alpha = 0.45f),
                        fontSize = 11.sp,
                    )
                }

                Spacer(modifier = Modifier.height(8.dp))
                SmallAction(
                    label = if (confirming) "Confirm delete" else "Delete this tracker",
                    tone = if (confirming) Tuning.RedBanner else Color.White.copy(alpha = 0.28f),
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
    }
}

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
