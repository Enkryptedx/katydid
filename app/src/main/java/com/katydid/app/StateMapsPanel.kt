package com.katydid.app

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * The words the state-map list says before it does anything irreversible,
 * or anything that costs the user data. Constants so the test can hold the
 * panel to them exactly.
 */
object StateMapWording {
    const val BEFORE_DOWNLOAD =
        "Stays on this phone and works with no internet until you delete it. " +
            "If you delete Katydid, your maps go too."
    const val BEFORE_DELETE = "This can't be undone. You'd need internet to download it again."
    const val WIFI_NOTE = "Downloads over WiFi only, unless you allow mobile data for this one."

    /** The one-line status under a state's name. */
    fun statusLine(entry: StateMapEntry, status: StateMapStatus?): String = when (status) {
        null, StateMapStatus.NotInstalled ->
            "${StateMapCatalog.sizeLabel(entry.sizeBytes)} \u00b7 map data ${StateMapCatalog.versionLabel(entry.versionDate)}"
        StateMapStatus.Installed ->
            "On this phone \u00b7 ${StateMapCatalog.sizeLabel(entry.sizeBytes)} \u00b7 map data ${StateMapCatalog.versionLabel(entry.versionDate)}"
        is StateMapStatus.Downloading ->
            "Downloading \u00b7 ${StateMapCatalog.sizeLabel(status.bytesOnDisk)} of ${StateMapCatalog.sizeLabel(status.total)}"
        StateMapStatus.Verifying -> "Checking the file\u2026"
        is StateMapStatus.Paused ->
            "${status.reason} \u00b7 ${StateMapCatalog.sizeLabel(status.bytesOnDisk)} of ${StateMapCatalog.sizeLabel(status.total)} kept"
        is StateMapStatus.Failed -> status.reason
    }

    /** Which buttons a row shows for a status. Pure, for the test. */
    data class Actions(val download: Boolean, val resume: Boolean, val cancel: Boolean, val delete: Boolean)

    fun actions(status: StateMapStatus?, busyElsewhere: Boolean): Actions = when (status) {
        null, StateMapStatus.NotInstalled -> Actions(download = !busyElsewhere, resume = false, cancel = false, delete = false)
        // Installed: nothing at the row level; each VERSION under the row
        // carries its own Use / Save a copy / Delete.
        StateMapStatus.Installed -> Actions(download = false, resume = false, cancel = false, delete = false)
        is StateMapStatus.Downloading, StateMapStatus.Verifying -> Actions(download = false, resume = false, cancel = true, delete = false)
        is StateMapStatus.Paused -> Actions(download = false, resume = !busyElsewhere, cancel = false, delete = false)
        is StateMapStatus.Failed -> Actions(download = !busyElsewhere, resume = false, cancel = false, delete = false)
    }
}

/**
 * A plain list for testing: every published state, with size, Download,
 * progress, Cancel and Delete. Two taps for anything that moves bytes or
 * removes them: the first opens the sentence, the second does it.
 */
@Composable
fun StateMapsSection(
    state: StateMapsState,
    modifier: Modifier = Modifier,
) {
    var confirmDownload by remember { mutableStateOf<StateMapEntry?>(null) }
    var confirmDelete by remember { mutableStateOf<StateMapEntry?>(null) }
    var allowMobileData by remember { mutableStateOf(false) }

    Column(modifier = modifier.fillMaxWidth()) {
        Text(
            text = "Whole-state maps",
            color = Color.White,
            fontSize = 13.sp,
            fontWeight = FontWeight.Medium,
        )
        Spacer(Modifier.height(2.dp))
        Text(
            text = StateMapWording.WIFI_NOTE,
            color = Color.White.copy(alpha = 0.6f),
            fontSize = 10.5.sp,
            lineHeight = 14.sp,
        )
        Spacer(Modifier.height(8.dp))

        for (entry in StateMapCatalog.available) {
            val status = state.status[entry.code]
            val busyElsewhere = state.isBusy && state.activeCode != entry.code
            val actions = StateMapWording.actions(status, busyElsewhere)
            StateMapRow(
                entry = entry,
                status = status,
                actions = actions,
                onDownload = { confirmDownload = entry },
                onResume = { state.download(entry, allowMobileData) },
                onCancel = { state.cancel() },
                onDelete = { confirmDelete = entry },
            )
            Spacer(Modifier.height(6.dp))
        }

        confirmDownload?.let { entry ->
            ConfirmCard(
                title = "Download ${entry.name} (${StateMapCatalog.sizeLabel(entry.sizeBytes)})?",
                body = StateMapWording.BEFORE_DOWNLOAD,
                confirmLabel = "Download",
                confirmTone = Tuning.GreenBanner,
                extra = {
                    Text(
                        text = if (allowMobileData) "Mobile data allowed for this download \u00b7 tap to use WiFi only" else "WiFi only \u00b7 tap to allow mobile data",
                        color = Color.White.copy(alpha = 0.7f),
                        fontSize = 10.5.sp,
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .clickable { allowMobileData = !allowMobileData }
                            .padding(vertical = 4.dp),
                    )
                },
                onConfirm = {
                    confirmDownload = null
                    state.download(entry, allowMobileData)
                },
                onDismiss = { confirmDownload = null },
            )
        }
        confirmDelete?.let { entry ->
            ConfirmCard(
                title = "Delete the ${entry.name} map?",
                body = StateMapWording.BEFORE_DELETE,
                confirmLabel = "Delete",
                confirmTone = Tuning.AmberBanner,
                onConfirm = {
                    confirmDelete = null
                    state.delete(entry)
                },
                onDismiss = { confirmDelete = null },
            )
        }
    }
}

@Composable
private fun StateMapRow(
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
            .clip(RoundedCornerShape(10.dp))
            .background(Color.White.copy(alpha = 0.06f))
            .padding(horizontal = 10.dp, vertical = 8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = entry.name,
                    color = Color.White,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    text = StateMapWording.statusLine(entry, status),
                    color = if (status is StateMapStatus.Failed) Tuning.AmberBanner else Color.White.copy(alpha = 0.65f),
                    fontSize = 10.5.sp,
                    lineHeight = 14.sp,
                )
            }
            if (actions.download) RowButton("Download", Tuning.GreenBanner, "Download the ${entry.name} map", onDownload)
            if (actions.resume) RowButton("Resume", Tuning.GreenBanner, "Resume the ${entry.name} download", onResume)
            if (actions.cancel) RowButton("Cancel", Color.White.copy(alpha = 0.8f), "Cancel the ${entry.name} download", onCancel)
            if (actions.delete) RowButton("Delete", Tuning.AmberBanner, "Delete the ${entry.name} map", onDelete)
        }
        if (status is StateMapStatus.Downloading) {
            Spacer(Modifier.height(6.dp))
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(4.dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(Color.White.copy(alpha = 0.12f)),
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth(status.fraction)
                        .height(4.dp)
                        .background(Tuning.GreenBanner),
                )
            }
        }
    }
}

@Composable
private fun RowButton(label: String, tone: Color, description: String, onClick: () -> Unit) {
    Text(
        text = label,
        color = tone,
        fontSize = 11.sp,
        fontWeight = FontWeight.Medium,
        modifier = Modifier
            .clip(RoundedCornerShape(6.dp))
            .clickable { onClick() }
            .semantics { contentDescription = description }
            .padding(horizontal = 8.dp, vertical = 4.dp),
    )
}

@Composable
private fun ConfirmCard(
    title: String,
    body: String,
    confirmLabel: String,
    confirmTone: Color,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    extra: (@Composable () -> Unit)? = null,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(Color.White.copy(alpha = 0.10f))
            .padding(10.dp),
    ) {
        Text(text = title, color = Color.White, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(4.dp))
        Text(text = body, color = Color.White.copy(alpha = 0.8f), fontSize = 11.sp, lineHeight = 15.sp)
        extra?.let {
            Spacer(Modifier.height(4.dp))
            it()
        }
        Spacer(Modifier.height(6.dp))
        Row {
            RowButton("Not now", Color.White.copy(alpha = 0.7f), "Dismiss", onDismiss)
            Spacer(Modifier.weight(1f))
            RowButton(confirmLabel, confirmTone, confirmLabel, onConfirm)
        }
    }
}
