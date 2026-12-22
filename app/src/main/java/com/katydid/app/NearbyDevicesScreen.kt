package com.katydid.app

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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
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
 * The "Nearby devices" view: what the radios can hear, grouped by radio, with
 * signature matches pulled to the top.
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
    onGrantRequest: () -> Unit,
    modifier: Modifier = Modifier,
) {
    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .background(Color(0xFF0E1216))
            .padding(horizontal = 12.dp),
    ) {
        item { LimitsNotice(scanning = scanning) }

        item {
            RadioSectionHeader(
                title = "Bluetooth",
                state = bluetoothState,
                count = bluetooth.size,
                onGrantRequest = onGrantRequest,
            )
        }
        items(bluetooth, key = { it.key }) { device -> DeviceRow(device) }
        if (bluetoothState == RadioAvailability.READY && bluetooth.isEmpty()) {
            item { EmptyNote("Nothing heard yet on Bluetooth.") }
        }

        item {
            RadioSectionHeader(
                title = "WiFi",
                state = wifiState,
                count = wifi.size,
                onGrantRequest = onGrantRequest,
            )
        }
        items(wifi, key = { it.key }) { device -> DeviceRow(device) }
        if (wifiState == RadioAvailability.READY && wifi.isEmpty()) {
            item { EmptyNote("No access points in range yet.") }
        }

        item { Spacer(modifier = Modifier.size(24.dp)) }
    }
}

/**
 * The honest part. Stated up front rather than buried, because every one of
 * these limits changes what an empty list means.
 */
@Composable
private fun LimitsNotice(scanning: Boolean) {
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
        Spacer(modifier = Modifier.size(6.dp))
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(10.dp))
                .background(Color(0xFF181F26))
                .padding(10.dp),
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

@Composable
private fun RadioSectionHeader(
    title: String,
    state: RadioAvailability,
    count: Int,
    onGrantRequest: () -> Unit,
) {
    Column(modifier = Modifier.padding(top = 16.dp, bottom = 6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = title,
                color = Color.White,
                fontSize = 15.sp,
                fontWeight = FontWeight.Bold,
            )
            Spacer(modifier = Modifier.width(8.dp))
            if (state == RadioAvailability.READY) {
                Text(
                    text = if (count == 1) "1 device" else "$count devices",
                    color = Color.White.copy(alpha = 0.55f),
                    fontSize = 12.sp,
                )
            }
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
        modifier = Modifier.padding(vertical = 6.dp),
    )
}

/**
 * One device. A flagged device leads with what it probably is; an unmatched
 * one is listed plainly and never guessed at.
 */
@Composable
private fun DeviceRow(device: DetectedDevice) {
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
