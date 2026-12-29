package com.katydid.app

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.katydid.app.design.Inter
import com.katydid.app.design.KatydidBottomNav
import com.katydid.app.design.KatydidColors
import com.katydid.app.design.KatydidGhostButton
import com.katydid.app.design.KatydidPrimaryButton
import com.katydid.app.design.SpaceGrotesk
import com.katydid.app.design.katydidBackground
import com.katydid.app.design.katydidNavItems
import com.katydid.app.design.LocalNightMode
import com.katydid.app.design.NightPalette

/**
 * Whole-state maps, on their own screen.
 *
 * Separate from "Save this area" on purpose: that panel saves the few square
 * kilometres on screen as raster tiles; this downloads a whole state as a
 * vector archive. They were one panel and were mistaken for each other.
 *
 * The download question is an [AlertDialog] in FRONT of the list, not a
 * card below it. On a metered connection - mobile data, or a phone's
 * hotspot, which Android reports as metered too - the dialog offers two
 * real buttons: use mobile data, with that state's real size, or wait for
 * WiFi. After Download the dialog closes and the row's progress bar is what
 * the user is looking at.
 */
object StateMapsScreenWording {
    const val TITLE = "State maps"
    const val INTRO = "A whole state, roads and towns, saved on this phone. Works with no internet once downloaded."
    const val METERED_LINE = "You're on mobile data \u2014 a phone hotspot counts as mobile data too."
    /**
     * The metered dialog's second button. Named for what it does - it closes
     * the dialog and nothing downloads later - and the line under it says
     * what to do instead.
     */
    const val NOT_NOW = "Not now"
    const val WIFI_HINT = "Connect to WiFi, then tap Download."
    fun useMobileData(sizeBytes: Long): String = "Use mobile data (${StateMapCatalog.sizeLabel(sizeBytes)})"
    const val BACKGROUND_LINE =
        "Keeps downloading if you switch apps or the screen turns off, for as long as Android keeps Katydid running. " +
            "If it is stopped, the part already saved is kept \u2014 come back and tap Resume."

    /** The row's one-line account of what happens off-screen, by status. */
    fun offScreenLine(status: StateMapStatus?): String? = when (status) {
        is StateMapStatus.Downloading, StateMapStatus.Verifying -> BACKGROUND_LINE
        else -> null
    }
}

@Composable
fun StateMapsScreen(
    state: StateMapsState,
    onBack: () -> Unit,
    onOpenScan: () -> Unit,
    onOpenMap: () -> Unit,
    onOpenFollowing: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    var asking by remember { mutableStateOf<StateMapEntry?>(null) }
    var askingMetered by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf<StateMapEntry?>(null) }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(katydidBackground)
            .safeDrawingPadding(),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 10.dp),
        ) {
            Text(
                text = "\u2190 Map",
                color = KatydidColors.TextFaint,
                fontFamily = Inter,
                fontSize = 13.sp,
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .clickable { onBack() }
                    .semantics { contentDescription = "Back to the map" }
                    .heightIn(min = 48.dp)
                    .padding(horizontal = 8.dp, vertical = 12.dp),
            )
            Spacer(Modifier.weight(1f))
            Text(
                text = StateMapsScreenWording.TITLE,
                color = KatydidColors.TextPrimary,
                fontFamily = SpaceGrotesk,
                fontWeight = FontWeight.SemiBold,
                fontSize = 18.sp,
            )
            Spacer(Modifier.weight(1f))
            Spacer(Modifier.width(64.dp))
        }

        LazyColumn(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 16.dp, vertical = 6.dp),
        ) {
            item {
                Text(
                    text = StateMapsScreenWording.INTRO,
                    color = KatydidColors.TextFaint,
                    fontFamily = Inter,
                    fontSize = 12.sp,
                    lineHeight = 17.sp,
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    text = StateMapWording.WIFI_NOTE,
                    color = KatydidColors.TextFaint,
                    fontFamily = Inter,
                    fontSize = 11.sp,
                    lineHeight = 15.sp,
                )
                Spacer(Modifier.height(12.dp))
            }
            items(StateMapCatalog.available, key = { it.code }) { entry ->
                val status = state.status[entry.code]
                val busyElsewhere = state.isBusy && state.activeCode != entry.code
                StateMapScreenRow(
                    entry = entry,
                    status = status,
                    actions = StateMapWording.actions(status, busyElsewhere),
                    onDownload = {
                        askingMetered = StateMapDownloader.networkState(context).metered
                        asking = entry
                    },
                    onResume = {
                        askingMetered = StateMapDownloader.networkState(context).metered
                        if (askingMetered) asking = entry else state.download(entry, allowMetered = false)
                    },
                    onCancel = { state.cancel() },
                    onDelete = { deleting = entry },
                )
                Spacer(Modifier.height(10.dp))
            }
            item {
                Spacer(Modifier.height(8.dp))
                Text(
                    text = "More states will be listed here as they are published. " +
                        "Nothing is downloaded until you tap.",
                    color = KatydidColors.TextFaint,
                    fontFamily = Inter,
                    fontSize = 11.sp,
                    lineHeight = 15.sp,
                )
            }
        }

        KatydidBottomNav(
            items = katydidNavItems(),
            selectedIndex = 1,
            onSelect = { index ->
                when (index) {
                    0 -> onOpenScan()
                    1 -> onOpenMap()
                    2 -> onOpenFollowing()
                    else -> Unit
                }
            },
        )
    }

    asking?.let { entry ->
        NightAwareDialog(
            onDismissRequest = { asking = null },
            title = {
                Text(
                    text = "Download ${entry.name} (${StateMapCatalog.sizeLabel(entry.sizeBytes)})?",
                    color = KatydidColors.TextPrimary,
                    fontFamily = SpaceGrotesk,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 17.sp,
                )
            },
            text = {
                Column {
                    Text(
                        text = StateMapWording.BEFORE_DOWNLOAD,
                        color = KatydidColors.TextPrimary,
                        fontFamily = Inter,
                        fontSize = 13.sp,
                        lineHeight = 18.sp,
                    )
                    if (askingMetered) {
                        Spacer(Modifier.height(10.dp))
                        Text(
                            text = StateMapsScreenWording.METERED_LINE,
                            color = Tuning.AmberBanner,
                            fontFamily = Inter,
                            fontWeight = FontWeight.Medium,
                            fontSize = 12.5.sp,
                            lineHeight = 17.sp,
                        )
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = StateMapsScreenWording.WIFI_HINT,
                            color = KatydidColors.TextFaint,
                            fontFamily = Inter,
                            fontSize = 12.sp,
                            lineHeight = 16.sp,
                        )
                    }
                }
            },
            confirmButton = {
                if (askingMetered) {
                    KatydidPrimaryButton(
                        label = StateMapsScreenWording.useMobileData(entry.sizeBytes),
                        onClick = {
                            asking = null
                            state.download(entry, allowMetered = true)
                        },
                    )
                } else {
                    KatydidPrimaryButton(
                        label = "Download",
                        onClick = {
                            asking = null
                            state.download(entry, allowMetered = false)
                        },
                    )
                }
            },
            dismissButton = {
                KatydidGhostButton(
                    label = StateMapsScreenWording.NOT_NOW,
                    onClick = { asking = null },
                )
            },
        )
    }

    deleting?.let { entry ->
        NightAwareDialog(
            onDismissRequest = { deleting = null },
            title = {
                Text(
                    text = "Delete the ${entry.name} map?",
                    color = KatydidColors.TextPrimary,
                    fontFamily = SpaceGrotesk,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 17.sp,
                )
            },
            text = {
                Text(
                    text = StateMapWording.BEFORE_DELETE,
                    color = KatydidColors.TextPrimary,
                    fontFamily = Inter,
                    fontSize = 13.sp,
                    lineHeight = 18.sp,
                )
            },
            confirmButton = {
                KatydidGhostButton(
                    label = "Delete",
                    tone = Tuning.AmberBanner,
                    onClick = {
                        deleting = null
                        state.delete(entry)
                    },
                )
            },
            dismissButton = {
                KatydidGhostButton(label = "Keep it", onClick = { deleting = null })
            },
        )
    }
}

/**
 * An [AlertDialog] that follows night mode.
 *
 * A dialog opens in its own window, so the red filter the app draws over
 * its content never reaches it: at night the download and delete pop-ups
 * came up bright. The window's surface is given the night control fill and
 * the dialog's content is drawn through the same [nightVision] filter the
 * rest of the screen uses, so the pop-up is the same red.
 */
@Composable
private fun NightAwareDialog(
    onDismissRequest: () -> Unit,
    title: @Composable () -> Unit,
    text: @Composable () -> Unit,
    confirmButton: @Composable () -> Unit,
    dismissButton: @Composable () -> Unit,
) {
    val night = LocalNightMode.current.enabled
    AlertDialog(
        onDismissRequest = onDismissRequest,
        containerColor = if (night) NightPalette.CONTROL_FILL_NIGHT else KatydidColors.CardSurface,
        title = { Box(Modifier.nightVisionDialog(night)) { title() } },
        text = { Box(Modifier.nightVisionDialog(night)) { text() } },
        confirmButton = { Box(Modifier.nightVisionDialog(night)) { confirmButton() } },
        dismissButton = { Box(Modifier.nightVisionDialog(night)) { dismissButton() } },
    )
}

@Composable
private fun StateMapScreenRow(
    entry: StateMapEntry,
    status: StateMapStatus?,
    actions: StateMapWording.Actions,
    onDownload: () -> Unit,
    onResume: () -> Unit,
    onCancel: () -> Unit,
    onDelete: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(KatydidColors.CardSurface)
            .padding(horizontal = 14.dp, vertical = 12.dp),
    ) {
        Text(
            text = entry.name,
            color = KatydidColors.TextPrimary,
            fontFamily = SpaceGrotesk,
            fontWeight = FontWeight.SemiBold,
            fontSize = 16.sp,
        )
        Spacer(Modifier.height(2.dp))
        Text(
            text = StateMapWording.statusLine(entry, status),
            color = if (status is StateMapStatus.Failed) Tuning.AmberBanner else KatydidColors.TextFaint,
            fontFamily = Inter,
            fontSize = 12.sp,
            lineHeight = 16.sp,
        )
        if (status is StateMapStatus.Downloading) {
            Spacer(Modifier.height(8.dp))
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(6.dp)
                    .clip(RoundedCornerShape(3.dp))
                    .background(Color.White.copy(alpha = 0.12f)),
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth(status.fraction)
                        .height(6.dp)
                        .background(Tuning.GreenBanner),
                )
            }
        }
        StateMapsScreenWording.offScreenLine(status)?.let {
            Spacer(Modifier.height(6.dp))
            Text(
                text = it,
                color = KatydidColors.TextFaint,
                fontFamily = Inter,
                fontSize = 11.sp,
                lineHeight = 15.sp,
            )
        }
        Spacer(Modifier.height(10.dp))
        Row {
            if (actions.download) KatydidPrimaryButton(label = "Download", onClick = onDownload, modifier = Modifier.weight(1f))
            if (actions.resume) KatydidPrimaryButton(label = "Resume", onClick = onResume, modifier = Modifier.weight(1f))
            if (actions.cancel) KatydidGhostButton(label = "Cancel", onClick = onCancel, modifier = Modifier.weight(1f))
            if (actions.delete) {
                if (actions.resume) Spacer(Modifier.width(9.dp))
                KatydidGhostButton(label = "Delete", tone = Tuning.AmberBanner, onClick = onDelete, modifier = Modifier.weight(1f))
            }
        }
    }
}
