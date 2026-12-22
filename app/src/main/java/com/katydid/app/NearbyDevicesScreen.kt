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

/**
 * The "Nearby devices" view: what the radios can hear, with the detections
 * that matter pulled to the very top.
 *
 * Ordered deliberately: **How this works -> Flagged -> Bluetooth -> WiFi**.
 * Flagged devices from both radios are surfaced together above everything
 * else, so a tracker or body camera is the first thing on screen rather than
 * something found by scrolling past thirty pairs of earbuds. The per-radio
 * sections below stay complete - a flagged device appears in both, once as an
 * alert and once in its radio's full list - and each collapses so reaching
 * WiFi does not mean scrolling through every Bluetooth device.
 *
 * Draws over the map rather than replacing it, so the map keeps its state,
 * its fix and its tile cache while the user is in here.
 */
@Composable
fun NearbyDevicesPanel(
    bluetooth: List<DetectedDevice>,
    bluetoothState: RadioAvailability,
    wifi: List<DetectedDevice>,
    wifiState: RadioAvailability,
    scanning: Boolean,
    disclaimerExpanded: Boolean,
    onDisclaimerToggle: (Boolean) -> Unit,
    onGrantRequest: () -> Unit,
    modifier: Modifier = Modifier,
) {
    // Both radios' signature matches, strongest signal first.
    val flagged = remember(bluetooth, wifi) {
        (bluetooth + wifi)
            .filter { it.match?.surveillance == true }
            .sortedByDescending { it.rssi }
    }

    // Section collapse is per-visit, not persisted: the only value this app
    // writes to disk is the disclaimer boolean.
    var bluetoothExpanded by remember { mutableStateOf(true) }
    var wifiExpanded by remember { mutableStateOf(true) }

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .background(Color(0xFF0E1216))
            .padding(horizontal = 12.dp),
    ) {
        item {
            HowThisWorksRow(
                scanning = scanning,
                expanded = disclaimerExpanded,
                onToggle = { onDisclaimerToggle(!disclaimerExpanded) },
            )
        }

        item { FlaggedHeader(count = flagged.size) }
        // Keys are prefixed because a flagged device also appears in its radio
        // section below, and a LazyColumn rejects a duplicate key outright.
        items(flagged, key = { "flagged:" + it.key }) { device ->
            DeviceRow(device = device, showRadio = true)
        }
        if (flagged.isEmpty()) {
            item {
                EmptyNote(
                    "Nothing matching a known surveillance signature right now. " +
                        "That is not proof nothing is there - only that nothing was recognised.",
                )
            }
        }

        item {
            RadioSectionHeader(
                title = "Bluetooth",
                state = bluetoothState,
                count = bluetooth.size,
                expanded = bluetoothExpanded,
                onToggle = { bluetoothExpanded = !bluetoothExpanded },
                onGrantRequest = onGrantRequest,
            )
        }
        if (bluetoothExpanded) {
            items(bluetooth, key = { "bt:" + it.key }) { device -> DeviceRow(device) }
            if (bluetoothState == RadioAvailability.READY && bluetooth.isEmpty()) {
                item { EmptyNote("Nothing heard yet on Bluetooth.") }
            }
        }

        item {
            RadioSectionHeader(
                title = "WiFi",
                state = wifiState,
                count = wifi.size,
                expanded = wifiExpanded,
                onToggle = { wifiExpanded = !wifiExpanded },
                onGrantRequest = onGrantRequest,
            )
        }
        if (wifiExpanded) {
            items(wifi, key = { "wifi:" + it.key }) { device -> DeviceRow(device) }
            if (wifiState == RadioAvailability.READY && wifi.isEmpty()) {
                item { EmptyNote("No access points in range yet.") }
            }
        }

        item { Spacer(modifier = Modifier.size(24.dp)) }
    }
}

/**
 * The honest part, as a collapsible row.
 *
 * Expanded on first launch so a new user reads the limits once - every one of
 * them changes what an empty list means - and collapsible thereafter, with the
 * choice remembered across launches. That memory is the single persisted
 * boolean in [UiPreferences]; nothing about any scan is written anywhere.
 */
@Composable
private fun HowThisWorksRow(
    scanning: Boolean,
    expanded: Boolean,
    onToggle: () -> Unit,
) {
    Column(modifier = Modifier.padding(top = 12.dp, bottom = 4.dp)) {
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
                    LimitLine("Nothing is saved. Addresses and names stay in memory while the app is open, and are dropped when it goes to the background.")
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
            // Pointing up: the section is open.
            drawLine(tint, Offset(0f, size.height * 0.68f), Offset(midX, size.height * 0.32f), stroke)
            drawLine(tint, Offset(midX, size.height * 0.32f), Offset(size.width, size.height * 0.68f), stroke)
        } else {
            drawLine(tint, Offset(0f, size.height * 0.32f), Offset(midX, size.height * 0.68f), stroke)
            drawLine(tint, Offset(midX, size.height * 0.68f), Offset(size.width, size.height * 0.32f), stroke)
        }
    }
}

/**
 * The pinned section. Always visible and never collapsible: it is the reason
 * the screen exists, and hiding it behind a tap would defeat the point.
 */
@Composable
private fun FlaggedHeader(count: Int) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.padding(top = 18.dp, bottom = 6.dp),
    ) {
        Box(
            modifier = Modifier
                .size(9.dp)
                .clip(CircleShape)
                .background(if (count > 0) Tuning.RedBanner else Color.White.copy(alpha = 0.25f)),
        )
        Spacer(modifier = Modifier.width(8.dp))
        Text(
            text = if (count > 0) "Flagged · $count" else "Flagged",
            color = if (count > 0) Color(0xFFFF9FA8) else Color.White,
            fontSize = 15.sp,
            fontWeight = FontWeight.Bold,
        )
        Spacer(modifier = Modifier.width(8.dp))
        Text(
            text = "both radios",
            color = Color.White.copy(alpha = 0.45f),
            fontSize = 11.sp,
        )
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

/**
 * A collapsible radio section header carrying its own count, so the user can
 * fold Bluetooth away and reach WiFi in one tap.
 */
@Composable
private fun RadioSectionHeader(
    title: String,
    state: RadioAvailability,
    count: Int,
    expanded: Boolean,
    onToggle: () -> Unit,
    onGrantRequest: () -> Unit,
) {
    Column(modifier = Modifier.padding(top = 18.dp, bottom = 6.dp)) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(8.dp))
                .clickable { onToggle() }
                .padding(vertical = 6.dp),
        ) {
            Text(
                text = if (state == RadioAvailability.READY) "$title · $count" else title,
                color = Color.White,
                fontSize = 15.sp,
                fontWeight = FontWeight.Bold,
            )
            Spacer(modifier = Modifier.weight(1f))
            Text(
                text = if (expanded) "Hide" else "Show",
                color = Color.White.copy(alpha = 0.5f),
                fontSize = 11.sp,
            )
            Spacer(modifier = Modifier.width(6.dp))
            Chevron(expanded = expanded)
        }
        when (state) {
            RadioAvailability.READY -> Unit

            RadioAvailability.NEEDS_PERMISSION -> Box(
                modifier = Modifier
                    .padding(top = 6.dp)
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
}

@Composable
private fun StateNote(text: String) {
    Text(
        text = text,
        color = Tuning.AmberBanner,
        fontSize = 12.sp,
        lineHeight = 16.sp,
        modifier = Modifier.padding(top = 4.dp),
    )
}

@Composable
private fun EmptyNote(text: String) {
    Text(
        text = text,
        color = Color.White.copy(alpha = 0.45f),
        fontSize = 12.sp,
        lineHeight = 16.sp,
        modifier = Modifier.padding(vertical = 6.dp),
    )
}

/**
 * One device. A flagged device leads with what it probably is; an unmatched
 * one is listed plainly and never guessed at.
 *
 * [showRadio] tags the row with which radio heard it, which only matters in
 * the Flagged section where the two are mixed together.
 */
@Composable
private fun DeviceRow(device: DetectedDevice, showRadio: Boolean = false) {
    val flagged = device.match?.surveillance == true
    val accent = when {
        flagged -> Tuning.RedBanner
        device.match != null -> Tuning.AmberBanner
        else -> Color.White.copy(alpha = 0.25f)
    }
    Row(
        verticalAlignment = Alignment.Top,
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 3.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(if (flagged) Color(0xFF241518) else Color(0xFF161C22))
            .padding(10.dp),
    ) {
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
            Text(
                text = buildString {
                    if (showRadio) {
                        append(if (device.kind == RadioKind.BLUETOOTH) "Bluetooth · " else "WiFi · ")
                    }
                    append(device.closeness.label)
                    append(" · approx · ")
                    append(device.rssi)
                    append(" dBm · ")
                    append(device.shortId)
                    device.channel?.let {
                        append(" · ch ")
                        append(it)
                    }
                },
                color = Color.White.copy(alpha = 0.5f),
                fontSize = 11.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            // Why this matched, so the user can weigh it themselves.
            device.match?.let { match ->
                Text(
                    text = if (match.bestEffort) {
                        "${match.evidence} · best-effort match"
                    } else {
                        match.evidence
                    },
                    color = Color.White.copy(alpha = 0.45f),
                    fontSize = 10.sp,
                    lineHeight = 14.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

private fun unknownLabelFor(kind: RadioKind): String = when (kind) {
    RadioKind.BLUETOOTH -> "Unknown Bluetooth device"
    RadioKind.WIFI -> "WiFi network"
}
