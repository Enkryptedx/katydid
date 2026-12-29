package com.katydid.app

import android.content.pm.PackageManager
import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalContext
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import androidx.compose.ui.unit.sp
import com.katydid.app.design.ChipTone
import com.katydid.app.design.DeviceRow
import com.katydid.app.design.HonestRadar
import com.katydid.app.design.Inter
import com.katydid.app.design.KatydidBottomNav
import com.katydid.app.design.KatydidColors
import com.katydid.app.design.KatydidPrimaryButton
import com.katydid.app.design.KatydidStatusBar
import com.katydid.app.design.RadarBlip
import com.katydid.app.design.RadarCaption
import com.katydid.app.design.SpaceGrotesk
import com.katydid.app.design.StatusChipSpec
import com.katydid.app.design.SubTabRow
import com.katydid.app.design.Verdict
import com.katydid.app.design.VerdictBand
import com.katydid.app.design.katydidBackground
import com.katydid.app.design.katydidNavItems
import com.katydid.app.design.KatydidGhostButton
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.foundation.text.KeyboardOptions
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Whether a radio can actually produce results right now.
 *
 * Kept separate from "found nothing", because an empty list for an off radio
 * and an empty list for a quiet street mean opposite things, and showing the
 * same blank screen for both would be the reassuring lie this app exists to
 * avoid.
 */
enum class RadioAvailability { READY, NEEDS_PERMISSION, RADIO_OFF, UNSUPPORTED }

/**
 * The Scan screen's three lists, one visible at a time.
 *
 * These replace the old Flagged / Bluetooth / WiFi chips. Flagged is no longer
 * a tab because it is no longer a place you have to go: the verdict band at
 * the top of the screen counts flagged detections and the All list sorts them
 * to the front, so a flagged device is visible the moment the screen opens
 * instead of one tap away. Nothing about *which* devices are flagged changed —
 * that is still [RadioDeviceStore]'s decision, untouched.
 */
private enum class ScanTab(val label: String) {
    ALL("All"),
    WIFI("Wi-Fi"),
    BLUETOOTH("Bluetooth"),
}

/**
 * How one detected device is drawn: the colour of its 4dp bar and which glyph
 * sits beside it.
 *
 * **Display only.** This buckets a device for the eye and has no effect on
 * detection, flagging, alerting or the Following-me log. It reads
 * [SignatureMatch.trackerType] first, which is a structural field the
 * signature library sets deliberately, and only falls back to matching words
 * in [SignatureMatch.label] for the camera bucket. A label is written to be
 * read by a human, so parsing it is never allowed to decide anything that
 * matters — here the worst case is a blue bar where an amber one belonged,
 * and the row's text, chip and proximity word are all unaffected.
 */
private data class DeviceVisual(val accent: Color, val icon: Int)

private fun visualFor(device: DetectedDevice): DeviceVisual {
    val label = device.match?.label.orEmpty().lowercase()
    val radioIcon = if (device.kind == RadioKind.BLUETOOTH) {
        R.drawable.ic_dev_bluetooth
    } else {
        R.drawable.ic_dev_wifi
    }
    return when {
        label.contains("camera") || label.contains("glasses") ->
            DeviceVisual(KatydidColors.TypeCamera, R.drawable.ic_dev_camera)

        device.match?.trackerType == TrackerType.APPLE_FIND_MY ->
            DeviceVisual(KatydidColors.TypeFindMy, R.drawable.ic_tag)

        device.match?.trackerType != null || label.contains("tracker") || label.contains("tag") ->
            DeviceVisual(KatydidColors.TypeTracker, R.drawable.ic_tag)

        label.contains("phone") || label.contains("watch") ||
            label.contains("earbud") || label.contains("buds") ->
            DeviceVisual(KatydidColors.TypePhone, radioIcon)

        device.kind == RadioKind.WIFI ->
            DeviceVisual(KatydidColors.TypeWifi, R.drawable.ic_dev_wifi)

        else ->
            DeviceVisual(KatydidColors.TypeUnknown, radioIcon)
    }
}

/**
 * The proximity scale: dim and cool when far, bright when very close.
 *
 * Its own ramp, never a state colour. A row that says "Very close" in amber
 * reads as a warning about being close, which is exactly backwards - most of
 * what a scanner hears nearby is a laptop or a pair of earbuds. Lightness is
 * the one channel the state colours do not use, so this cannot be mistaken
 * for one however briefly it is glanced at.
 */
private fun proximityTone(closeness: Closeness): Color = when (closeness) {
    Closeness.NEAR -> KatydidColors.ProximityVeryClose
    Closeness.MEDIUM -> KatydidColors.ProximityNearby
    Closeness.FAR -> KatydidColors.ProximityFar
}

/**
 * Plain language, always.
 *
 * [Closeness] keeps its own storage labels ("Near"/"Medium"/"Far"); this is
 * the Scan screen's wording and nothing else reads it. No dBm figure appears
 * anywhere on this screen — the number is still in the expanded details, where
 * someone who asked for it can find it.
 */
private fun proximityWord(closeness: Closeness): String = when (closeness) {
    Closeness.NEAR -> "Very close"
    Closeness.MEDIUM -> "Nearby"
    Closeness.FAR -> "Far"
}

/** The 1-4 bars the radio model produces, as the 1-3 the design draws. */
private fun barsToLevel(bars: Int): Int = when {
    bars >= 4 -> 3
    bars == 3 -> 2
    else -> 1
}

/**
 * The Scan screen.
 *
 * Layout, top to bottom: status bar (status-light badge + wordmark + chips),
 * verdict band, radar and its caption, sub-tabs, the device list, the passive
 * footnote, bottom nav.
 *
 * ## One verdict, two places
 *
 * [Verdict] is computed once here and handed to both [KatydidStatusBar] and
 * [VerdictBand], so the halo around the mark and the colour of the band are
 * the same value by construction and cannot drift apart.
 *
 * It is derived from data this screen already receives: a tracker that has
 * recurred in the Following-me record is an alert, a live surveillance match
 * is worth a look, and neither is clear. Nothing here invents a state — if
 * [followingFlaggedCount] is zero and nothing is flagged, the light is green
 * because there genuinely is nothing to report.
 *
 * Rows do not move. Order still comes from [RadioDeviceStore]'s stable sort
 * and the lists still arrive on a throttled tick, so only the values inside a
 * card change while the user reads it.
 */
/**
 * The listening chip, in one place.
 *
 * Both the Scan screen and the Map's top chrome render this. The mapping used
 * to be written out inline on Scan only, which is half of how the Map ended up
 * with its own unrelated "scanning"/"paused" pair: there was nothing to reuse,
 * so the second screen invented something. Not a Composable - it returns data,
 * so it is reachable from a unit test.
 */
fun listeningChip(listening: ListeningStatus): StatusChipSpec = StatusChipSpec(
    listening.chipLabel,
    when (listening.kind) {
        // "listening" for the WHOLE cycle, rest phase included.
        ListeningKind.LISTENING -> ChipTone.GREEN
        ListeningKind.PARTIAL -> ChipTone.AMBER
        ListeningKind.NOT_LISTENING -> ChipTone.RED
        // Amber, not neutral: the user asked for the deep scan, but there is
        // a real gap in coverage while it runs and the chip should look like
        // one. Not red either - nothing is broken and it ends by itself.
        ListeningKind.PAUSED -> ChipTone.AMBER
    },
)

@Composable
fun NearbyDevicesPanel(
    flagged: List<DetectedDevice>,
    bluetooth: List<DetectedDevice>,
    bluetoothState: RadioAvailability,
    wifi: List<DetectedDevice>,
    wifiState: RadioAvailability,
    /**
     * The one listening signal, resolved once by [rememberRadioScan].
     *
     * Replaces a `scanning: Boolean` that this screen was handed and
     * deliberately never read - a dead parameter is an invitation to wire the
     * duty cycle back in, which is the bug it was left over from.
     */
    listening: ListeningStatus,
    locationFix: Boolean,
    followingFlaggedCount: Int,
    disclaimerExpanded: Boolean,
    onDisclaimerToggle: (Boolean) -> Unit,
    onGrantRequest: () -> Unit,
    onLocate: (DetectedDevice) -> Unit,
    onOpenMap: () -> Unit,
    onOpenSettings: () -> Unit = {},
    onOpenFollowing: () -> Unit,
    /** Night mode: the whole screen drawn through the red low-glare filter. */
    stealth: Boolean = false,
    onToggleStealth: () -> Unit = {},
    /**
     * A device to open when the screen appears, from the Map's radio banner.
     *
     * Tapping that banner has to land on the DEVICE, not merely on this list.
     * The banner is a pointer - the evidence lives in the expanded card - so
     * arriving at a wall of rows with the relevant one somewhere below the
     * fold is most of the way to not having opened it at all.
     *
     * Three things happen: the All tab is selected (the device may not be on
     * whichever tab was last used), the card is expanded, and the row is
     * floated to the top of the list so it is on screen without needing an
     * index into a LazyColumn whose header count would silently drift.
     */
    focusDeviceKey: String? = null,
    /** True when the user has claimed this device or snoozed it. */
    suppressed: (String) -> Boolean = { false },
    /** Bumped when the owner's list changes, so the verdict recomputes. */
    mineRevision: Int = 0,
    myDeviceEntries: List<MyDeviceEntry> = emptyList(),
    /** Expiry of an active snooze for this device key, or null. */
    snoozedUntil: (String) -> Long? = { null },
    onMarkMine: (DetectedDevice) -> Unit = {},
    onSnoozeDevice: (String) -> Unit = {},
    /** Set or clear the user's own name for a claimed device. */
    onRenameDevice: (String, String?) -> Unit = { _, _ -> },
    onUnmarkMine: (String) -> Unit = {},
    onForgetAllMine: () -> Unit = {},
    /** Signature families currently switched on. */
    enabledCategories: Set<SignatureCategory> = SignatureCategory.DEFAULT_ENABLED,
    onToggleCategory: (SignatureCategory) -> Unit = {},
    /**
     * On-demand Bluetooth Classic check. Null hides the card entirely, so a
     * caller that has not wired the scanner cannot show a dead button.
     */
    deepScan: DeepScanState? = null,
    /**
     * Opens the "which one is mine" wizard. Null hides the entry.
     *
     * Lives on this screen rather than on the Locate screen because this is
     * where the problem is visible - a dozen rows that all say the same thing.
     * The Locate screen needs a target, and the entire purpose of the wizard is
     * to work out which target that should be; it hands off into Locate once it
     * has an answer.
     */
    onIdentify: (() -> Unit)? = null,
    /**
     * Drones heard broadcasting Remote ID. Null when the family is switched
     * off, which hides the card entirely.
     */
    droneWatch: DroneWatchState? = null,
    /** The user's own position, for the drone card's distance lines. */
    userLatitude: Double? = null,
    userLongitude: Double? = null,
    /**
     * An unexpected close since the last open, shown as the first card so
     * the gap in listening is the first thing read. Null hides it.
     */
    unexpectedClose: UnexpectedClose? = null,
    onDismissUnexpectedClose: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    var tab by remember { mutableStateOf(ScanTab.ALL) }

    // Which cards have their technical details open. Keyed by device, so a
    // throttled list refresh cannot collapse what the user just opened.
    val expandedCards = remember { mutableStateMapOf<String, Boolean>() }
    var radarFocus by remember { mutableStateOf<String?>(null) }

    // Opening a device from the Map's banner: switch to the tab that is
    // guaranteed to contain it, and expand its card.
    //
    // Declared AFTER expandedCards, which it writes to - my first attempt put
    // it above the declaration and cost a build.
    LaunchedEffect(focusDeviceKey) {
        val key = focusDeviceKey ?: return@LaunchedEffect
        tab = ScanTab.ALL
        expandedCards[key] = true
        radarFocus = key
    }

    // The dot the user is looking at: set by tapping a dot OR by opening a
    // card, so the radar and the list always point at the same signal. The
    // card goes to the front of the list and is opened; the list scrolls so
    // it is on screen under the radar.
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    var radarChoices by remember { mutableStateOf<List<DetectedDevice>>(emptyList()) }
    fun focusFromRadar(key: String) {
        radarChoices = emptyList()
        radarFocus = key
        tab = ScanTab.ALL
        expandedCards[key] = true
        scope.launch {
            // Wait for the recomposition that re-sorts the focused card to
            // the front of the device rows BEFORE looking for it. Reading the
            // layout first found the card's OLD index - fine when it was off
            // screen, but a card already visible lower down then scrolled
            // past itself. withFrameNanos yields until the next frame has
            // been produced, by which point the list has the new order.
            withFrameNanos { }
            withFrameNanos { }
            val index = scrollTargetFor(listState.layoutInfo.visibleItemsInfo.map { it.index to it.key }, listState.layoutInfo.totalItemsCount, key)
            listState.animateScrollToItem(index)
        }
    }

    // Flagged, minus the user's own gear and anything snoozed.
    //
    // The devices are NOT removed from the list - they are still detected,
    // still shown and still carry their match. Only the verdict ignores them,
    // because "I know about this one" and "this is not surveillance" are
    // different claims and the app should only ever make the first.
    val liveFlagged = remember(flagged, mineRevision) {
        flagged.filterNot { suppressed(it.key) }
    }

    val verdict = when {
        followingFlaggedCount > 0 -> Verdict.ALERT
        liveFlagged.isNotEmpty() -> Verdict.WORTH_A_LOOK
        else -> Verdict.CLEAR
    }

    // "All" is the two radio lists together under the same precedence the
    // store already applies within one radio: flagged first, then recognised,
    // then by first-seen order. A re-sort of two already-sorted lists, not a
    // new opinion about what matters.
    val all = remember(bluetooth, wifi) {
        (bluetooth + wifi).sortedWith(
            compareByDescending<DetectedDevice> { it.match?.surveillance == true }
                .thenByDescending { it.match != null }
                .thenBy { it.order },
        )
    }

    val devices = when (tab) {
        ScanTab.ALL -> all
        ScanTab.WIFI -> wifi
        ScanTab.BLUETOOTH -> bluetooth
    }.let { list ->
        // The device the Map pointed at goes to the front, so it is visible
        // without scrolling. Deliberately not an animateScrollToItem: that
        // needs the device's index in the LazyColumn, which depends on how
        // many header items happen to precede the rows - a number that drifts
        // every time this screen gains a panel.
        val key = radarFocus ?: focusDeviceKey
        if (key == null) list else list.sortedByDescending { it.key == key }
    }

    // ONE listening signal, derived from the radios rather than from the duty
    // cycle, feeding the chip, the subline and the icon.
    //
    // Resolved by rememberRadioScan and passed in, rather than computed again
    // here. The duty cycle made a healthy scan report itself as paused for
    // seven seconds in every fifteen; removing that branch then produced an
    // unconditional "Listening" that kept claiming to listen with Bluetooth
    // switched off. The radios are what answer the question - and resolving it
    // in one place is what stops this screen and the Map disagreeing.

    // The icon and the band colour follow that same signal. A CLEAR verdict
    // drawn while nothing is being received would put the neutral resting
    // glyph over a screen that is deaf - the same false reassurance as the old
    // green tick, just quieter. Promoted to WORTH_A_LOOK so it reads as
    // something to act on, which it is: the user has to switch a radio back on.
    //
    // Scoped to NOT_LISTENING rather than to `!listening.listening`, which now
    // also covers PAUSED. A deep scan holding the radio is not something the
    // user can or should act on - it ends by itself, and the Deep scan card
    // already says so - whereas a switched-off radio needs them to do
    // something. Promoting a deliberate pause to "worth a look" would be
    // telling them to act when there is nothing to do.
    // PARTIAL as well as NOT_LISTENING.
    //
    // With Bluetooth switched off and Wi-Fi still on the kind is PARTIAL, so
    // the chip went amber while this band stayed green: the loudest element on
    // the screen said "clear" about a scan that was half deaf, and the small
    // chip beside it was the only thing that disagreed. Charlie saw exactly
    // that - green box, amber chip. A verdict band and its own status chip must
    // never contradict each other; the band is the one people read.
    //
    // Still scoped to a CLEAR verdict, so a real alert wins: ALERT and
    // WORTH_A_LOOK are returned untouched, and a tracker following you outranks
    // a radio being off.
    //
    // PAUSED is still excluded. A deep scan holding the radio ends by itself
    // and the Deep scan card already says so, so promoting it would be telling
    // the user to act when there is nothing to do.
    // Both decisions live in ScanStatus, as pure functions over the enum, so
    // every state they can be in is enumerable by the test suite instead of
    // being something somebody has to notice on a screen.
    val bandVerdict = ScanStatus.bandVerdict(verdict, listening.kind)
    val chips = ScanStatus.chips(
        listening = listening,
        night = stealth,
        locationFix = locationFix,
    )

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(katydidBackground),
        // The night filter used to be applied HERE, which is the whole reason
        // Map and Following stayed bright: one screen opted in and the others
        // were never asked. It now wraps the entire app in
        // KatydidNightModeHost, so applying it again here would filter an
        // already-filtered layer and leave Scan a different, muddier red than
        // every other screen. See NightVision.kt and NightMode.kt.
    ) {
        LazyColumn(
            state = listState,
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(
                start = 16.dp,
                end = 16.dp,
                top = 10.dp,
                bottom = 12.dp,
            ),
        ) {
            item {
                KatydidStatusBar(
                    verdict = bandVerdict,
                    chips = chips,
                    onBadgeLongPress = onToggleStealth,
                )
                Spacer(modifier = Modifier.height(12.dp))
            }

            // Above the verdict on purpose: a verdict about right now is
            // worth less if the app was not listening for the last eight
            // minutes, and the user should learn that before anything else.
            unexpectedClose?.let { close ->
                item {
                    CrashNoticeCard(close = close, onDismiss = onDismissUnexpectedClose)
                    Spacer(modifier = Modifier.height(12.dp))
                }
            }

            item {
                VerdictBand(
                    verdict = bandVerdict,
                    headline = bandHeadline(
                        verdict = verdict,
                        listening = listening,
                        flaggedCount = liveFlagged.size,
                        followingCount = followingFlaggedCount,
                    ),
                    subline = verdictSubline(
                        verdict,
                        liveFlagged.size,
                        listening,
                        testCount = liveFlagged.count { it.isTest },
                    ),
                    onClick = if (verdict == Verdict.ALERT) onOpenFollowing else null,
                )
                Spacer(modifier = Modifier.height(14.dp))
            }

            item {
                val radarDevices = radarDevices(all)
                HonestRadar(
                    blips = radarBlips(radarDevices),
                    highlightedId = radarFocus,
                    onTapBlips = { hits ->
                        val keys = hits.map { it.id }
                        when (keys.size) {
                            0 -> Unit
                            1 -> focusFromRadar(keys.single())
                            // Overlapping dots: let the person choose rather
                            // than guess which one they meant.
                            else -> radarChoices = radarDevices.filter { it.key in keys }
                                .sortedBy { keys.indexOf(it.key) }
                        }
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .aspectRatio(1f),
                )
                Spacer(modifier = Modifier.height(6.dp))
                RadarCaption()
                // A highlighted signal that has since left the list. Said
                // plainly; never "clear" - absence of a broadcast is not an
                // all-clear.
                radarFocus?.let { key ->
                    if (all.none { it.key == key }) {
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = RADAR_GONE_NOTE,
                            color = KatydidColors.TextFaint,
                            fontFamily = Inter,
                            fontSize = 11.5.sp,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
                if (radarChoices.isNotEmpty()) {
                    Spacer(modifier = Modifier.height(8.dp))
                    RadarChooser(
                        choices = radarChoices,
                        onPick = { focusFromRadar(it.key) },
                        onDismiss = { radarChoices = emptyList() },
                    )
                }
                Spacer(modifier = Modifier.height(16.dp))
            }

            item {
                SubTabRow(
                    labels = ScanTab.entries.map { it.label },
                    selectedIndex = ScanTab.entries.indexOf(tab),
                    onSelect = { index -> tab = ScanTab.entries[index] },
                )
                Spacer(modifier = Modifier.height(12.dp))
            }

            // A radio's availability belongs with that radio's list.
            if (tab == ScanTab.BLUETOOTH) {
                item { RadioStateNotice("Bluetooth", bluetoothState, onGrantRequest) }
            }
            if (tab == ScanTab.WIFI) {
                item { RadioStateNotice("Wi-Fi", wifiState, onGrantRequest) }
            }

            items(devices, key = { tab.name + ":" + it.key }) { device ->
                ScanDeviceCard(
                    device = device,
                    expanded = expandedCards[device.key] == true,
                    // Recomputed through mineRevision so a mark made on the
                    // Locate screen is reflected the moment the user comes back.
                    suppressedNow = mineRevision.let { suppressed(device.key) },
                    isMine = mineRevision.let { myDeviceEntries.any { it.id == device.key } },
                    snoozedUntilMs = mineRevision.let { snoozedUntil(device.key) },
                    customName = mineRevision.let {
                        myDeviceEntries.firstOrNull { entry -> entry.id == device.key }?.name
                    },
                    onToggle = {
                        val opening = expandedCards[device.key] != true
                        expandedCards[device.key] = opening
                        // Opening a card highlights its dot; closing it clears
                        // the highlight only if it was this card's.
                        if (opening) radarFocus = device.key else if (radarFocus == device.key) radarFocus = null
                    },
                    onLocate = { onLocate(device) },
                    onMarkMine = { onMarkMine(device) },
                    onUnmarkMine = { onUnmarkMine(device.key) },
                    onSnooze = { onSnoozeDevice(device.key) },
                    onRename = { name -> onRenameDevice(device.key, name) },
                )
                Spacer(modifier = Modifier.height(8.dp))
            }

            if (devices.isEmpty()) {
                item { EmptyNote(emptyMessageFor(tab, bluetoothState, wifiState)) }
            }

            // The owner's own gear, so a mark is never a thing the user cannot
            // find again and undo. Only rendered when there is something in it.
            if (myDeviceEntries.isNotEmpty()) {
                item {
                    Spacer(modifier = Modifier.height(6.dp))
                    MyDevicesCard(
                        entries = myDeviceEntries,
                        onUnmark = onUnmarkMine,
                        onForgetAll = onForgetAllMine,
                    )
                }
            }

            // The honest limits. Not in the design mock, and kept anyway: every
            // line here changes what an empty list means, and a restyle is not
            // a licence to quietly drop the disclosure.
            item {
                Spacer(modifier = Modifier.height(6.dp))
                HowThisWorksRow(
                    expanded = disclaimerExpanded,
                    onToggle = { onDisclaimerToggle(!disclaimerExpanded) },
                )
            }

            item {
                Spacer(modifier = Modifier.height(6.dp))
                SignatureCategoryPanel(
                    enabled = enabledCategories,
                    onToggle = onToggleCategory,
                )
            }

            onIdentify?.let { identify ->
                item {
                    Spacer(modifier = Modifier.height(6.dp))
                    IdentifyEntryCard(onClick = identify)
                }
            }

            // Shown even with an empty list, on purpose: the empty state is
            // exactly where an empty list would otherwise be misread as
            // "the sky is clear", so the card carries that sentence always.
            droneWatch?.let { watch ->
                item {
                    Spacer(modifier = Modifier.height(6.dp))
                    DronePanel(
                        state = watch,
                        userLatitude = userLatitude,
                        userLongitude = userLongitude,
                    )
                }
            }

            // Below the family list on purpose: Deep scan is the answer to the
            // one family in that list the live scan cannot reach, so it reads
            // as the follow-on to seeing "Card skimmer - not in the live scan".
            deepScan?.let { scan ->
                item {
                    Spacer(modifier = Modifier.height(6.dp))
                    DeepScanPanel(state = scan)
                }
            }

            item {
                Spacer(modifier = Modifier.height(18.dp))
                Text(
                    text = "Passive · receive-only · your location never leaves this phone",
                    color = KatydidColors.TextFaint,
                    fontFamily = Inter,
                    fontWeight = FontWeight.Normal,
                    fontSize = 11.sp,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = rememberBuildLabel(),
                    color = KatydidColors.TextFaint,
                    fontFamily = Inter,
                    fontWeight = FontWeight.Normal,
                    fontSize = 11.sp,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }

        KatydidBottomNav(
            items = katydidNavItems(settingsEnabled = true),
            selectedIndex = 0,
            onSelect = { index ->
                when (index) {
                    1 -> onOpenMap()
                    2 -> onOpenFollowing()
                    3 -> onOpenSettings()
                    else -> Unit
                }
            },
        )
    }
}

/**
 * "Katydid 0.9.28 (build 62)", read from the INSTALLED package.
 *
 * Read rather than typed, so it cannot drift from the APK it is printed on -
 * a hand-written constant is exactly the thing that goes stale and then lies
 * about which build you are holding.
 *
 * This exists because vc60 and vc61 both shipped as versionName 0.9.27 and
 * the app displayed no version anywhere, so there was no way to tell from the
 * phone which one was installed.
 */
@Composable
private fun rememberBuildLabel(): String {
    val context = LocalContext.current
    return remember(context) {
        runCatching {
            val packages = context.packageManager
            val info = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                packages.getPackageInfo(
                    context.packageName,
                    PackageManager.PackageInfoFlags.of(0L),
                )
            } else {
                @Suppress("DEPRECATION")
                packages.getPackageInfo(context.packageName, 0)
            }
            val build = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                info.longVersionCode
            } else {
                @Suppress("DEPRECATION")
                info.versionCode.toLong()
            }
            "Katydid ${info.versionName} (build $build)"
        }.getOrDefault("Katydid")
    }
}

/**
 * The headline on the verdict band.
 *
 * ## An alert headline ALWAYS wins
 *
 * f42e4ba showed "Not listening" whenever both radios were down, which
 * replaced "Something is following you" - hiding the single most important
 * sentence in the app behind a status message. That was my own regression from
 * the listening-signal change, and it is exactly the wrong trade: a tracker
 * that has followed you is a fact about the world, while a dead radio is a
 * fact about the phone, and the phone's problem must never evict the world's.
 *
 * The fault is still reported - the chip reads "not listening" in red and the
 * subline carries the reason - but it never takes the headline from an alert.
 *
 * Extracted from the composable so the rule is testable rather than asserted.
 */
internal fun bandHeadline(
    verdict: Verdict,
    listening: ListeningStatus,
    flaggedCount: Int,
    followingCount: Int,
): String = when {
    // Only a resting screen may be taken over by the listening fault.
    !listening.listening && verdict == Verdict.CLEAR -> "Not listening"
    else -> verdictHeadline(verdict, flaggedCount, followingCount)
}

private fun verdictHeadline(verdict: Verdict, flaggedCount: Int, followingCount: Int): String =
    when (verdict) {
        // NOT "nothing worth worrying about". That is a verdict on the world,
        // and this app can only report what it recognised. Silent devices,
        // rotating identifiers and makers missing from the tables all look
        // exactly like an empty room.
        Verdict.CLEAR -> "Nothing recognized so far"
        Verdict.WORTH_A_LOOK ->
            if (flaggedCount == 1) "1 thing worth a look" else "$flaggedCount things worth a look"
        Verdict.ALERT ->
            if (followingCount == 1) "Something is following you" else "Things are following you"
    }

private fun verdictSubline(
    verdict: Verdict,
    flaggedCount: Int,
    listening: ListeningStatus,
    testCount: Int = 0,
): String =
    when (verdict) {
        // Straight from the one listening signal, which already knows whether
        // both radios are usable, one is, or neither - and says which.
        Verdict.CLEAR -> listening.message

        Verdict.WORTH_A_LOOK ->
            if (flaggedCount == 1) {
                "A device in range matches a known surveillance signature. " +
                    "That is what it looks like, not what it is doing."
            } else {
                "$flaggedCount devices in range match a known surveillance signature. " +
                    "That is what they look like, not what they are doing."
            }

        Verdict.ALERT ->
            "A tracker has turned up near you more than once. Open Following me for the record."
    }.let { base ->
        // The summary is the sentence that says what the screen MEANS, and
        // after a Test alert it was flatly false: "a device in range matches a
        // known surveillance signature" about a device that does not exist.
        // Marking only the card would have left the app asserting something it
        // knows is untrue, in smaller type.
        val clause = ScanStatus.testClause(flaggedCount, testCount)
        if (clause != null && verdict != Verdict.CLEAR) "$base \u00b7 $clause" else base
    }.let { base ->
        // A dead radio is appended to a real verdict rather than replacing it.
        // The alert is the headline; this is the caveat that the sweep behind
        // it was incomplete.
        if (!listening.listening && verdict != Verdict.CLEAR) {
            "$base \u00b7 ${listening.message}"
        } else {
            base
        }
    }

/**
 * The radar's dots.
 *
 * Strength is the live signal mapped onto 0..1 across the same window the bars
 * use, so a dot's distance from the centre and its row's proximity word always
 * tell the same story. The angle is chosen inside [HonestRadar] from the
 * device key and means nothing.
 */
/** The devices the radar draws: the same fourteen the dots come from, in order. */
internal fun radarDevices(devices: List<DetectedDevice>): List<DetectedDevice> = devices.take(RADAR_MAX_DOTS)

internal const val RADAR_MAX_DOTS = 14

/** Said under the radar when the highlighted signal has stopped broadcasting. */
const val RADAR_GONE_NOTE = "No longer heard"

/**
 * Where the list scrolls when the focused row cannot be located by key -
 * the radar item itself, so the rows directly below it are in view.
 */
internal const val FIRST_DEVICE_ROW_FALLBACK = 2

/**
 * Which item index to scroll to for the focused device.
 *
 * Pure, over the list's own (index, key) pairs as of the CURRENT layout -
 * i.e. after the re-sort has put the focused card first among the rows. If
 * the card is laid out (visible or in the prefetch window) its index is
 * used; otherwise the radar item, which the rows sit directly under. Both
 * put the card on screen without ever scrolling past it, whether it started
 * visible lower down, off screen, or behind an extra header card such as the
 * crash notice.
 */
internal fun scrollTargetFor(laidOut: List<Pair<Int, Any?>>, totalItems: Int, key: String): Int {
    val match = laidOut.firstOrNull { (_, k) -> k?.toString()?.endsWith(":$key") == true }?.first
    return (match ?: FIRST_DEVICE_ROW_FALLBACK).coerceIn(0, (totalItems - 1).coerceAtLeast(0))
}

/** Overlapping dots: a short list to pick from, each row a 48 dp target. */
@Composable
private fun RadarChooser(
    choices: List<DetectedDevice>,
    onPick: (DetectedDevice) -> Unit,
    onDismiss: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(KatydidColors.CardSurface)
            .padding(horizontal = 12.dp, vertical = 8.dp),
    ) {
        Text(
            text = "${choices.size} signals under your finger \u2014 which one?",
            color = KatydidColors.TextFaint,
            fontFamily = Inter,
            fontSize = 11.sp,
        )
        for (device in choices) {
            val label = device.match?.label ?: unknownLabelFor(device.kind)
            Text(
                text = "$label \u00b7 ${device.shortId}",
                color = KatydidColors.TextPrimary,
                fontFamily = Inter,
                fontSize = 13.sp,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .clickable { onPick(device) }
                    .semantics { contentDescription = "Open the card for $label" }
                    .padding(vertical = 12.dp),
            )
        }
        Text(
            text = "Not now",
            color = KatydidColors.TextFaint,
            fontFamily = Inter,
            fontSize = 12.sp,
            modifier = Modifier
                .heightIn(min = 48.dp)
                .clickable { onDismiss() }
                .padding(vertical = 12.dp),
        )
    }
}

private fun radarBlips(devices: List<DetectedDevice>): List<RadarBlip> =
    devices.map { device ->
        val visual = visualFor(device)
        RadarBlip(
            id = device.key,
            strength = ((device.rssi + 100).coerceIn(0, 60)) / 60f,
            color = visual.accent,
            // mayAlert, via ScanEmphasis - the SAME question the verdict count
            // asks. This used to test match.surveillance, so the radar ringed
            // two dots while the summary under it said "1 thing worth a look":
            // every quiet family (a neighbour's doorbell, a shop's printer) is
            // surveillance that deliberately does not alert, so it was ringed
            // like a threat and then left out of the count explaining the ring.
            ringed = ScanStatus.emphasis(device.match) == ScanEmphasis.ALERT,
        )
    }

private fun emptyMessageFor(
    tab: ScanTab,
    bluetoothState: RadioAvailability,
    wifiState: RadioAvailability,
): String = when (tab) {
    ScanTab.ALL ->
        "Nothing heard yet. That is not proof nothing is there — only that " +
            "nothing has broadcast within range."

    ScanTab.BLUETOOTH ->
        if (bluetoothState == RadioAvailability.READY) "Nothing heard yet on Bluetooth." else ""

    ScanTab.WIFI ->
        if (wifiState == RadioAvailability.READY) "No access points in range yet." else ""
}

/**
 * The honest part, as a collapsible row.
 *
 * Starts collapsed on every launch, so the screen opens on the devices rather
 * than on a wall of text, and expands on a tap for anyone who wants the limits
 * - and every one of them changes what an empty list means. The expanded flag
 * lives in composition for the session and is never written anywhere; the app
 * persists no preference of its own.
 */
/**
 * Entry to the "which one is mine" wizard.
 *
 * Phrased as the question the user actually has. "Identify my device" alone
 * reads like a settings item; the parenthetical is what makes it obviously the
 * answer to a list full of identical rows.
 */
@Composable
private fun IdentifyEntryCard(onClick: () -> Unit) {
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
            text = "Identify my device (which one is mine?)",
            color = KatydidColors.TextPrimary,
            fontFamily = SpaceGrotesk,
            fontWeight = FontWeight.SemiBold,
            fontSize = 13.sp,
        )
        Spacer(modifier = Modifier.height(3.dp))
        Text(
            text = "When several rows look identical, hold your device against the " +
                "phone and then carry it away — Katydid finds the signal that " +
                "followed the move. Best-effort, and it will say so rather than " +
                "guess.",
            color = KatydidColors.TextFaint,
            fontFamily = Inter,
            fontSize = 10.5.sp,
            lineHeight = 14.sp,
        )
        Spacer(modifier = Modifier.height(10.dp))
        KatydidPrimaryButton(
            label = "Identify my device",
            onClick = onClick,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

/**
 * One switch per signature family.
 *
 * Every family is listed, including the ones Katydid cannot currently detect.
 * A category quietly missing from this list would read as "nothing like that is
 * out there", which is the opposite of true - so an unavailable family shows
 * its switch, switched off, with the reason underneath it.
 */
@Composable
private fun SignatureCategoryPanel(
    enabled: Set<SignatureCategory>,
    onToggle: (SignatureCategory) -> Unit,
) {
    val shape = RoundedCornerShape(15.dp)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(KatydidColors.CardSurface)
            .border(1.dp, KatydidColors.CardBorder, shape)
            .padding(horizontal = 14.dp, vertical = 12.dp),
    ) {
        Text(
            text = "What to look for",
            color = KatydidColors.TextPrimary,
            fontFamily = SpaceGrotesk,
            fontWeight = FontWeight.SemiBold,
            fontSize = 12.5.sp,
        )
        Spacer(modifier = Modifier.height(2.dp))
        Text(
            text = "Matching a signature says what a device looks like, never " +
                "what it is doing. Each family says how much its evidence is worth.",
            color = KatydidColors.TextFaint,
            fontFamily = Inter,
            fontSize = 10.5.sp,
            lineHeight = 14.sp,
        )
        Spacer(modifier = Modifier.height(8.dp))
        for (category in SignatureCategory.SELECTABLE) {
            val on = category in enabled
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    // An unavailable family cannot be switched on, so it is not
                    // offered as tappable - the note says why rather than a
                    // tap appearing to work and changing nothing.
                    .clickable(enabled = !category.isUnavailable) { onToggle(category) }
                    .padding(vertical = 3.dp),
            ) {
                Checkbox(
                    checked = on && !category.isUnavailable,
                    onCheckedChange = { onToggle(category) },
                    enabled = !category.isUnavailable,
                    colors = CheckboxDefaults.colors(
                        checkedColor = KatydidColors.TextPrimary,
                        uncheckedColor = KatydidColors.TextFaint,
                        checkmarkColor = KatydidColors.BackgroundBase,
                    ),
                    modifier = Modifier.size(30.dp),
                )
                Spacer(modifier = Modifier.width(4.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = category.label,
                        color = if (category.isUnavailable) {
                            KatydidColors.TextFaint
                        } else {
                            KatydidColors.TextPrimary
                        },
                        fontFamily = Inter,
                        fontWeight = FontWeight.Medium,
                        fontSize = 11.5.sp,
                    )
                    // Why it is off, or that it is listed but never buzzes.
                    val note = category.unavailableNote
                        ?: if (!category.alerts) {
                            "Listed and counted, never buzzes — informational."
                        } else {
                            null
                        }
                    note?.let {
                        Text(
                            text = it,
                            color = KatydidColors.TextFaint,
                            fontFamily = Inter,
                            fontSize = 9.5.sp,
                            lineHeight = 13.sp,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun HowThisWorksRow(
    expanded: Boolean,
    onToggle: () -> Unit,
) {
    val shape = RoundedCornerShape(15.dp)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(KatydidColors.CardSurface)
            .border(1.dp, KatydidColors.CardBorder, shape),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .clickable { onToggle() }
                .padding(horizontal = 14.dp, vertical = 12.dp),
        ) {
            Text(
                text = "How this works",
                color = KatydidColors.TextPrimary,
                fontFamily = SpaceGrotesk,
                fontWeight = FontWeight.SemiBold,
                fontSize = 13.sp,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = if (expanded) "Hide" else "Show",
                color = KatydidColors.TextDimmer,
                fontFamily = Inter,
                fontSize = 11.sp,
            )
        }
        if (expanded) {
            Column(
                modifier = Modifier.padding(start = 14.dp, end = 14.dp, bottom = 12.dp),
                verticalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                LimitLine("Listen-only: Katydid reads public broadcasts. It never connects, pairs, joins a network, or transmits.")
                LimitLine("Only devices broadcasting their own signal appear. A camera joined to someone's existing Wi-Fi is a client, not an access point — it broadcasts no beacon and cannot show up here.")
                LimitLine("Wi-Fi uses the standard system scan, the same list your Wi-Fi settings screen shows. No monitor mode, no packet capture, no deauth, no joining.")
                LimitLine("Signature matches are a guess, not proof. A label says what a device looks like, not what it is doing.")
                LimitLine("Closeness is approximate. It comes from signal strength, which walls, bodies and transmit power all distort.")
                LimitLine("The rings show strength only. Nothing on this screen can tell you which direction a signal is coming from.")
                LimitLine("Scanning runs while Katydid is open, on any tab, and stops when the app leaves the foreground. Nothing scans in the background.")
                LimitLine("Nothing on this screen is saved. Addresses and names stay in memory while the app is open, and are dropped when it goes to the background.")
                LimitLine("The one exception, and only if you switch it on: “Following me” keeps an encrypted record of tracker sightings so it can spot one turning up repeatedly. It is off unless you turn it on, and you can wipe it at any time.")
            }
        }
    }
}

/**
 * "This one's mine" and "Snooze 1 hour", as a pair.
 *
 * Lives next to the flag rather than on Locate. Locate is for walking towards
 * a device; this is for deciding you do not need to. A user looking at "Worth
 * a look" on their own porch camera should be able to retire it from the row
 * that just told them about it, without first entering a hunting mode for
 * something sitting in plain sight.
 *
 * Shared verbatim with the Following me tracker card via [mineLabel] and
 * [snoozeLabel], so the same action cannot end up worded two ways.
 */
@Composable
fun OwnershipActions(
    isMine: Boolean,
    snoozedUntilMs: Long?,
    onMarkMine: () -> Unit,
    onUnmarkMine: () -> Unit,
    onSnooze: () -> Unit,
    showSnooze: Boolean = true,
    /**
     * Rendered between the buttons and the explanation text.
     *
     * A slot rather than "whatever the caller appends after this composable",
     * because the one thing that must follow the claim button is the name
     * field, and appending it after the whole block put it *below* the
     * explanation - where a user marked a device, opened the detail several
     * times, and never found it. Content has to grow downward from the control
     * the user just tapped; anything further down is a different part of the
     * screen as far as attention is concerned.
     */
    belowActions: (@Composable () -> Unit)? = null,
) {
    val snoozeMinutes = snoozedUntilMs
        ?.let { ((it - System.currentTimeMillis()) / 60_000L).coerceAtLeast(0) }

    Column {
        Row(modifier = Modifier.fillMaxWidth()) {
            KatydidGhostButton(
                label = mineLabel(isMine),
                tone = if (isMine) KatydidColors.Green else KatydidColors.TextPrimary,
                onClick = if (isMine) onUnmarkMine else onMarkMine,
                modifier = Modifier.weight(1f),
            )
            if (showSnooze) {
                Spacer(modifier = Modifier.width(9.dp))
                KatydidGhostButton(
                    label = snoozeLabel(isMine, snoozeMinutes),
                    tone = if (snoozeMinutes != null) {
                        KatydidColors.Green
                    } else {
                        KatydidColors.TextPrimary
                    },
                    // A device already claimed as the user's own is suppressed
                    // permanently, so a snooze on top of it changes nothing.
                    enabled = !isMine && snoozeMinutes == null,
                    onClick = onSnooze,
                    modifier = Modifier.weight(1f),
                )
            }
        }
        if (belowActions != null) {
            Spacer(modifier = Modifier.height(12.dp))
            belowActions()
        }
        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = when {
                isMine ->
                    "Yours, so it no longer counts toward any alert. Still detected " +
                        "and still listed — only the verdict ignores it."

                snoozeMinutes != null ->
                    "Quiet for the rest of the hour, then it can flag again."

                else ->
                    "Stored on this phone only, encrypted, never sent anywhere. " +
                        "Undo any time under “My devices”."
            },
            color = KatydidColors.TextFaint,
            fontFamily = Inter,
            fontWeight = FontWeight.Normal,
            fontSize = 10.5.sp,
            lineHeight = 15.sp,
        )
    }
}

/** One wording for the claim action, wherever it appears. */
fun mineLabel(isMine: Boolean): String =
    if (isMine) "Mine · tap to undo" else "This one's mine"

/** One wording for the snooze action, wherever it appears. */
fun snoozeLabel(isMine: Boolean, snoozeMinutes: Long?): String = when {
    isMine -> "Snooze n/a"
    snoozeMinutes != null -> "Snoozed · ${snoozeMinutes}m"
    else -> "Snooze 1 hour"
}

/**
 * "My devices" — the owner's own gear, listed so a mark is always findable
 * and undoable.
 *
 * This exists because a suppression the user cannot see is indistinguishable
 * from a detector that has quietly stopped working. Every entry shows when it
 * was marked, which is also how a stale one becomes visible: a separated Apple
 * Find My tag rotates its address about every 24 hours, so an entry older than
 * that has probably stopped matching and the device will flag again under a
 * new id.
 */
@Composable
private fun MyDevicesCard(
    entries: List<MyDeviceEntry>,
    onUnmark: (String) -> Unit,
    onForgetAll: () -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    var confirmingForget by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(15.dp)

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(KatydidColors.CardSurface)
            .border(1.dp, KatydidColors.CardBorder, shape),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .clickable { expanded = !expanded }
                .padding(horizontal = 14.dp, vertical = 12.dp),
        ) {
            Text(
                text = "My devices · ${entries.size}",
                color = KatydidColors.Green,
                fontFamily = SpaceGrotesk,
                fontWeight = FontWeight.SemiBold,
                fontSize = 13.sp,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = if (expanded) "Hide" else "Show",
                color = KatydidColors.TextDimmer,
                fontFamily = Inter,
                fontSize = 11.sp,
            )
        }
        if (expanded) {
            Column(
                modifier = Modifier.padding(start = 14.dp, end = 14.dp, bottom = 12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = "Stored on this phone only, encrypted, never sent anywhere. " +
                        "These are excluded from alerts but still detected and still listed.",
                    color = KatydidColors.TextMuted,
                    fontFamily = Inter,
                    fontSize = 11.sp,
                    lineHeight = 16.sp,
                )
                for (entry in entries) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = entry.displayName,
                                color = KatydidColors.TextPrimary,
                                fontFamily = Inter,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 12.5.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = "marked ${markedWhen(entry.markedAtMs)}",
                                color = KatydidColors.TextFaint,
                                fontFamily = Inter,
                                fontSize = 10.5.sp,
                                maxLines = 1,
                            )
                        }
                        Spacer(modifier = Modifier.width(10.dp))
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .clip(RoundedCornerShape(50))
                                .background(KatydidColors.CardBorder)
                                .clickable { onUnmark(entry.id) }
                                .padding(horizontal = 11.dp, vertical = 6.dp),
                        ) {
                            Text(
                                text = "Un-mark",
                                color = KatydidColors.TextPrimary,
                                fontFamily = SpaceGrotesk,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 11.sp,
                            )
                        }
                    }
                }
                if (confirmingForget) {
                    Text(
                        text = "This removes every entry and destroys the key that sealed " +
                            "them. Tap “Confirm forget all” again to do it.",
                        color = KatydidColors.Amber,
                        fontFamily = Inter,
                        fontSize = 11.sp,
                        lineHeight = 16.sp,
                    )
                }
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(KatydidColors.CardBorder.copy(alpha = 0.5f))
                        .clickable {
                            if (confirmingForget) {
                                confirmingForget = false
                                onForgetAll()
                            } else {
                                confirmingForget = true
                            }
                        }
                        .padding(vertical = 10.dp),
                ) {
                    Text(
                        text = if (confirmingForget) "Confirm forget all" else "Forget all",
                        color = if (confirmingForget) {
                            KatydidColors.Red
                        } else {
                            KatydidColors.TextMuted
                        },
                        fontFamily = SpaceGrotesk,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 12.sp,
                    )
                }
            }
        }
    }
}

/**
 * Name-your-device input.
 *
 * A `BasicTextField` in a hand-drawn `Box` rather than a Material `TextField`,
 * because this app takes its theme from the platform and has no
 * `MaterialTheme` in composition - a Material3 field falls back to the default
 * light colour scheme and disappears against the dark screen.
 *
 * Commits on the keyboard's Done action and on losing focus, so a name typed
 * and then dismissed is not silently thrown away. Blank clears the name rather
 * than storing an empty string, which is why [onCommit] takes a nullable.
 */
@Composable
private fun DeviceNameField(
    current: String,
    /**
     * True while the device is claimed but still unnamed.
     *
     * This is the "naming is the obvious next step" nudge, and it is derived
     * rather than remembered: claimed-and-unnamed *is* the state that wants
     * prompting, so there is no transient "just marked" flag to get stuck on
     * or to miss after a recomposition.
     *
     * Deliberately **not** an auto-focus. Raising the keyboard uninvited would
     * cover the list the user is reading, and this is an app people use in
     * public while looking over their shoulder - seizing their input to ask a
     * cosmetic question is the wrong trade. A loud green field asks clearly
     * enough without taking anything.
     */
    highlight: Boolean,
    onCommit: (String?) -> Unit,
) {
    var text by remember(current) { mutableStateOf(current) }
    val shape = RoundedCornerShape(12.dp)

    Column {
        // Tied to the mine-green and set in the heading face, so it reads as
        // part of claiming the device rather than as one more grey caption in
        // a column of grey captions.
        Text(
            text = "YOUR NAME FOR IT",
            color = KatydidColors.Green,
            fontFamily = SpaceGrotesk,
            fontWeight = FontWeight.Bold,
            fontSize = 12.sp,
            letterSpacing = 1.2.sp,
        )
        if (highlight) {
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = "Give it a name so you recognise it next time.",
                color = KatydidColors.GreenDim,
                fontFamily = Inter,
                fontWeight = FontWeight.Normal,
                fontSize = 11.5.sp,
                lineHeight = 16.sp,
            )
        }
        Spacer(modifier = Modifier.height(7.dp))
        Box(
            contentAlignment = Alignment.CenterStart,
            modifier = Modifier
                .fillMaxWidth()
                .clip(shape)
                .background(
                    if (highlight) {
                        KatydidColors.GreenGlow.copy(alpha = 0.10f)
                    } else {
                        KatydidColors.BackgroundBase
                    },
                )
                .border(
                    if (highlight) 2.dp else 1.dp,
                    KatydidColors.Green.copy(alpha = if (highlight) 0.85f else 0.45f),
                    shape,
                )
                .padding(horizontal = 12.dp, vertical = 11.dp),
        ) {
            if (text.isEmpty()) {
                Text(
                    text = "e.g. My wallet",
                    color = KatydidColors.TextFaint,
                    fontFamily = Inter,
                    fontSize = 13.sp,
                )
            }
            BasicTextField(
                value = text,
                onValueChange = { text = it.take(40) },
                singleLine = true,
                textStyle = TextStyle(
                    color = KatydidColors.TextPrimary,
                    fontFamily = Inter,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 13.sp,
                ),
                cursorBrush = SolidColor(KatydidColors.Green),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { onCommit(text) }),
                modifier = Modifier
                    .fillMaxWidth()
                    .onFocusChanged { state -> if (!state.isFocused) onCommit(text) },
            )
        }
    }
}

/** "today", "yesterday", or a plain date once it is older than that. */
private fun markedWhen(atMs: Long): String {
    val ageMs = System.currentTimeMillis() - atMs
    val hours = ageMs / 3_600_000L
    return when {
        hours < 1 -> "just now"
        hours < 24 -> "${hours}h ago"
        hours < 48 -> "yesterday"
        else -> SimpleDateFormat("d MMM", Locale.getDefault()).format(Date(atMs))
    }
}

@Composable
private fun LimitLine(text: String) {
    Row {
        Text(text = "•", color = KatydidColors.TextFaint, fontFamily = Inter, fontSize = 11.sp)
        Spacer(modifier = Modifier.width(6.dp))
        Text(
            text = text,
            color = KatydidColors.TextMuted,
            fontFamily = Inter,
            fontWeight = FontWeight.Normal,
            fontSize = 11.sp,
            lineHeight = 16.sp,
        )
    }
}

/** Permission / radio-off / unsupported, shown above the list it applies to. */
@Composable
private fun RadioStateNotice(
    title: String,
    state: RadioAvailability,
    onGrantRequest: () -> Unit,
) {
    when (state) {
        RadioAvailability.READY -> Unit

        RadioAvailability.NEEDS_PERMISSION -> Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 10.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(KatydidColors.AmberTint)
                .border(1.dp, KatydidColors.Amber.copy(alpha = 0.45f), RoundedCornerShape(12.dp))
                .clickable { onGrantRequest() }
                .padding(horizontal = 14.dp, vertical = 11.dp),
        ) {
            Text(
                text = "Permission needed — tap to allow scanning",
                color = KatydidColors.Amber,
                fontFamily = SpaceGrotesk,
                fontWeight = FontWeight.SemiBold,
                fontSize = 12.5.sp,
            )
        }

        RadioAvailability.RADIO_OFF -> StateNote(
            "$title is switched off. Katydid will not switch it on for you — turn it on in system settings if you want this scan.",
        )

        RadioAvailability.UNSUPPORTED -> StateNote("This device has no $title radio Katydid can use.")
    }
}

@Composable
private fun StateNote(text: String) {
    Text(
        text = text,
        color = KatydidColors.Amber,
        fontFamily = Inter,
        fontSize = 12.sp,
        lineHeight = 17.sp,
        modifier = Modifier.padding(bottom = 10.dp),
    )
}

@Composable
private fun EmptyNote(text: String) {
    if (text.isEmpty()) return
    Text(
        text = text,
        color = KatydidColors.TextDimmer,
        fontFamily = Inter,
        fontSize = 12.sp,
        lineHeight = 17.sp,
        modifier = Modifier.padding(vertical = 10.dp),
    )
}

/**
 * One device, in the new card style, with the technical details still one tap
 * away.
 *
 * The collapsed row is the design's [DeviceRow] and carries no jargon: no dBm,
 * no MAC tail, no channel, no beacon type. Tapping reveals exactly what the
 * old card revealed, including "Find this device", so the restyle removed no
 * information and no action — it only stopped showing them all at once.
 */
@Composable
private fun ScanDeviceCard(
    device: DetectedDevice,
    expanded: Boolean,
    suppressedNow: Boolean,
    isMine: Boolean,
    snoozedUntilMs: Long?,
    /** The user's own name for this device, or null when unnamed. */
    customName: String?,
    onToggle: () -> Unit,
    onLocate: () -> Unit,
    onMarkMine: () -> Unit,
    onUnmarkMine: () -> Unit,
    onSnooze: () -> Unit,
    onRename: (String?) -> Unit,
) {
    val visual = visualFor(device)
    // Still flagged. The row keeps saying what the signature said; only the
    // chip changes, so a user who marked something by mistake can still see
    // that it matched a surveillance signature.
    //
    // Three states now, not two. A quiet family is recognised surveillance that
    // does not alert, and drawing it exactly like an alerting one is what put a
    // ring and an amber "Worth a look" on a doorbell that the verdict count
    // then refused to count.
    val emphasis = ScanStatus.emphasis(device.match)
    val alerting = emphasis == ScanEmphasis.ALERT
    // Anything recognised as surveillance, loud or quiet. Drives the controls
    // that are about the SIGNATURE rather than about the alarm - the snooze
    // offer, and hiding the signal bars behind a chip.
    val flagged = emphasis != ScanEmphasis.NONE
    // "(test)" when this is the injected probe. Same suffix and same function
    // the Map banner uses: after tapping Test alert, this card read "Body
    // camera (Axon)" with nothing on Scan saying it was not a real one.
    val detected = TestDevicePolicy.label(
        device.match?.label ?: unknownLabelFor(device.kind),
        device.isTest,
    )
    val radioWord = if (device.kind == RadioKind.BLUETOOTH) "Bluetooth" else "Wi-Fi"
    // When the user has named it, the detected label moves into the sub-line
    // rather than vanishing - the name answers "what is this to me", the label
    // still answers "what did Katydid actually hear".
    val subline = listOfNotNull(
        radioWord,
        if (customName != null) detected else device.name,
    ).joinToString(" · ")

    Column {
        DeviceRow(
            accent = visual.accent,
            icon = visual.icon,
            name = customName ?: detected,
            subline = subline,
            proximityWord = proximityWord(device.closeness),
            // Type on the icon and the left bar, STATE on the chip and the
            // border. A violet tracker the user owns reads green-because-mine
            // without either fact overwriting the other.
            borderTone = when {
                suppressedNow -> KatydidColors.Green
                alerting -> KatydidColors.Amber
                // Recognised, and calm about it: the border says "named" rather
                // than "look at this".
                flagged -> KatydidColors.CardBorder
                else -> KatydidColors.CardBorder
            },
            chipLabel = when {
                suppressedNow -> "Mine"
                else -> ScanStatus.chipLabel(emphasis)
            },
            // "For info" is neutral, not amber. A quiet family is still said
            // out loud - a category missing from the screen reads as "nothing
            // like that is out there" - but it is not dressed as a warning.
            chipTone = when {
                suppressedNow -> ChipTone.GREEN
                alerting -> ChipTone.AMBER
                else -> ChipTone.NEUTRAL
            },
            signalLevel = if (flagged || suppressedNow) null else barsToLevel(device.bars),
            proximityTone = proximityTone(device.closeness),
            onClick = onToggle,
        )

        if (expanded) {
            Column(
                verticalArrangement = Arrangement.spacedBy(4.dp),
                modifier = Modifier.padding(start = 14.dp, end = 14.dp, top = 10.dp),
            ) {
                // Ownership FIRST, above the technical readout.
                //
                // "What is this to me" belongs directly under the title, and
                // the name field has to grow downward from the claim button
                // the user just tapped. When this block sat at the bottom, a
                // device was marked Mine and the detail opened several times
                // without the name field ever being seen - it was below the
                // button, below the explanation, past the fold.
                //
                // Offered on EVERY row, not just flagged ones: a user knows
                // their own gear before the app has an opinion about it. On an
                // unflagged row the mark just records "known"; on a flagged
                // one it also drops the device from the verdict.
                OwnershipActions(
                    isMine = isMine,
                    snoozedUntilMs = snoozedUntilMs,
                    onMarkMine = onMarkMine,
                    onUnmarkMine = onUnmarkMine,
                    onSnooze = onSnooze,
                    // Nothing to silence on a device that was never going to
                    // speak, so the timed snooze stays on flaggable rows.
                    showSnooze = flagged || snoozedUntilMs != null,
                    belowActions = if (isMine) {
                        {
                            DeviceNameField(
                                current = customName.orEmpty(),
                                // Claimed but unnamed is exactly the state that
                                // wants prompting, so the nudge is derived from
                                // it rather than from a transient "just marked"
                                // flag that could stick or be missed.
                                highlight = customName.isNullOrBlank(),
                                onCommit = onRename,
                            )
                        }
                    } else {
                        null
                    },
                )

                if (isMine) {
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = "Names live on this phone only. Some Bluetooth devices " +
                            "(Apple Find My tags especially) change their address about " +
                            "once a day, and when that happens the name comes loose and " +
                            "the device shows as unknown again \u2014 it just needs " +
                            "re-marking. Katydid will not pretend otherwise.",
                        color = KatydidColors.TextFaint,
                        fontFamily = Inter,
                        fontWeight = FontWeight.Normal,
                        fontSize = 10.5.sp,
                        lineHeight = 15.sp,
                    )
                }

                Spacer(modifier = Modifier.height(12.dp))
                DetailLine("Signal", "${device.rssi} dBm (approximate, not a distance)")
                DetailLine(
                    label = if (device.kind == RadioKind.BLUETOOTH) "Address" else "BSSID",
                    value = device.shortId,
                )
                // Bluetooth only, and only on purpose. Public-versus-random is
                // a BLE address concept; a Wi-Fi BSSID is the access point's
                // own MAC and Android reports no address type for it, so
                // printing "Not reported" on every Wi-Fi row would invent a
                // question the platform was never asked.
                if (device.kind == RadioKind.BLUETOOTH) {
                    DetailLine(
                        label = "Address type",
                        value = addressKindLabel(device.addressKind) + " \u2014 " +
                            addressKindCaption(device.addressKind),
                    )
                }
                device.channel?.let { DetailLine("Channel", it.toString()) }
                device.match?.let { match ->
                    // The exact identifier that matched, verbatim. This is the
                    // line that lets the user judge the match instead of
                    // trusting the label over it.
                    DetailLine("Matched on", match.evidence)
                    match.category?.let { category ->
                        DetailLine("Category", category.label)
                    }
                    // Tier first, then what the tier actually means. "Weak"
                    // alone invites the user to supply their own reading, and
                    // the reading they supply is usually the alarming one.
                    DetailLine(
                        label = "Confidence",
                        value = "${match.tier.label} — ${match.tier.caption}",
                    )
                    if (match.category?.alerts == false) {
                        DetailLine(
                            label = "Alerting",
                            value = "Listed, never buzzes — this category is " +
                                "informational",
                        )
                    }
                    if (match.bestEffort) {
                        DetailLine(
                            label = "Caveat",
                            value = "That is what it looks like, not what it is " +
                                "doing — best-effort, a guess, not proof",
                        )
                    }
                }
                if (device.match == null) {
                    DetailLine(
                        label = "Matched on",
                        value = "Nothing recognised — listed as-is, not guessed at",
                    )
                }
                Spacer(modifier = Modifier.height(4.dp))
                FindThisButton(accent = visual.accent, onClick = onLocate)
            }
        }
    }
}

/**
 * Opens the hot/cold Locate view for this device.
 *
 * Worded "Find this device" rather than "Locate" or "Track": locate and track
 * both hint at a position fix, and this feature cannot give one. Find is what
 * the user is actually doing — walking around until it gets warmer.
 */
@Composable
private fun FindThisButton(accent: Color, onClick: () -> Unit) {
    val shape = RoundedCornerShape(12.dp)
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .fillMaxWidth()
            .height(44.dp)
            .clip(shape)
            .background(accent.copy(alpha = 0.14f))
            .border(1.dp, accent.copy(alpha = 0.45f), shape)
            .clickable { onClick() },
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = "Find this device",
                color = accent,
                fontFamily = SpaceGrotesk,
                fontWeight = FontWeight.SemiBold,
                fontSize = 13.sp,
            )
            Spacer(modifier = Modifier.width(7.dp))
            Text(
                text = "hot / cold meter",
                color = KatydidColors.TextDimmer,
                fontFamily = Inter,
                fontSize = 11.sp,
            )
            Spacer(modifier = Modifier.width(6.dp))
            Icon(
                painter = painterResource(R.drawable.ic_chevron_right),
                contentDescription = null,
                tint = accent.copy(alpha = 0.8f),
                modifier = Modifier.size(15.dp),
            )
        }
    }
}

@Composable
private fun DetailLine(label: String, value: String) {
    Row {
        Text(
            text = label,
            color = KatydidColors.TextFaint,
            fontFamily = Inter,
            fontSize = 10.5.sp,
            lineHeight = 15.sp,
            modifier = Modifier.width(78.dp),
        )
        Text(
            text = value,
            color = KatydidColors.TextMuted,
            fontFamily = Inter,
            fontSize = 10.5.sp,
            lineHeight = 15.sp,
            maxLines = 4,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
    }
}

/**
 * Not private: the Locate view resolves the same label when it captures a
 * target, so the screen the user lands on names the device exactly as the row
 * they tapped did.
 */
fun unknownLabelFor(kind: RadioKind): String = when (kind) {
    RadioKind.BLUETOOTH -> "Unknown Bluetooth device"
    RadioKind.WIFI -> "Wi-Fi network"
}
