package com.katydid.app

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Whether a radio can actually produce results right now.
 *
 * Kept separate from "found nothing", because an empty list for an off radio
 * and an empty list for a quiet street mean opposite things, and showing the
 * same blank screen for both would be the reassuring lie this app exists to
 * avoid.
 */
enum class RadioAvailability { READY, NEEDS_PERMISSION, RADIO_OFF, UNSUPPORTED }

/** The three device lists, one visible at a time. */
private enum class NearbyTab(val label: String) {
    FLAGGED("Flagged"),
    BLUETOOTH("Bluetooth"),
    WIFI("WiFi"),
}

/**
 * The "Nearby devices" view.
 *
 * Layout: a collapsible "How this works" row, then three chips -
 * **Flagged / Bluetooth / WiFi** - each carrying its count, then only the
 * selected list. One tap reaches WiFi instead of a scroll past every
 * Bluetooth device, which is what the old stacked sections cost.
 *
 * "Unknown" is deliberately not a fourth chip: unrecognised devices are not a
 * category of their own, they are the rest of each radio's list, and splitting
 * them out would imply Katydid knows something about them that it does not.
 *
 * Rows do not move. Order comes from [RadioDeviceStore]'s stable sort and the
 * lists arrive on a throttled tick, so only the values inside a card change
 * while the user reads it.
 *
 * Draws over the map rather than replacing it, so the map keeps its state,
 * its fix and its tile cache while the user is in here.
 */
@Composable
fun NearbyDevicesPanel(
    flagged: List<DetectedDevice>,
    bluetooth: List<DetectedDevice>,
    bluetoothState: RadioAvailability,
    wifi: List<DetectedDevice>,
    wifiState: RadioAvailability,
    scanning: Boolean,
    disclaimerExpanded: Boolean,
    onDisclaimerToggle: (Boolean) -> Unit,
    onGrantRequest: () -> Unit,
    onLocate: (DetectedDevice) -> Unit,
    modifier: Modifier = Modifier,
) {
    // Resets to Flagged every time the panel opens: deliberately not persisted,
    // because the detections are the point of the screen and that is where a
    // returning user should land.
    var tab by remember { mutableStateOf(NearbyTab.FLAGGED) }

    // Which cards have their technical details open. Keyed by device, so a
    // throttled list refresh cannot collapse what the user just opened.
    val expandedCards = remember { mutableStateMapOf<String, Boolean>() }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(Color(0xFF0E1216)),
    ) {
        Column(modifier = Modifier.padding(horizontal = 12.dp)) {
            HowThisWorksRow(
                scanning = scanning,
                expanded = disclaimerExpanded,
                onToggle = { onDisclaimerToggle(!disclaimerExpanded) },
            )
            NearbyTabChips(
                selected = tab,
                flaggedCount = flagged.size,
                bluetoothCount = bluetooth.size,
                wifiCount = wifi.size,
                onSelect = { tab = it },
            )
        }

        val devices = when (tab) {
            NearbyTab.FLAGGED -> flagged
            NearbyTab.BLUETOOTH -> bluetooth
            NearbyTab.WIFI -> wifi
        }

        LazyColumn(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .padding(horizontal = 12.dp),
        ) {
            // A radio's availability belongs with that radio's list.
            if (tab == NearbyTab.BLUETOOTH) {
                item { RadioStateNotice("Bluetooth", bluetoothState, onGrantRequest) }
            }
            if (tab == NearbyTab.WIFI) {
                item { RadioStateNotice("WiFi", wifiState, onGrantRequest) }
            }

            items(devices, key = { tab.name + ":" + it.key }) { device ->
                DeviceCard(
                    device = device,
                    showRadio = tab == NearbyTab.FLAGGED,
                    expanded = expandedCards[device.key] == true,
                    onToggle = {
                        expandedCards[device.key] = expandedCards[device.key] != true
                    },
                    onLocate = { onLocate(device) },
                )
            }

            if (devices.isEmpty()) {
                item { EmptyNote(emptyMessageFor(tab, bluetoothState, wifiState)) }
            }

            item { Spacer(modifier = Modifier.size(24.dp)) }
        }
    }
}

private fun emptyMessageFor(
    tab: NearbyTab,
    bluetoothState: RadioAvailability,
    wifiState: RadioAvailability,
): String = when (tab) {
    NearbyTab.FLAGGED ->
        "Nothing matching a known surveillance signature right now. That is not " +
            "proof nothing is there — only that nothing was recognised."

    NearbyTab.BLUETOOTH ->
        if (bluetoothState == RadioAvailability.READY) "Nothing heard yet on Bluetooth." else ""

    NearbyTab.WIFI ->
        if (wifiState == RadioAvailability.READY) "No access points in range yet." else ""
}

/**
 * Flagged / Bluetooth / WiFi, each with its count.
 *
 * The counts move on the same throttled tick as the lists, so a chip cannot
 * sit there counting up and down while the list under it holds still.
 */
@Composable
private fun NearbyTabChips(
    selected: NearbyTab,
    flaggedCount: Int,
    bluetoothCount: Int,
    wifiCount: Int,
    onSelect: (NearbyTab) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 10.dp, bottom = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        for (entry in NearbyTab.entries) {
            val count = when (entry) {
                NearbyTab.FLAGGED -> flaggedCount
                NearbyTab.BLUETOOTH -> bluetoothCount
                NearbyTab.WIFI -> wifiCount
            }
            Chip(
                label = entry.label,
                count = count,
                selected = entry == selected,
                alert = entry == NearbyTab.FLAGGED && count > 0,
                onClick = { onSelect(entry) },
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun Chip(
    label: String,
    count: Int,
    selected: Boolean,
    alert: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val textColor = when {
        selected -> Color.White
        alert -> Color(0xFFFF9FA8)
        else -> Color.White.copy(alpha = 0.6f)
    }
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .height(40.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(
                when {
                    selected && alert -> Color(0xFF3A1B20)
                    selected -> Color(0xFF1E262E)
                    else -> Color(0xFF161C22)
                },
            )
            .clickable { onClick() },
    ) {
        Text(
            text = "$label $count",
            color = textColor,
            fontSize = 13.sp,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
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
@Composable
private fun HowThisWorksRow(
    scanning: Boolean,
    expanded: Boolean,
    onToggle: () -> Unit,
) {
    Column(modifier = Modifier.padding(top = 12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = "Nearby devices",
                color = Color.White,
                fontSize = 18.sp,
                fontWeight = FontWeight.Bold,
            )
            Spacer(modifier = Modifier.width(8.dp))
            if (scanning) {
                Text(
                    text = "scanning…",
                    color = Tuning.LensCamera,
                    fontSize = 12.sp,
                )
            }
        }
        Spacer(modifier = Modifier.size(8.dp))
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(10.dp))
                .background(Color(0xFF181F26)),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onToggle() }
                    .padding(horizontal = 10.dp, vertical = 10.dp),
            ) {
                Text(
                    text = "How this works",
                    color = Color.White.copy(alpha = 0.85f),
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    text = if (expanded) "Hide" else "Show",
                    color = Color.White.copy(alpha = 0.5f),
                    fontSize = 11.sp,
                )
                Spacer(modifier = Modifier.width(6.dp))
                Chevron(expanded = expanded)
            }
            if (expanded) {
                Column(
                    modifier = Modifier.padding(start = 10.dp, end = 10.dp, bottom = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    LimitLine("Listen-only: Katydid reads public broadcasts. It never connects, pairs, joins a network, or transmits.")
                    LimitLine("Only devices broadcasting their own signal appear. A camera joined to someone's existing WiFi is a client, not an access point — it broadcasts no beacon and cannot show up here.")
                    LimitLine("WiFi uses the standard system scan, the same list your WiFi settings screen shows. No monitor mode, no packet capture, no deauth, no joining.")
                    LimitLine("Signature matches are a guess, not proof. A label says what a device looks like, not what it is doing.")
                    LimitLine("Closeness is approximate. It comes from signal strength, which walls, bodies and transmit power all distort.")
                    LimitLine("Scanning runs while Katydid is open, on either tab, and stops when the app leaves the foreground. Nothing scans in the background.")
                    LimitLine("Nothing on this screen is saved. Addresses and names stay in memory while the app is open, and are dropped when it goes to the background.")
                    LimitLine("The one exception, and only if you switch it on: “Following me” keeps an encrypted record of tracker sightings so it can spot one turning up repeatedly. It is off unless you turn it on, and you can wipe it at any time.")
                }
            }
        }
    }
}

/** A caret, drawn rather than imported so no icon dependency is added. */
@Composable
private fun Chevron(expanded: Boolean) {
    Canvas(modifier = Modifier.size(12.dp)) {
        val stroke = 1.8.dp.toPx()
        val tint = Color.White.copy(alpha = 0.65f)
        val midX = size.width / 2f
        if (expanded) {
            drawLine(tint, Offset(0f, size.height * 0.68f), Offset(midX, size.height * 0.32f), stroke)
            drawLine(tint, Offset(midX, size.height * 0.32f), Offset(size.width, size.height * 0.68f), stroke)
        } else {
            drawLine(tint, Offset(0f, size.height * 0.32f), Offset(midX, size.height * 0.68f), stroke)
            drawLine(tint, Offset(midX, size.height * 0.68f), Offset(size.width, size.height * 0.32f), stroke)
        }
    }
}

/**
 * 1-4 signal bars.
 *
 * The visual replacement for a dBm figure on the main card: it conveys "closer
 * or further" at a glance to someone who has never heard of a decibel-milliwatt,
 * without implying the precision a number would.
 */
@Composable
private fun SignalBars(level: Int) {
    Canvas(modifier = Modifier.size(width = 16.dp, height = 12.dp)) {
        val bars = 4
        val gap = size.width * 0.14f
        val barWidth = (size.width - gap * (bars - 1)) / bars
        for (index in 0 until bars) {
            val filled = index < level
            val fraction = 0.35f + 0.65f * (index + 1) / bars
            val barHeight = size.height * fraction
            drawRect(
                color = if (filled) Color.White.copy(alpha = 0.85f) else Color.White.copy(alpha = 0.18f),
                topLeft = Offset(index * (barWidth + gap), size.height - barHeight),
                size = androidx.compose.ui.geometry.Size(barWidth, barHeight),
            )
        }
    }
}

@Composable
private fun LimitLine(text: String) {
    Row {
        Text(text = "•", color = Color.White.copy(alpha = 0.45f), fontSize = 11.sp)
        Spacer(modifier = Modifier.width(6.dp))
        Text(
            text = text,
            color = Color.White.copy(alpha = 0.62f),
            fontSize = 11.sp,
            lineHeight = 15.sp,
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
                .padding(top = 10.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(Tuning.AmberBanner)
                .clickable { onGrantRequest() }
                .padding(horizontal = 12.dp, vertical = 8.dp),
        ) {
            Text(
                text = "Permission needed — tap to allow scanning",
                color = Color.White,
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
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
        color = Tuning.AmberBanner,
        fontSize = 12.sp,
        lineHeight = 16.sp,
        modifier = Modifier.padding(top = 10.dp),
    )
}

@Composable
private fun EmptyNote(text: String) {
    if (text.isEmpty()) return
    Text(
        text = text,
        color = Color.White.copy(alpha = 0.45f),
        fontSize = 12.sp,
        lineHeight = 16.sp,
        modifier = Modifier.padding(vertical = 10.dp),
    )
}

/**
 * One device.
 *
 * The main line is deliberately plain English: what it probably is, the name
 * it broadcast, and Near/Medium/Far with bars. No dBm, no MAC tail, no
 * channel, no beacon type - those are real information but they are jargon,
 * and on the main card they crowded out the one thing a user actually needs to
 * read. Tapping the card reveals them for anyone who wants them.
 *
 * [showRadio] tags the row with which radio heard it, which only matters on
 * the Flagged tab where the two are mixed together.
 *
 * The "Find this device" action lives in the expanded section rather than on
 * the collapsed row: the row is a scanning surface the user reads down, and a
 * button on every line would both crowd it and invite a mis-tap into a
 * full-screen takeover while scrolling.
 */
@Composable
private fun DeviceCard(
    device: DetectedDevice,
    showRadio: Boolean,
    expanded: Boolean,
    onToggle: () -> Unit,
    onLocate: () -> Unit,
) {
    val flagged = device.match?.surveillance == true
    val accent = when {
        flagged -> Tuning.RedBanner
        device.match != null -> Tuning.AmberBanner
        else -> Color.White.copy(alpha = 0.25f)
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 3.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(if (flagged) Color(0xFF241518) else Color(0xFF161C22))
            .clickable { onToggle() }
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
                    text = device.match?.label ?: unknownLabelFor(device.kind),
                    color = if (flagged) Color(0xFFFF9FA8) else Color.White,
                    fontSize = 14.sp,
                    fontWeight = if (flagged) FontWeight.Bold else FontWeight.Normal,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                // The advertised name / SSID, when the device broadcast one.
                device.name?.let { name ->
                    Text(
                        text = name,
                        color = Color.White.copy(alpha = 0.8f),
                        fontSize = 12.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Spacer(modifier = Modifier.size(3.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (showRadio) {
                        Text(
                            text = if (device.kind == RadioKind.BLUETOOTH) "Bluetooth" else "WiFi",
                            color = Color.White.copy(alpha = 0.5f),
                            fontSize = 11.sp,
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                    }
                    SignalBars(level = device.bars)
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = device.closeness.label,
                        color = Color.White.copy(alpha = 0.7f),
                        fontSize = 12.sp,
                    )
                    Text(
                        text = " · approx",
                        color = Color.White.copy(alpha = 0.4f),
                        fontSize = 11.sp,
                    )
                }
            }
            Chevron(expanded = expanded)
        }

        if (expanded) {
            Spacer(modifier = Modifier.size(8.dp))
            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                DetailLine("Signal", "${device.rssi} dBm (approximate, not a distance)")
                DetailLine(
                    label = if (device.kind == RadioKind.BLUETOOTH) "Address" else "BSSID",
                    value = device.shortId,
                )
                device.channel?.let { DetailLine("Channel", it.toString()) }
                device.match?.let { match ->
                    DetailLine("Matched on", match.evidence)
                    if (match.bestEffort) {
                        DetailLine("Confidence", "Best-effort — a guess, not proof")
                    }
                }
                if (device.match == null) {
                    DetailLine(
                        label = "Matched on",
                        value = "Nothing recognised — listed as-is, not guessed at",
                    )
                }
            }
            Spacer(modifier = Modifier.size(9.dp))
            FindThisButton(flagged = flagged, onClick = onLocate)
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
private fun FindThisButton(flagged: Boolean, onClick: () -> Unit) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .fillMaxWidth()
            .height(42.dp)
            .clip(RoundedCornerShape(9.dp))
            .background(if (flagged) Color(0xFF53242A) else Color(0xFF23303A))
            .clickable { onClick() },
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = "Find this device",
                color = Color.White,
                fontSize = 13.sp,
                fontWeight = FontWeight.Bold,
            )
            Spacer(modifier = Modifier.width(7.dp))
            Text(
                text = "hot / cold meter",
                color = Color.White.copy(alpha = 0.5f),
                fontSize = 11.sp,
            )
        }
    }
}

@Composable
private fun DetailLine(label: String, value: String) {
    Row {
        Text(
            text = label,
            color = Color.White.copy(alpha = 0.4f),
            fontSize = 10.sp,
            lineHeight = 14.sp,
            modifier = Modifier.width(78.dp),
        )
        Text(
            text = value,
            color = Color.White.copy(alpha = 0.6f),
            fontSize = 10.sp,
            lineHeight = 14.sp,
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
    RadioKind.WIFI -> "WiFi network"
}
