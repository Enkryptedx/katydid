package com.katydid.app

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.katydid.app.design.Inter
import com.katydid.app.design.KatydidColors
import com.katydid.app.design.SpaceGrotesk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Finds the unexpected close to report on this open, if there is one.
 *
 * Reads our own records and the platform's exit reasons off the main thread
 * once per composition. Null when nothing new happened. Dismissing marks
 * everything up to that time as seen, so the same event is reported once.
 */
@Composable
fun rememberUnexpectedClose(): Pair<UnexpectedClose?, () -> Unit> {
    val context = LocalContext.current.applicationContext
    val records = remember { CrashRecords(context) }
    val memory = remember { MemoryLog(context) }
    var close by remember { mutableStateOf<UnexpectedClose?>(null) }
    LaunchedEffect(Unit) {
        val resolved = withContext(Dispatchers.IO) {
            val all = records.list()
            UnexpectedClose.resolve(
                crash = all.firstOrNull(),
                exits = ExitReasons.read(context),
                seenUpTo = records.seenUpTo(),
                lastAlive = records.lastAlive(),
                nowMs = System.currentTimeMillis(),
                allCrashes = all,
                memoryText = memory.recentText(),
            )
        }
        close = resolved
    }
    val dismiss: () -> Unit = {
        close?.let { records.markSeen(maxOf(it.closedAtMs, it.reopenedAtMs)) }
        close = null
    }
    return close to dismiss
}

/**
 * "Katydid closed unexpectedly" - the time, the listening gap, Details, Copy,
 * Dismiss. Nothing is sent anywhere; Copy puts the text on the clipboard and
 * that is the only way it leaves the phone.
 */
@Composable
fun CrashNoticeCard(
    close: UnexpectedClose,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val clipboard = LocalClipboardManager.current
    var showDetails by remember { mutableStateOf(false) }
    var copied by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(13.dp)

    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .background(KatydidColors.CardSurface)
            .border(1.dp, KatydidColors.Amber.copy(alpha = 0.6f), shape)
            .padding(horizontal = 14.dp, vertical = 12.dp),
    ) {
        Text(
            text = close.headline,
            color = KatydidColors.Amber,
            fontFamily = SpaceGrotesk,
            fontWeight = FontWeight.SemiBold,
            fontSize = 13.sp,
        )
        Spacer(Modifier.height(3.dp))
        Text(
            text = UnexpectedClose.timeLabel(close.closedAtMs),
            color = KatydidColors.TextPrimary,
            fontFamily = Inter,
            fontSize = 11.5.sp,
        )
        Text(
            text = close.gapLabel(),
            color = KatydidColors.TextPrimary,
            fontFamily = Inter,
            fontWeight = FontWeight.Medium,
            fontSize = 11.5.sp,
        )
        Spacer(Modifier.height(3.dp))
        Text(
            text = "Saved on this phone only. Nothing was sent anywhere.",
            color = KatydidColors.TextFaint,
            fontFamily = Inter,
            fontSize = 10.sp,
        )
        Spacer(Modifier.height(8.dp))
        Row {
            NoticeButton(if (showDetails) "Hide details" else "Details", "Show the saved record") { showDetails = !showDetails }
            Spacer(Modifier.width(6.dp))
            NoticeButton(if (copied) "Copied" else "Copy", "Copy the saved record to the clipboard") {
                clipboard.setText(AnnotatedString(close.details))
                copied = true
            }
            Spacer(Modifier.weight(1f))
            NoticeButton("Dismiss", "Dismiss this notice", onDismiss)
        }
        if (showDetails) {
            Spacer(Modifier.height(8.dp))
            Text(
                text = close.details,
                color = KatydidColors.TextFaint,
                fontFamily = FontFamily.Monospace,
                fontSize = 9.sp,
                lineHeight = 12.sp,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 240.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(KatydidColors.BackgroundBase)
                    .padding(8.dp)
                    .verticalScroll(rememberScrollState()),
            )
        }
    }
}

@Composable
private fun NoticeButton(label: String, description: String, onClick: () -> Unit) {
    Text(
        text = label,
        color = KatydidColors.Amber,
        fontFamily = Inter,
        fontSize = 11.sp,
        fontWeight = FontWeight.Medium,
        modifier = Modifier
            .clip(RoundedCornerShape(6.dp))
            .clickable { onClick() }
            .semantics { contentDescription = description }
            .padding(horizontal = 8.dp, vertical = 4.dp),
    )
}
