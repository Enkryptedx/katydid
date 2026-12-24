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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import java.util.concurrent.TimeUnit

/**
 * The lock: choosing a secret, the no-recovery warning, the recovery code, and
 * the unlock prompt.
 *
 * ## What these screens are responsible for
 *
 * Only the asking. Every guarantee lives in [FollowMeSecret] and
 * [FollowMeCrypto] — there is no check here that an attacker could skip by
 * patching a boolean, because without the data key the records are bytes.
 * That separation is deliberate: a lock screen that is the only thing between
 * someone and the data is theatre, and this one is not load-bearing.
 *
 * ## The wording
 *
 * Plain language throughout, to be fine-tuned on the device. Two rules held to
 * even before that pass: the no-recovery warning is stated before the secret is
 * committed rather than after, and the recovery code screen says where *not* to
 * keep it. Someone setting this up is worried about a specific person, and a
 * recovery code in a shared cloud note or a kitchen drawer hands that person
 * the key.
 */

/** Where the setup flow has got to. Composition state: backing out starts over. */
private enum class SetupStep { CHOOSE, ENTER, WARN, RECOVERY_OFFER }

/**
 * Lock setup, shown immediately after the consent confirm on first enable.
 *
 * The order is fixed and matters: choose the kind, enter it twice, read and
 * acknowledge that nobody can recover it, *then* decide about a recovery code.
 * The warning sits before the recovery offer so that the offer reads as the
 * answer to a problem the user has just understood, rather than as a formality.
 */
@Composable
fun FollowMeLockSetup(
    busy: Boolean,
    error: String?,
    recoveryCode: String?,
    onCreate: (secret: String, kind: FollowMeSecret.Kind, withRecovery: Boolean) -> Unit,
    onRecoveryAcknowledged: () -> Unit,
    onCancel: () -> Unit,
) {
    var step by remember { mutableStateOf(SetupStep.CHOOSE) }
    var kind by remember { mutableStateOf(FollowMeSecret.Kind.PIN) }
    var first by remember { mutableStateOf("") }
    var second by remember { mutableStateOf("") }
    var complaint by remember { mutableStateOf<String?>(null) }
    var acknowledged by remember { mutableStateOf(false) }

    // The code exists for one screen only, and that screen wins over whatever
    // step the flow was on when it arrived.
    if (recoveryCode != null) {
        RecoveryCodeScreen(code = recoveryCode, onDone = onRecoveryAcknowledged)
        return
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp),
    ) {
        Spacer(modifier = Modifier.height(16.dp))
        Text(
            text = "Lock this record",
            color = Color.White,
            fontSize = 18.sp,
            fontWeight = FontWeight.Bold,
        )
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            text = when (step) {
                SetupStep.CHOOSE -> "Step 1 of 3 — choose"
                SetupStep.ENTER -> "Step 1 of 3 — set it"
                SetupStep.WARN -> "Step 2 of 3 — the catch"
                SetupStep.RECOVERY_OFFER -> "Step 3 of 3 — a spare key"
            },
            color = Color.White.copy(alpha = 0.5f),
            fontSize = 13.sp,
        )
        Spacer(modifier = Modifier.height(16.dp))

        when (step) {
            SetupStep.CHOOSE -> {
                Text(
                    text = "Pick how you want to open Following me. You will need it " +
                        "every time you look at the record, clear it, or turn it off.",
                    color = Color.White.copy(alpha = 0.8f),
                    fontSize = 14.sp,
                    lineHeight = 20.sp,
                )
                Spacer(modifier = Modifier.height(16.dp))
                ChoiceRow(
                    title = "A ${Tuning.FOLLOW_PIN_DIGITS}-digit code",
                    body = "Quick to type. Choose something that is not your phone " +
                        "unlock code and not a birthday.",
                    selected = kind == FollowMeSecret.Kind.PIN,
                    onClick = { kind = FollowMeSecret.Kind.PIN },
                )
                Spacer(modifier = Modifier.height(8.dp))
                ChoiceRow(
                    title = "A safe word",
                    body = "Harder to guess, slower to type. Any words you will " +
                        "remember — at least ${Tuning.FOLLOW_PHRASE_MIN_CHARS} characters.",
                    selected = kind == FollowMeSecret.Kind.PHRASE,
                    onClick = { kind = FollowMeSecret.Kind.PHRASE },
                )
                Spacer(modifier = Modifier.height(10.dp))
                FollowMeNote(
                    "No fingerprint and no face. Those can be used on you while you " +
                        "are holding the phone; something you know cannot.",
                )
                Spacer(modifier = Modifier.height(16.dp))
                TwoButtons(
                    cancelLabel = "Back",
                    onCancel = onCancel,
                    confirmLabel = "Next",
                    confirmTone = Tuning.LensCamera,
                    onConfirm = {
                        first = ""
                        second = ""
                        complaint = null
                        step = SetupStep.ENTER
                    },
                )
            }

            SetupStep.ENTER -> {
                val isPin = kind == FollowMeSecret.Kind.PIN
                Text(
                    text = if (isPin) {
                        "Enter a ${Tuning.FOLLOW_PIN_DIGITS}-digit code, twice."
                    } else {
                        "Enter your safe word, twice."
                    },
                    color = Color.White.copy(alpha = 0.8f),
                    fontSize = 14.sp,
                    lineHeight = 20.sp,
                )
                Spacer(modifier = Modifier.height(14.dp))
                SecretField(
                    value = first,
                    onValueChange = {
                        first = sanitise(it, kind)
                        complaint = null
                    },
                    placeholder = if (isPin) "Code" else "Safe word",
                    numeric = isPin,
                )
                Spacer(modifier = Modifier.height(8.dp))
                SecretField(
                    value = second,
                    onValueChange = {
                        second = sanitise(it, kind)
                        complaint = null
                    },
                    placeholder = "Again",
                    numeric = isPin,
                )
                complaint?.let {
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(text = it, color = Tuning.AmberBanner, fontSize = 12.sp)
                }
                Spacer(modifier = Modifier.height(16.dp))
                TwoButtons(
                    cancelLabel = "Back",
                    onCancel = { step = SetupStep.CHOOSE },
                    confirmLabel = "Next",
                    confirmTone = Tuning.LensCamera,
                    onConfirm = {
                        val reason = FollowMeSecret.reject(first, kind)
                        complaint = when {
                            reason != null -> reason
                            first != second -> "Those do not match."
                            else -> null
                        }
                        if (complaint == null) step = SetupStep.WARN
                    },
                )
            }

            SetupStep.WARN -> {
                // The one screen in this flow with no soft edges. Stated before
                // the secret is committed, because afterwards is too late to be
                // a warning at all.
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(Color(0xFF2A1618))
                        .border(1.dp, Tuning.RedBanner, RoundedCornerShape(10.dp))
                        .padding(14.dp),
                ) {
                    Column {
                        Text(
                            text = "If you forget it, the record is gone.",
                            color = Color(0xFFFF9FA8),
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Bold,
                            lineHeight = 21.sp,
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            text = "There is no reset. Nobody can unlock it for you — not " +
                                "us, not Google, not a repair shop, not anyone with the " +
                                "phone. We do not hold a copy and there is no way for us " +
                                "to make one. That is the whole point of it, and it cuts " +
                                "both ways.",
                            color = Color.White.copy(alpha = 0.85f),
                            fontSize = 14.sp,
                            lineHeight = 20.sp,
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            text = "Forgetting it does not harm anything else. Katydid keeps " +
                                "working; only this record stays shut.",
                            color = Color.White.copy(alpha = 0.6f),
                            fontSize = 13.sp,
                            lineHeight = 19.sp,
                        )
                    }
                }
                Spacer(modifier = Modifier.height(14.dp))
                AcknowledgeRow(
                    checked = acknowledged,
                    label = "I understand that if I forget it, no one can recover the record.",
                    onToggle = { acknowledged = !acknowledged },
                )
                Spacer(modifier = Modifier.height(16.dp))
                TwoButtons(
                    cancelLabel = "Back",
                    onCancel = { step = SetupStep.ENTER },
                    confirmLabel = "I understand",
                    confirmTone = if (acknowledged) Tuning.AmberBanner else Color.White.copy(alpha = 0.2f),
                    onConfirm = { if (acknowledged) step = SetupStep.RECOVERY_OFFER },
                )
            }

            SetupStep.RECOVERY_OFFER -> {
                Text(
                    text = "Want a spare key?",
                    color = Color.White,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold,
                )
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = "Katydid can make a one-time recovery code you write down and " +
                        "keep off this phone. It opens the record if you ever forget " +
                        "your " +
                        (if (kind == FollowMeSecret.Kind.PIN) "code" else "safe word") +
                        ". You will see it once, on the next screen, and never again.",
                    color = Color.White.copy(alpha = 0.8f),
                    fontSize = 14.sp,
                    lineHeight = 20.sp,
                )
                Spacer(modifier = Modifier.height(10.dp))
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    FollowMeNote(
                        "Keep it somewhere the person you are worried about cannot " +
                            "reach — not in this phone, not in a shared account, not in " +
                            "a drawer at home if that is where the worry is.",
                    )
                    FollowMeNote(
                        "Anyone who has the code can open the record on this phone. It " +
                            "is a second key, so it is also a second thing to lose.",
                    )
                    FollowMeNote(
                        "Skipping it is a perfectly reasonable choice. Fewer keys, " +
                            "fewer ways in.",
                    )
                }
                error?.let {
                    Spacer(modifier = Modifier.height(10.dp))
                    Text(text = it, color = Tuning.RedBanner, fontSize = 13.sp)
                }
                Spacer(modifier = Modifier.height(16.dp))
                PrimaryButton(
                    label = if (busy) "Setting up…" else "Make a recovery code",
                    onClick = { if (!busy) onCreate(first, kind, true) },
                    tone = Tuning.GreenBanner,
                )
                Spacer(modifier = Modifier.height(8.dp))
                PrimaryButton(
                    label = if (busy) "Setting up…" else "No thanks — just the " +
                        (if (kind == FollowMeSecret.Kind.PIN) "code" else "safe word"),
                    onClick = { if (!busy) onCreate(first, kind, false) },
                    tone = Color.White.copy(alpha = 0.35f),
                )
                Spacer(modifier = Modifier.height(8.dp))
                PrimaryButton(
                    label = "Back",
                    onClick = { if (!busy) step = SetupStep.WARN },
                    tone = Color.White.copy(alpha = 0.2f),
                )
            }
        }
        Spacer(modifier = Modifier.height(28.dp))
    }
}

/**
 * The recovery code, shown exactly once.
 *
 * Monospaced and grouped in fours, because this gets copied onto paper by hand
 * more often than it gets pasted. The confirm is deliberately a two-step
 * acknowledgement rather than a plain "Done": the code is unrecoverable the
 * instant this screen leaves, and a single stray tap should not be what costs
 * it.
 */
@Composable
private fun RecoveryCodeScreen(code: String, onDone: () -> Unit) {
    val clipboard = LocalClipboardManager.current
    var copied by remember { mutableStateOf(false) }
    var confirming by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp),
    ) {
        Spacer(modifier = Modifier.height(16.dp))
        Text(
            text = "Your recovery code",
            color = Color.White,
            fontSize = 18.sp,
            fontWeight = FontWeight.Bold,
        )
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            text = "Shown once. Write it down now.",
            color = Tuning.AmberBanner,
            fontSize = 13.sp,
        )
        Spacer(modifier = Modifier.height(16.dp))

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(10.dp))
                .background(Color(0xFF101820))
                .border(1.dp, Tuning.LensCamera, RoundedCornerShape(10.dp))
                .padding(14.dp),
        ) {
            Text(
                text = code,
                color = Color.White,
                fontSize = 17.sp,
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.Bold,
                lineHeight = 26.sp,
            )
        }

        Spacer(modifier = Modifier.height(12.dp))
        PrimaryButton(
            label = if (copied) "Copied" else "Copy",
            onClick = {
                clipboard.setText(AnnotatedString(code))
                copied = true
            },
            tone = Color.White.copy(alpha = 0.35f),
        )
        Spacer(modifier = Modifier.height(12.dp))
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            FollowMeNote(
                "Store it away from this phone and away from anyone you are hiding " +
                    "from. On paper somewhere only you go is better than a note app.",
            )
            FollowMeNote(
                "If you copied it, the clipboard may keep it for a while and other " +
                    "apps can sometimes read that. Paste it where it is going, then " +
                    "copy something else over it.",
            )
            FollowMeNote(
                "Letters and digits only, and it is not case-sensitive. Dashes are " +
                    "there to help you read it — you can leave them out when typing.",
            )
        }

        Spacer(modifier = Modifier.height(18.dp))
        if (confirming) {
            Text(
                text = "Once you continue, this code is never shown again.",
                color = Tuning.AmberBanner,
                fontSize = 12.sp,
                lineHeight = 17.sp,
            )
            Spacer(modifier = Modifier.height(8.dp))
        }
        PrimaryButton(
            label = if (confirming) "Yes, I have saved it" else "I have saved it",
            onClick = { if (confirming) onDone() else confirming = true },
            tone = if (confirming) Tuning.GreenBanner else Color.White.copy(alpha = 0.35f),
        )
        Spacer(modifier = Modifier.height(28.dp))
    }
}

/**
 * The unlock prompt: enabled, but shut.
 *
 * This is what every app start lands on while Following me is on, and what
 * coming back from the background lands on too. That is the cost of the lock
 * meaning something to somebody holding the phone, and the screen says so
 * rather than making the user wonder why it keeps asking.
 */
@Composable
fun FollowMeUnlockScreen(
    state: FollowMeState,
    onUnlock: (entry: String, viaRecovery: Boolean) -> Unit,
) {
    var entry by remember { mutableStateOf("") }
    var usingRecovery by remember { mutableStateOf(false) }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }

    val isPin = state.lockKind == FollowMeSecret.Kind.PIN && !usingRecovery
    val waitMs = (state.waitUntilMs - now).coerceAtLeast(0L)
    val waiting = waitMs > 0L

    // Ticks only while there is a countdown to draw, so an idle unlock screen
    // is not waking the composition once a second for nothing.
    LaunchedEffect(state.waitUntilMs) {
        while (state.waitUntilMs > System.currentTimeMillis()) {
            now = System.currentTimeMillis()
            delay(500L)
        }
        now = System.currentTimeMillis()
    }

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
            text = "On · locked",
            color = Tuning.LensCamera,
            fontSize = 13.sp,
        )
        Spacer(modifier = Modifier.height(16.dp))
        Text(
            text = if (usingRecovery) {
                "Enter the recovery code you saved when you set this up."
            } else {
                "Enter your " + (if (isPin) "code" else "safe word") + " to open the record."
            },
            color = Color.White.copy(alpha = 0.8f),
            fontSize = 14.sp,
            lineHeight = 20.sp,
        )

        Spacer(modifier = Modifier.height(14.dp))
        SecretField(
            value = entry,
            onValueChange = {
                entry = if (usingRecovery) {
                    it.take(64)
                } else {
                    sanitise(it, state.lockKind ?: FollowMeSecret.Kind.PHRASE)
                }
            },
            placeholder = when {
                usingRecovery -> "Recovery code"
                isPin -> "Code"
                else -> "Safe word"
            },
            numeric = isPin,
            masked = !usingRecovery,
        )

        state.unlockError?.let {
            Spacer(modifier = Modifier.height(8.dp))
            Text(text = it, color = Tuning.RedBanner, fontSize = 13.sp, lineHeight = 18.sp)
        }

        if (waiting) {
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = "Locked for another ${countdownOf(waitMs)}. Wrong tries make " +
                    "the wait longer, so the record cannot be guessed at.",
                color = Tuning.AmberBanner,
                fontSize = 12.sp,
                lineHeight = 17.sp,
            )
        } else if (state.failures > 0) {
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = "${state.failures} wrong " +
                    (if (state.failures == 1) "try" else "tries") +
                    " so far. Nothing is ever deleted for guessing wrong — the wait " +
                    "just gets longer.",
                color = Color.White.copy(alpha = 0.5f),
                fontSize = 12.sp,
                lineHeight = 17.sp,
            )
        }

        Spacer(modifier = Modifier.height(16.dp))
        PrimaryButton(
            label = when {
                state.busy -> "Checking…"
                waiting -> "Locked for ${countdownOf(waitMs)}"
                else -> "Open"
            },
            onClick = {
                if (!state.busy && !waiting && entry.isNotEmpty()) {
                    onUnlock(entry, usingRecovery)
                    entry = ""
                }
            },
            tone = if (waiting) Color.White.copy(alpha = 0.2f) else Tuning.GreenBanner,
        )

        if (state.hasRecovery) {
            Spacer(modifier = Modifier.height(8.dp))
            PrimaryButton(
                label = if (usingRecovery) {
                    "Use my " + (if (state.lockKind == FollowMeSecret.Kind.PIN) "code" else "safe word")
                } else {
                    "I forgot — use my recovery code"
                },
                onClick = {
                    usingRecovery = !usingRecovery
                    entry = ""
                },
                tone = Color.White.copy(alpha = 0.3f),
            )
        }

        Spacer(modifier = Modifier.height(16.dp))
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(10.dp))
                .background(Color(0xFF181F26))
                .padding(10.dp),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                FollowMeNote(
                    "Looking at the record, clearing it, and turning it off all need " +
                        "this. There is no way round it from inside Katydid, and no way " +
                        "round it from outside either — the record is encrypted with it.",
                )
                FollowMeNote(FollowMeCrypto.describe(state.backing))
                FollowMeNote(
                    "Katydid still watches while this is locked. Anything it hears is " +
                        "saved the next time you open the record, and is held only in " +
                        "memory until then.",
                )
                if (!state.hasRecovery) {
                    FollowMeNote(
                        "You chose not to make a recovery code, so this is the only " +
                            "way in.",
                    )
                }
            }
        }
        Spacer(modifier = Modifier.height(28.dp))
    }
}

/**
 * Keeps the typed value inside what the chosen kind permits.
 *
 * Applied as the user types rather than validated on submit, so a numeric code
 * simply cannot take a letter instead of taking one and complaining later.
 */
private fun sanitise(raw: String, kind: FollowMeSecret.Kind): String = when (kind) {
    FollowMeSecret.Kind.PIN -> raw.filter { it.isDigit() }.take(Tuning.FOLLOW_PIN_DIGITS)
    FollowMeSecret.Kind.PHRASE -> raw.take(128)
}

private fun countdownOf(millis: Long): String {
    val seconds = TimeUnit.MILLISECONDS.toSeconds(millis) + 1
    if (seconds < 60) return "${seconds}s"
    val minutes = TimeUnit.MILLISECONDS.toMinutes(millis) + 1
    if (minutes < 60) return "${minutes}m"
    val hours = TimeUnit.MILLISECONDS.toHours(millis) + 1
    return if (hours == 1L) "1 hour" else "$hours hours"
}

/**
 * A masked single-line field.
 *
 * `BasicTextField` with a hand-drawn box rather than a Material text field,
 * because the app carries no `MaterialTheme` — its theme comes from the
 * platform — and a themed component would render light-on-light against this
 * screen's dark background.
 */
@Composable
private fun SecretField(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    numeric: Boolean,
    masked: Boolean = true,
) {
    Box(
        contentAlignment = Alignment.CenterStart,
        modifier = Modifier
            .fillMaxWidth()
            .height(50.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(Color(0xFF101820))
            .border(1.dp, Color.White.copy(alpha = 0.25f), RoundedCornerShape(10.dp))
            .padding(horizontal = 12.dp),
    ) {
        BasicTextField(
            value = value,
            onValueChange = onValueChange,
            singleLine = true,
            textStyle = TextStyle(
                color = Color.White,
                fontSize = 16.sp,
                fontFamily = if (numeric || !masked) FontFamily.Monospace else FontFamily.Default,
            ),
            cursorBrush = SolidColor(Tuning.LensCamera),
            visualTransformation = if (masked) {
                PasswordVisualTransformation()
            } else {
                VisualTransformation.None
            },
            keyboardOptions = KeyboardOptions(
                keyboardType = if (numeric) KeyboardType.NumberPassword else KeyboardType.Password,
                imeAction = ImeAction.Done,
            ),
            modifier = Modifier.fillMaxWidth(),
        )
        if (value.isEmpty()) {
            Text(
                text = placeholder,
                color = Color.White.copy(alpha = 0.3f),
                fontSize = 16.sp,
            )
        }
    }
}

/** One of the two secret kinds, as a tappable card. */
@Composable
private fun ChoiceRow(
    title: String,
    body: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(if (selected) Color(0xFF14212A) else Color(0xFF161C22))
            .border(
                1.5.dp,
                if (selected) Tuning.LensCamera else Color.White.copy(alpha = 0.12f),
                RoundedCornerShape(10.dp),
            )
            .clickable { onClick() }
            .padding(12.dp),
    ) {
        Row(verticalAlignment = Alignment.Top) {
            Box(
                modifier = Modifier
                    .padding(top = 2.dp)
                    .size(14.dp)
                    .clip(RoundedCornerShape(7.dp))
                    .background(if (selected) Tuning.LensCamera else Color.Transparent)
                    .border(
                        1.5.dp,
                        if (selected) Tuning.LensCamera else Color.White.copy(alpha = 0.35f),
                        RoundedCornerShape(7.dp),
                    ),
            )
            Spacer(modifier = Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    color = Color.White,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold,
                )
                Spacer(modifier = Modifier.height(3.dp))
                Text(
                    text = body,
                    color = Color.White.copy(alpha = 0.6f),
                    fontSize = 12.sp,
                    lineHeight = 17.sp,
                )
            }
        }
    }
}

/** The explicit acknowledgement on the no-recovery screen. */
@Composable
private fun AcknowledgeRow(checked: Boolean, label: String, onToggle: () -> Unit) {
    Row(
        verticalAlignment = Alignment.Top,
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .clickable { onToggle() }
            .padding(vertical = 4.dp),
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .padding(top = 1.dp)
                .size(20.dp)
                .clip(RoundedCornerShape(5.dp))
                .background(if (checked) Tuning.AmberBanner else Color.Transparent)
                .border(
                    1.5.dp,
                    if (checked) Tuning.AmberBanner else Color.White.copy(alpha = 0.4f),
                    RoundedCornerShape(5.dp),
                ),
        ) {
            if (checked) {
                Text(
                    text = "✓",
                    color = Color(0xFF101418),
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                )
            }
        }
        Spacer(modifier = Modifier.width(10.dp))
        Text(
            text = label,
            color = Color.White.copy(alpha = 0.85f),
            fontSize = 13.sp,
            lineHeight = 19.sp,
            modifier = Modifier.weight(1f),
        )
    }
}

/** Cancel and confirm, same size, side by side. */
@Composable
private fun TwoButtons(
    cancelLabel: String,
    onCancel: () -> Unit,
    confirmLabel: String,
    confirmTone: Color,
    onConfirm: () -> Unit,
) {
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Box(modifier = Modifier.weight(1f)) {
            PrimaryButton(
                label = cancelLabel,
                onClick = onCancel,
                tone = Color.White.copy(alpha = 0.35f),
            )
        }
        Box(modifier = Modifier.weight(1f)) {
            PrimaryButton(
                label = confirmLabel,
                onClick = onConfirm,
                tone = confirmTone,
            )
        }
    }
}
