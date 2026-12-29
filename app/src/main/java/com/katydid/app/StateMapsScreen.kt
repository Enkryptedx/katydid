package com.katydid.app

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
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
import com.katydid.app.design.LocalNightMode
import com.katydid.app.design.NightPalette
import com.katydid.app.design.SpaceGrotesk
import com.katydid.app.design.katydidBackground
import com.katydid.app.design.katydidNavItems
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Whole-state maps, on their own screen.
 *
 * Separate from "Save this area" on purpose: that panel saves the few square
 * kilometres on screen as raster tiles; this downloads a whole state as a
 * vector archive. They were one panel and were mistaken for each other.
 *
 * ## Versions
 *
 * A new version of a state never deletes the old one: files are named by
 * state AND date, and every version on the phone is listed under its state
 * with its map date and size. The user picks which one the map opens
 * ("Use") and can delete any one of them. If the chosen one is missing or
 * fails its fingerprint, the next good version is opened and the screen
 * says so - see [StateMapStore.openable].
 *
 * ## Copies
 *
 * "Save a copy" writes a version out through Android's document picker;
 * "Load a copy" reads one back. Both are the platform's own file dialog, so
 * no storage permission is involved. A loaded file is accepted only if its
 * SHA-256 matches a fingerprint Katydid has published - any version, ever -
 * and refused with a plain reason otherwise.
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

    /** Always on this screen, in this order. */
    val ALWAYS: List<String> = listOf(
        "Maps stay on this phone until you delete them.",
        "They work with no internet.",
        "Deleting Katydid deletes them too.",
    )

    /** Before any delete. */
    const val BEFORE_DELETE = "This can't be undone. You would need to download it again."

    const val SAVE_COPY = "Save a copy"
    const val LOAD_COPY = "Load a copy"
    const val DOWNLOAD_ALL = "Download all states"
    const val USE = "Use"
    const val IN_USE = "In use"

    fun downloadAllTitle(count: Int, totalBytes: Long): String =
        "Download $count state${if (count == 1) "" else "s"} (${StateMapCatalog.sizeLabel(totalBytes)})?"

    const val UNKNOWN_VERSION_LABEL = "Unknown version"
    const val CHECKING = "Checking the map\u2026"

    /** "2026-12-28", or "Unknown version" for a file that matched no published fingerprint. */
    fun versionName(versionDate: String): String =
        if (versionDate == StateMapStore.UNKNOWN_VERSION) UNKNOWN_VERSION_LABEL else StateMapCatalog.versionLabel(versionDate)

    fun versionLine(versionDate: String, sizeBytes: Long): String =
        if (versionDate == StateMapStore.UNKNOWN_VERSION) {
            "$UNKNOWN_VERSION_LABEL \u00b7 ${StateMapCatalog.sizeLabel(sizeBytes)} \u00b7 not a published map; kept so you can delete it"
        } else {
            "Map data ${StateMapCatalog.versionLabel(versionDate)} \u00b7 ${StateMapCatalog.sizeLabel(sizeBytes)}"
        }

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
    onOpenSettings: () -> Unit = {},
    /**
     * The state the phone worked out it is in, from the shipped outlines -
     * never from the network. Shown under "Where you are".
     */
    suggestedCode: String? = null,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var asking by remember { mutableStateOf<StateMapEntry?>(null) }
    var askingAll by remember { mutableStateOf(false) }
    var askingMetered by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf<StateMapStore.Installed?>(null) }
    var exporting by remember { mutableStateOf<StateMapStore.Installed?>(null) }

    // Re-read the versions list whenever something installs, deletes or loads.
    val installed = remember(state.installedRevision) { state.store.installed() }
    // The search box, and the three blocks the 51 states are shown in.
    var query by rememberSaveable { mutableStateOf("") }
    val sections = remember(installed, suggestedCode, query) {
        StateListRules.sections(
            all = StateMapCatalog.available,
            installed = installed.map { it.code }.toSet(),
            suggested = suggestedCode,
            query = query,
        )
    }
    // Say so on the screen if any state is running on a fallback right now.
    LaunchedEffect(state.installedRevision) {
        if (state.fallbackNotice == null) {
            installed.map { it.code }.distinct().forEach { code -> state.noteFallback(code) }
        }
    }
    // "In use" is what the map actually opens (openable), not merely what
    // was chosen - a chosen version on the bad list is not in use.
    val chosen = remember(state.installedRevision) {
        installed.map { it.code }.distinct().associateWith { state.store.openable(it)?.using?.versionDate }
    }

    // Save a copy: the platform's own "create document" dialog. No permission.
    val saveLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/octet-stream"),
    ) { uri: Uri? ->
        val source = exporting
        exporting = null
        if (uri == null || source == null) return@rememberLauncherForActivityResult
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    context.contentResolver.openOutputStream(uri)?.use { out -> state.store.exportCopy(source, out) }
                        ?: error("no stream")
                }
            }
            state.copyNotice = if (result.isSuccess) {
                "Saved a copy of ${source.code} (${StateMapCatalog.versionLabel(source.versionDate)})."
            } else {
                "Could not save the copy."
            }
        }
    }

    // Load a copy: the platform's "open document" dialog. The file is hashed
    // and matched against every published fingerprint before it is used.
    val loadLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        state.copyNotice = "Checking the file\u2026"
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    // Ask Android how big the picked file is; null when the
                    // provider will not say, and then the worst case stands.
                    val declared = runCatching {
                        context.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.SIZE), null, null, null)?.use { c ->
                            if (c.moveToFirst() && !c.isNull(0)) c.getLong(0) else null
                        }
                    }.getOrNull()
                    context.contentResolver.openInputStream(uri)?.use { input -> state.store.importCopy(input, declared) }
                        ?: StateMapStore.ImportResult.Refused("Could not open the file.")
                }.getOrElse { StateMapStore.ImportResult.Refused("Could not read the file.") }
            }
            state.copyNotice = when (result) {
                is StateMapStore.ImportResult.Loaded ->
                    "Loaded ${result.entry.name} (map data ${StateMapCatalog.versionLabel(result.entry.versionDate)})."
                is StateMapStore.ImportResult.Refused -> result.reason
            }
            if (result is StateMapStore.ImportResult.Loaded) {
                state.refresh()
                state.installedRevision++
            }
        }
    }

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
                // Always visible: the three facts a person needs before and after.
                for (line in StateMapsScreenWording.ALWAYS) {
                    Text(
                        text = "\u2022 $line",
                        color = KatydidColors.TextPrimary,
                        fontFamily = Inter,
                        fontSize = 12.sp,
                        lineHeight = 17.sp,
                    )
                }
                Spacer(Modifier.height(4.dp))
                Text(
                    text = StateMapWording.WIFI_NOTE,
                    color = KatydidColors.TextFaint,
                    fontFamily = Inter,
                    fontSize = 11.sp,
                    lineHeight = 15.sp,
                )
                Spacer(Modifier.height(10.dp))
                Row {
                    KatydidGhostButton(
                        label = StateMapsScreenWording.LOAD_COPY,
                        onClick = { loadLauncher.launch(arrayOf("*/*")) },
                        modifier = Modifier.weight(1f),
                    )
                    Spacer(Modifier.width(9.dp))
                    val missing = state.missing()
                    KatydidGhostButton(
                        label = StateMapsScreenWording.DOWNLOAD_ALL,
                        enabled = missing.isNotEmpty() && !state.isBusy,
                        onClick = {
                            askingMetered = StateMapDownloader.networkState(context).metered
                            askingAll = true
                        },
                        modifier = Modifier.weight(1f),
                    )
                }
                state.copyNotice?.let {
                    Spacer(Modifier.height(6.dp))
                    Text(text = it, color = KatydidColors.TextFaint, fontFamily = Inter, fontSize = 11.5.sp, lineHeight = 16.sp)
                }
                state.fallbackNotice?.let {
                    Spacer(Modifier.height(6.dp))
                    Text(text = it, color = Tuning.AmberBanner, fontFamily = Inter, fontSize = 11.5.sp, lineHeight = 16.sp)
                }
                Spacer(Modifier.height(12.dp))
            }
            item(key = "search") {
                StateSearchBox(query = query, onQuery = { query = it })
                Spacer(Modifier.height(10.dp))
            }
            for (section in sections) {
                item(key = "head-${section.title}") {
                    Text(
                        text = section.title,
                        color = KatydidColors.TextFaint,
                        fontFamily = Inter,
                        fontWeight = FontWeight.Medium,
                        fontSize = 11.5.sp,
                        modifier = Modifier.padding(top = 2.dp, bottom = 6.dp),
                    )
                }
                items(section.entries, key = { it.code }) { entry ->
                val status = state.status[entry.code]
                val busyElsewhere = state.isBusy && state.activeCode != entry.code
                val versions = installed.filter { it.code == entry.code }
                StateMapScreenRow(
                    entry = entry,
                    status = status,
                    versions = versions,
                    chosenVersion = chosen[entry.code],
                    checking = state.checking == entry.code,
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
                    onUse = { v -> state.choose(v.code, v.versionDate) },
                    onSaveCopy = { v ->
                        exporting = v
                        saveLauncher.launch(v.entry?.exportFileName ?: "katydid-${v.code}-${v.versionDate}.pmtiles")
                    },
                        onDelete = { v -> deleting = v },
                    )
                    Spacer(Modifier.height(10.dp))
                }
            }
            if (sections.isEmpty()) {
                item(key = "no-match") {
                    Text(
                        text = StateListRules.NO_MATCHES,
                        color = KatydidColors.TextFaint,
                        fontFamily = Inter,
                        fontSize = 12.sp,
                        modifier = Modifier.padding(vertical = 12.dp),
                    )
                }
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
            items = katydidNavItems(settingsEnabled = true),
            selectedIndex = 1,
            onSelect = { index ->
                when (index) {
                    0 -> onOpenScan()
                    1 -> onOpenMap()
                    2 -> onOpenFollowing()
                    3 -> onOpenSettings()
                    else -> Unit
                }
            },
        )
    }

    // ---- the download question, one state ------------------------------------
    asking?.let { entry ->
        DownloadDialog(
            title = "Download ${entry.name} (${StateMapCatalog.sizeLabel(entry.sizeBytes)})?",
            metered = askingMetered,
            sizeBytes = entry.sizeBytes,
            onConfirm = { allowMetered ->
                asking = null
                state.download(entry, allowMetered = allowMetered)
            },
            onDismiss = { asking = null },
        )
    }

    // ---- the download question, every missing state ----------------------------
    if (askingAll) {
        val missing = state.missing()
        val total = missing.sumOf { it.sizeBytes }
        // The real total of what is missing, and the real free space, read
        // now rather than assumed; it refuses before anything is downloaded.
        val free = remember(askingAll, state.installedRevision) { state.store.usableBytes() }
        val blocked = StateListRules.fits(total, free)
        DownloadDialog(
            title = StateMapsScreenWording.downloadAllTitle(missing.size, total),
            metered = askingMetered,
            sizeBytes = total,
            spaceLine = StateListRules.batchLine(total, free),
            blockedReason = blocked,
            onConfirm = { allowMetered ->
                askingAll = false
                state.downloadAll(allowMetered)
            },
            onDismiss = { askingAll = false },
        )
    }

    deleting?.let { v ->
        NightAwareDialog(
            onDismissRequest = { deleting = null },
            title = {
                Text(
                    text = "Delete the ${v.code} map (${StateMapsScreenWording.versionName(v.versionDate)})?",
                    color = KatydidColors.TextPrimary,
                    fontFamily = SpaceGrotesk,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 17.sp,
                )
            },
            text = {
                Text(
                    text = StateMapsScreenWording.BEFORE_DELETE,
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
                        state.deleteVersion(v.code, v.versionDate)
                    },
                )
            },
            dismissButton = {
                KatydidGhostButton(label = "Keep it", onClick = { deleting = null })
            },
        )
    }
}

/** The download question - for one state or for all of them. Same metered rule. */
@Composable
internal fun DownloadDialog(
    title: String,
    metered: Boolean,
    sizeBytes: Long,
    /** "12.4 GB of maps - 300 GB free on this phone", for a batch. */
    spaceLine: String? = null,
    /** Set when it will not fit: the plain reason, and no way to confirm. */
    blockedReason: String? = null,
    onConfirm: (allowMetered: Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    NightAwareDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                text = title,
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
                if (metered) {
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
                spaceLine?.let {
                    Spacer(Modifier.height(10.dp))
                    Text(
                        text = it,
                        color = KatydidColors.TextFaint,
                        fontFamily = Inter,
                        fontSize = 12.sp,
                        lineHeight = 16.sp,
                    )
                }
                blockedReason?.let {
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = it,
                        color = Tuning.AmberBanner,
                        fontFamily = Inter,
                        fontWeight = FontWeight.Medium,
                        fontSize = 12.5.sp,
                        lineHeight = 17.sp,
                    )
                }
            }
        },
        confirmButton = {
            if (blockedReason != null) {
                // It will not fit: there is nothing to confirm, only to read.
                KatydidPrimaryButton(label = "OK", onClick = onDismiss)
            } else if (metered) {
                KatydidPrimaryButton(
                    label = StateMapsScreenWording.useMobileData(sizeBytes),
                    onClick = { onConfirm(true) },
                )
            } else {
                KatydidPrimaryButton(label = "Download", onClick = { onConfirm(false) })
            }
        },
        dismissButton = {
            if (blockedReason == null) {
                KatydidGhostButton(label = StateMapsScreenWording.NOT_NOW, onClick = onDismiss)
            }
        },
    )
}

/**
 * An [AlertDialog] that follows night mode.
 *
 * A dialog opens in its own window, so the red filter the app draws over
 * its content never reaches it: at night the download and delete pop-ups
 * came up bright. The window's surface is given the night control fill and
 * the dialog's content is drawn through the same filter the rest of the
 * screen uses, so the pop-up is the same red.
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
    versions: List<StateMapStore.Installed>,
    chosenVersion: String?,
    checking: Boolean,
    actions: StateMapWording.Actions,
    onDownload: () -> Unit,
    onResume: () -> Unit,
    onCancel: () -> Unit,
    onUse: (StateMapStore.Installed) -> Unit,
    onSaveCopy: (StateMapStore.Installed) -> Unit,
    onDelete: (StateMapStore.Installed) -> Unit,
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
        // The current download's line: size + date, or the transfer state.
        Text(
            text = when {
                status == StateMapStatus.Installed -> "On this phone \u00b7 latest version"
                versions.isNotEmpty() && (status == null || status == StateMapStatus.NotInstalled) -> "On this phone \u00b7 an older or unknown version"
                else -> StateMapWording.statusLine(entry, status)
            },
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
            Text(text = it, color = KatydidColors.TextFaint, fontFamily = Inter, fontSize = 11.sp, lineHeight = 15.sp)
        }
        if (checking) {
            Spacer(Modifier.height(6.dp))
            Text(text = StateMapsScreenWording.CHECKING, color = Tuning.GreenBanner, fontFamily = Inter, fontSize = 11.5.sp)
        }

        // Every version on the phone, newest first, each with its own buttons.
        for (v in versions) {
            Spacer(Modifier.height(8.dp))
            val inUse = v.versionDate == chosenVersion
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(Color.White.copy(alpha = if (inUse) 0.10f else 0.05f))
                    .padding(horizontal = 10.dp, vertical = 8.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = StateMapsScreenWording.versionLine(v.versionDate, v.sizeBytes),
                        color = KatydidColors.TextPrimary,
                        fontFamily = Inter,
                        fontSize = 12.sp,
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        text = if (inUse) StateMapsScreenWording.IN_USE else StateMapsScreenWording.USE,
                        color = if (inUse) Tuning.GreenBanner else KatydidColors.TextPrimary,
                        fontFamily = Inter,
                        fontWeight = FontWeight.Medium,
                        fontSize = 12.sp,
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .clickable(enabled = !inUse) { onUse(v) }
                            .semantics { contentDescription = if (inUse) "This version is in use" else "Use the ${StateMapsScreenWording.versionName(v.versionDate)} version" }
                            .heightIn(min = 40.dp)
                            .padding(horizontal = 8.dp, vertical = 10.dp),
                    )
                }
                Row {
                    KatydidGhostButton(
                        label = StateMapsScreenWording.SAVE_COPY,
                        onClick = { onSaveCopy(v) },
                        modifier = Modifier.weight(1f),
                    )
                    Spacer(Modifier.width(9.dp))
                    KatydidGhostButton(
                        label = "Delete",
                        tone = Tuning.AmberBanner,
                        onClick = { onDelete(v) },
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }

        Spacer(Modifier.height(10.dp))
        Row {
            if (actions.download) KatydidPrimaryButton(label = "Download", onClick = onDownload, modifier = Modifier.weight(1f))
            if (actions.resume) KatydidPrimaryButton(label = "Resume", onClick = onResume, modifier = Modifier.weight(1f))
            if (actions.cancel) KatydidGhostButton(label = "Cancel", onClick = onCancel, modifier = Modifier.weight(1f))
        }
    }
}

/**
 * The search box over a 51-long list. Narrows by name or two-letter code;
 * the cross clears it. Plain [BasicTextField] so it carries the app's own
 * font and colours rather than Material's.
 */
@Composable
private fun StateSearchBox(query: String, onQuery: (String) -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(KatydidColors.CardSurface)
            .heightIn(min = 48.dp)
            .padding(horizontal = 12.dp),
    ) {
        Box(modifier = Modifier.weight(1f)) {
            if (query.isEmpty()) {
                Text(
                    text = StateListRules.SEARCH_HINT,
                    color = KatydidColors.TextMuted,
                    fontFamily = Inter,
                    fontSize = 13.sp,
                )
            }
            BasicTextField(
                value = query,
                onValueChange = onQuery,
                singleLine = true,
                textStyle = TextStyle(color = KatydidColors.TextPrimary, fontFamily = Inter, fontSize = 13.sp),
                cursorBrush = SolidColor(KatydidColors.Green),
                modifier = Modifier
                    .fillMaxWidth()
                    .semantics { contentDescription = StateListRules.SEARCH_HINT },
            )
        }
        if (query.isNotEmpty()) {
            Text(
                text = "\u2715",
                color = KatydidColors.TextFaint,
                fontFamily = Inter,
                fontSize = 13.sp,
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .clickable { onQuery("") }
                    .semantics { contentDescription = "Erase what you typed" }
                    .padding(8.dp),
            )
        }
    }
}
