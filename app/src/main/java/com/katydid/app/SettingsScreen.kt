package com.katydid.app

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.katydid.app.design.Inter
import com.katydid.app.design.KatydidBottomNav
import com.katydid.app.design.KatydidColors
import com.katydid.app.design.KatydidGhostButton
import com.katydid.app.design.SpaceGrotesk
import com.katydid.app.design.katydidBackground
import com.katydid.app.design.katydidNavItems

/** Every sentence on the Settings screen, as constants, so the tests hold the exact words. */
object SettingsWording {
    const val TITLE = "Settings"

    // ---- Internet ----
    const val INTERNET = "Internet"
    const val INTERNET_INTRO = "These are the only things in Katydid that can use the internet."
    const val OFFLINE_ONLY = "Never use the internet"
    const val OFFLINE_ONLY_LINE = "Blocks all three below. Scanning, alerts, the map and your saved maps keep working."
    const val AUTO_UPDATE = "Update the camera list by itself"
    const val AUTO_UPDATE_LINE =
        "Fetches the public camera list from one fixed address when the app opens and the copy on this phone is missing or " +
            "more than seven days old. The only thing that connects without a tap. " +
            "GitHub can see your internet address. The list is the same for everyone."
    const val STATE_MAPS_ITEM = "State maps"
    const val STATE_MAPS_LINE = "Downloads a whole state only when you tap Download, Resume or Download all. WiFi only unless you allow mobile data for that one. " +
        "GitHub can see your internet address and which state you downloaded."
    const val SAVE_AREA_ITEM = "Save this area"
    const val SAVE_AREA_LINE = "Downloads the map images for the streets on screen only when you tap Save. " +
        "The map server can see your internet address and the area you asked for. A state map gives away less."
    const val ONLY_ON_TAP = "Only when you tap \u00b7 no switch needed"
    const val BLOCKED_NOTE = "Blocked by \u201cNever use the internet\u201d."
    const val DATASET_BLOCKED_NOTE = "The camera list was not refreshed because of these settings. Tap Update on the Map to fetch it when you want."

    // ---- Map ----
    const val MAP = "Map"
    const val MAP_STYLE = "Map style"
    const val MAP_STYLE_NEW = "New"
    const val MAP_STYLE_OLD = "Old"
    const val MAP_STYLE_LINE = "The new map draws your downloaded states. The old map is the plain one from before; Katydid falls back to it for a session if the new one cannot load."
    const val USING_OLD_FOR_NOW = "Using the old map for now. Tap New to try the new map again."
    const val MAP_DIRECTION = "Map direction"
    const val DIRECTION_HEADING = "Way I'm going"
    const val DIRECTION_NORTH = "North up"
    const val MAP_DIRECTION_LINE = "While the map follows you and you are moving, it turns so the road ahead points up. The compass button on the map switches this too."

    // ---- Units ----
    const val UNITS = "Distances"
    const val UNITS_LINE = "Used everywhere a distance is shown: alerts, the map, drones, Following and the evidence report."

    // ---- About ----
    const val ABOUT = "About"
    const val DATA_STAYS = "Your cameras, trackers and records stay on this phone."
    const val DATA_STAYS_LINE = "Katydid never uploads them. A report leaves only if you share it."
    const val NO_BACKUP = "Katydid is left out of phone backups. A new phone starts empty."

    val CREDITS: List<Pair<String, String>> = listOf(
        "Camera data" to "OpenStreetMap contributors, via the Overpass API \u00b7 ODbL 1.0 (openstreetmap.org/copyright)",
        "Old map base" to "Natural Earth (public domain) \u00b7 street detail: OpenStreetMap France tiles, \u00a9 OpenStreetMap contributors",
        "New map and state maps" to "\u00a9 OpenStreetMap contributors, ODbL \u00b7 Protomaps builds \u00b7 US Census Bureau state boundaries",
        "Map renderer" to "MapLibre Native (BSD-2) \u00b7 osmdroid (Apache 2.0)",
        "Places data" to "\u00a9 OpenStreetMap contributors, ODbL 1.0 (openstreetmap.org/copyright)",
        "Places data" to "USGS National Structures Dataset \u00b7 U.S. Public Domain \u00b7 Credit: U.S. Geological Survey",
        "Places data" to "All The Places (alltheplaces.xyz) \u00b7 CC0",
        "Fonts" to "Inter, Space Grotesk, Noto Sans \u00b7 SIL Open Font License 1.1",
        "Libraries" to "Jetpack Compose, AndroidX, Kotlin coroutines \u00b7 Apache 2.0",
    )

    fun versionLine(versionName: String, versionCode: Int): String = "Katydid $versionName (build $versionCode)"
}

object MapStyleWording {
    /** The one line under the map while the old map stands in for the new one. */
    fun fallbackLine(reason: String): String =
        "Showing the old map for now because the new map $reason. The new map returns next time Katydid opens."
}

@Composable
fun SettingsScreen(
    settings: SettingsState,
    /** True when the camera list wanted to refresh and a switch said no. */
    datasetBlocked: Boolean,
    /** True while the old map is standing in for the new one this session. */
    mapFellBack: Boolean = false,
    /** Tapping New after a fallback: clear it and try the new map again. */
    onRetryNewMap: () -> Unit = {},
    onBack: () -> Unit,
    onOpenScan: () -> Unit,
    onOpenMap: () -> Unit,
    onOpenFollowing: () -> Unit,
    onOpenSettings: () -> Unit = {},
    /** Read from real files a moment ago; null while they are still being read. */
    offlineFacts: OfflineReady.Facts? = null,
    /** The phone's own voice, for the switch and the test button. */
    voice: SpokenVoice? = null,
    onFix: (OfflineReady.Fix) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val buzzContext = androidx.compose.ui.platform.LocalContext.current
    val buzzVibrator = androidx.compose.runtime.remember { Haptics.vibratorOf(buzzContext) }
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
                text = "\u2190 Back",
                color = KatydidColors.TextFaint,
                fontFamily = Inter,
                fontSize = 13.sp,
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .clickable { onBack() }
                    .semantics { contentDescription = "Back" }
                    .heightIn(min = 48.dp)
                    .padding(horizontal = 8.dp, vertical = 12.dp),
            )
            Spacer(Modifier.weight(1f))
            Text(
                text = SettingsWording.TITLE,
                color = KatydidColors.TextPrimary,
                fontFamily = SpaceGrotesk,
                fontWeight = FontWeight.SemiBold,
                fontSize = 18.sp,
            )
            Spacer(Modifier.weight(1f))
            Spacer(Modifier.width(72.dp))
        }

        LazyColumn(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 16.dp, vertical = 6.dp),
        ) {
            // ---- Speak alerts ----
            item {
                SectionTitle(SpokenAlerts.TITLE)
                Note(SpokenAlerts.EXPLANATION)
                Spacer(Modifier.height(8.dp))
                Card {
                    // Three states, because the answer arrives after the
                    // screen is drawn: looking, found, or none to be had.
                    when (voice?.shownStatus) {
                        null, SpokenVoice.Status.IDLE, SpokenVoice.Status.CHECKING -> Text(
                            text = SpokenAlerts.CHECKING,
                            color = KatydidColors.TextFaint,
                            fontFamily = Inter,
                            fontSize = 11.5.sp,
                            lineHeight = 16.sp,
                        )

                        SpokenVoice.Status.NO_VOICE -> Text(
                            text = SpokenAlerts.NO_VOICE,
                            color = KatydidColors.TextFaint,
                            fontFamily = Inter,
                            fontSize = 11.5.sp,
                            lineHeight = 16.sp,
                        )

                        SpokenVoice.Status.READY -> {
                        SwitchRow(
                            title = SpokenAlerts.TITLE,
                            line = SpokenAlerts.QUIET_WHEN,
                            checked = settings.speakAlerts,
                            onChange = { settings.updateSpeakAlerts(it) },
                        )
                        Divider()
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = SpokenAlerts.testLine,
                                color = KatydidColors.TextFaint,
                                fontFamily = Inter,
                                fontSize = 11.5.sp,
                                modifier = Modifier.weight(1f),
                            )
                            KatydidGhostButton(
                                label = SpokenAlerts.TEST_BUTTON,
                                fillWidth = false,
                                onClick = { voice?.say(SpokenAlerts.testLine) },
                            )
                        }
                        }
                    }
                }
                Spacer(Modifier.height(18.dp))
            }

            // ---- Feel each one ----
            item {
                SectionTitle(BuzzPatterns.FEEL_TITLE)
                Note(BuzzPatterns.FEEL_SUBTITLE)
                Spacer(Modifier.height(8.dp))
                Card {
                    BuzzPatterns.inOrder.forEachIndexed { index, pattern ->
                        if (index > 0) Divider()
                        FeelEachOneRow(
                            pattern = pattern,
                            onPlay = { Haptics.play(buzzVibrator, pattern) },
                        )
                    }
                }
                Spacer(Modifier.height(18.dp))
            }

            // ---- Offline ready ----
            offlineFacts?.let { facts ->
                item {
                    SectionTitle(OfflineReady.TITLE)
                    Note(OfflineReady.SUBTITLE)
                    Spacer(Modifier.height(8.dp))
                    Card {
                        OfflineReady.rows(facts).forEachIndexed { i, row ->
                            if (i > 0) Divider()
                            OfflineReadyRow(row = row, onFix = onFix)
                        }
                    }
                    Spacer(Modifier.height(18.dp))
                }
            }

            // ---- Internet ----
            item {
                SectionTitle(SettingsWording.INTERNET)
                Note(SettingsWording.INTERNET_INTRO)
                Spacer(Modifier.height(8.dp))
                Card {
                    SwitchRow(
                        title = SettingsWording.OFFLINE_ONLY,
                        line = SettingsWording.OFFLINE_ONLY_LINE,
                        checked = settings.offlineOnly,
                        onChange = { settings.updateOfflineOnly(it) },
                        emphasis = true,
                    )
                    Divider()
                    SwitchRow(
                        title = SettingsWording.AUTO_UPDATE,
                        line = SettingsWording.AUTO_UPDATE_LINE + if (settings.offlineOnly) "\n" + SettingsWording.BLOCKED_NOTE else "",
                        checked = settings.autoUpdateCameras && !settings.offlineOnly,
                        enabled = !settings.offlineOnly,
                        onChange = { settings.updateAutoUpdateCameras(it) },
                    )
                    Divider()
                    PlainRow(
                        title = SettingsWording.STATE_MAPS_ITEM,
                        line = SettingsWording.STATE_MAPS_LINE,
                        trailing = if (settings.offlineOnly) SettingsWording.BLOCKED_NOTE else SettingsWording.ONLY_ON_TAP,
                    )
                    Divider()
                    PlainRow(
                        title = SettingsWording.SAVE_AREA_ITEM,
                        line = SettingsWording.SAVE_AREA_LINE,
                        trailing = if (settings.offlineOnly) SettingsWording.BLOCKED_NOTE else SettingsWording.ONLY_ON_TAP,
                    )
                }
                if (datasetBlocked) {
                    Spacer(Modifier.height(6.dp))
                    Note(SettingsWording.DATASET_BLOCKED_NOTE, color = Tuning.AmberBanner)
                }
                Spacer(Modifier.height(18.dp))
            }

            // ---- Map ----
            item {
                SectionTitle(SettingsWording.MAP)
                Card {
                    // After a fallback the OLD map is on screen even though the
                    // setting says New, so the row says so and highlights Old;
                    // tapping New clears the fallback and tries again.
                    ChoiceRow(
                        title = SettingsWording.MAP_STYLE,
                        line = if (mapFellBack) SettingsWording.USING_OLD_FOR_NOW else SettingsWording.MAP_STYLE_LINE,
                        options = listOf(SettingsWording.MAP_STYLE_NEW, SettingsWording.MAP_STYLE_OLD),
                        selected = if (settings.mapStyleNew && !mapFellBack) 0 else 1,
                        onSelect = {
                            settings.updateMapStyleNew(it == 0)
                            if (it == 0) onRetryNewMap()
                        },
                        lineColor = if (mapFellBack) Tuning.AmberBanner else null,
                    )
                    Divider()
                    ChoiceRow(
                        title = SettingsWording.MAP_DIRECTION,
                        line = SettingsWording.MAP_DIRECTION_LINE,
                        options = listOf(SettingsWording.DIRECTION_HEADING, SettingsWording.DIRECTION_NORTH),
                        selected = if (settings.headingUp) 0 else 1,
                        onSelect = { settings.updateHeadingUp(it == 0) },
                    )
                }
                Spacer(Modifier.height(18.dp))
            }

            // ---- Units ----
            item {
                SectionTitle(SettingsWording.UNITS)
                Card {
                    ChoiceRow(
                        title = SettingsWording.UNITS,
                        line = SettingsWording.UNITS_LINE,
                        options = listOf(Units.LABEL_IMPERIAL, Units.LABEL_METRIC),
                        selected = if (settings.metric) 1 else 0,
                        onSelect = { settings.updateMetric(it == 1) },
                    )
                }
                Spacer(Modifier.height(18.dp))
            }

            // ---- About ----
            item {
                SectionTitle(SettingsWording.ABOUT)
                Card {
                    Text(
                        text = SettingsWording.versionLine(BuildConfig.VERSION_NAME, BuildConfig.VERSION_CODE),
                        color = KatydidColors.TextPrimary,
                        fontFamily = Inter,
                        fontWeight = FontWeight.Medium,
                        fontSize = 13.sp,
                    )
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = SettingsWording.DATA_STAYS,
                        color = Tuning.GreenBanner,
                        fontFamily = SpaceGrotesk,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 14.sp,
                    )
                    Text(
                        text = SettingsWording.DATA_STAYS_LINE,
                        color = KatydidColors.TextFaint,
                        fontFamily = Inter,
                        fontSize = 11.5.sp,
                        lineHeight = 16.sp,
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = SettingsWording.NO_BACKUP,
                        color = KatydidColors.TextFaint,
                        fontFamily = Inter,
                        fontSize = 11.5.sp,
                        lineHeight = 16.sp,
                    )
                    Spacer(Modifier.height(10.dp))
                    for ((what, who) in SettingsWording.CREDITS) {
                        Text(text = what, color = KatydidColors.TextPrimary, fontFamily = Inter, fontWeight = FontWeight.Medium, fontSize = 12.sp)
                        Text(text = who, color = KatydidColors.TextFaint, fontFamily = Inter, fontSize = 11.sp, lineHeight = 15.sp)
                        Spacer(Modifier.height(6.dp))
                    }
                }
                Spacer(Modifier.height(10.dp))
            }
        }

        KatydidBottomNav(
            items = katydidNavItems(settingsEnabled = true),
            selectedIndex = 3,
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
}

@Composable
private fun SectionTitle(text: String) {
    Text(
        text = text,
        color = KatydidColors.TextPrimary,
        fontFamily = SpaceGrotesk,
        fontWeight = FontWeight.SemiBold,
        fontSize = 15.sp,
        modifier = Modifier.padding(bottom = 6.dp),
    )
}

@Composable
private fun Note(text: String, color: Color = KatydidColors.TextFaint) {
    Text(text = text, color = color, fontFamily = Inter, fontSize = 11.5.sp, lineHeight = 16.sp)
}

@Composable
private fun Card(content: @Composable () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(KatydidColors.CardSurface)
            .padding(horizontal = 14.dp, vertical = 12.dp),
    ) { content() }
}

@Composable
private fun Divider() {
    Spacer(Modifier.height(10.dp))
    Spacer(Modifier.fillMaxWidth().height(1.dp).background(Color.White.copy(alpha = 0.08f)))
    Spacer(Modifier.height(10.dp))
}

@Composable
private fun SwitchRow(
    title: String,
    line: String,
    checked: Boolean,
    onChange: (Boolean) -> Unit,
    enabled: Boolean = true,
    emphasis: Boolean = false,
) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                color = if (enabled) KatydidColors.TextPrimary else KatydidColors.TextFaint,
                fontFamily = Inter,
                fontWeight = if (emphasis) FontWeight.SemiBold else FontWeight.Medium,
                fontSize = 13.5.sp,
            )
            Text(text = line, color = KatydidColors.TextFaint, fontFamily = Inter, fontSize = 11.sp, lineHeight = 15.sp)
        }
        Spacer(Modifier.width(10.dp))
        Switch(
            checked = checked,
            onCheckedChange = onChange,
            enabled = enabled,
            colors = SwitchDefaults.colors(checkedTrackColor = KatydidColors.Green, checkedThumbColor = KatydidColors.OnGreen),
            modifier = Modifier.semantics { contentDescription = title },
        )
    }
}

@Composable
private fun PlainRow(title: String, line: String, trailing: String) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Text(text = title, color = KatydidColors.TextPrimary, fontFamily = Inter, fontWeight = FontWeight.Medium, fontSize = 13.5.sp)
        Text(text = line, color = KatydidColors.TextFaint, fontFamily = Inter, fontSize = 11.sp, lineHeight = 15.sp)
        Text(text = trailing, color = KatydidColors.TextMuted, fontFamily = Inter, fontSize = 10.5.sp, modifier = Modifier.padding(top = 2.dp))
    }
}

@Composable
private fun ChoiceRow(title: String, line: String, options: List<String>, selected: Int, onSelect: (Int) -> Unit, lineColor: Color? = null) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Text(text = title, color = KatydidColors.TextPrimary, fontFamily = Inter, fontWeight = FontWeight.Medium, fontSize = 13.5.sp)
        Text(text = line, color = lineColor ?: KatydidColors.TextFaint, fontFamily = Inter, fontSize = 11.sp, lineHeight = 15.sp)
        Spacer(Modifier.height(8.dp))
        Row {
            options.forEachIndexed { i, label ->
                val on = i == selected
                Text(
                    text = label,
                    color = if (on) KatydidColors.OnGreen else KatydidColors.TextPrimary,
                    fontFamily = Inter,
                    fontWeight = FontWeight.Medium,
                    fontSize = 12.5.sp,
                    modifier = Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .background(if (on) KatydidColors.Green else Color.White.copy(alpha = 0.08f))
                        .clickable { onSelect(i) }
                        .semantics { contentDescription = "$title: $label" + if (on) ", selected" else "" }
                        .heightIn(min = 40.dp)
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                )
                if (i < options.lastIndex) Spacer(Modifier.width(8.dp))
            }
        }
    }
}

/**
 * One line of the offline-ready list: what it is, how it stands, and - only
 * when something is missing - the single button that fixes it.
 */
@Composable
private fun OfflineReadyRow(row: OfflineReady.Row, onFix: (OfflineReady.Fix) -> Unit) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = if (row.ready) "\u2713" else "\u2022",
                color = if (row.ready) Tuning.GreenBanner else Tuning.AmberBanner,
                fontFamily = Inter,
                fontWeight = FontWeight.SemiBold,
                fontSize = 13.sp,
                modifier = Modifier.padding(end = 8.dp),
            )
            Text(
                text = row.title,
                color = KatydidColors.TextPrimary,
                fontFamily = Inter,
                fontWeight = FontWeight.Medium,
                fontSize = 13.5.sp,
            )
        }
        Text(
            text = row.status,
            color = KatydidColors.TextFaint,
            fontFamily = Inter,
            fontSize = 11.5.sp,
            lineHeight = 16.sp,
            modifier = Modifier.padding(start = 21.dp, top = 2.dp),
        )
        val fix = row.fix
        val label = row.fixLabel
        if (fix != null && label != null) {
            Spacer(Modifier.height(8.dp))
            KatydidGhostButton(
                label = label,
                onClick = { onFix(fix) },
                modifier = Modifier.padding(start = 21.dp),
            )
        }
    }
}

/**
 * One row of "Feel each one": the buzz's name and count, and a Play button.
 *
 * Pulled out of the screen so a layout test can measure the real thing rather
 * than a copy of it. This row is where [KatydidGhostButton]'s internal
 * fillMaxWidth() did its damage - the button took the whole width and the name
 * beside it got none.
 */
@Composable
internal fun FeelEachOneRow(
    pattern: BuzzPattern,
    onPlay: () -> Unit,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = pattern.label,
                color = KatydidColors.TextPrimary,
                fontFamily = Inter,
                fontWeight = FontWeight.Medium,
                fontSize = 13.5.sp,
            )
            Text(
                text = pattern.pulseCount.toString() +
                    (if (pattern.pulseCount == 1) " buzz" else " buzzes"),
                color = KatydidColors.TextFaint,
                fontFamily = Inter,
                fontSize = 11.5.sp,
            )
        }
        KatydidGhostButton(
            label = "Play",
            fillWidth = false,
            onClick = onPlay,
        )
    }
}
