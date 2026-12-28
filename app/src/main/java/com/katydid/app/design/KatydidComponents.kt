package com.katydid.app.design

import androidx.annotation.DrawableRes
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.katydid.app.R
import kotlin.math.cos
import kotlin.math.sin

/**
 * Katydid's reusable Compose pieces.
 *
 * Everything here takes plain values — strings, colours, a [Verdict], a
 * drawable id — and knows nothing about scanning, detection or the device
 * model. That is deliberate: the Map and Following screens are meant to adopt
 * these next, and a component that reached into the radio model could not
 * follow them there.
 */

// ---------------------------------------------------------------------------
// Status-light badge + wordmark
// ---------------------------------------------------------------------------

/**
 * The mark on its white tile, haloed by the current [Verdict].
 *
 * **The katydid art never changes colour.** It is drawn from
 * `R.drawable.katydid_mark`, a straight transcription of
 * `branding/katydid-icon.svg`, with no tint applied — only the glow and the
 * 2dp ring around the tile carry the verdict. That rule is what lets the same
 * black-and-red mark be the launcher icon, the header badge and a printed
 * sticker without ever becoming three different logos.
 *
 * The halo is drawn *outside* the 30dp tile, which is why the composable
 * reserves 40dp: a glow clipped to the tile edge is just a border.
 */
@Composable
fun StatusLightBadge(
    verdict: Verdict,
    modifier: Modifier = Modifier,
    onLongPress: (() -> Unit)? = null,
) {
    val halo = verdict.accent
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .size(40.dp)
            // Long-press, not a tap: the gesture this carries (stealth) must
            // not be reachable by brushing the logo. `pointerInput` rather
            // than `combinedClickable` so no experimental API is pulled in,
            // and so a badge with no handler stays entirely inert.
            .then(
                if (onLongPress != null) {
                    Modifier.pointerInput(onLongPress) {
                        detectTapGestures(onLongPress = { onLongPress() })
                    }
                } else {
                    Modifier
                },
            ),
    ) {
        Canvas(modifier = Modifier.size(40.dp)) {
            val outer = size.minDimension / 2f
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        halo.copy(alpha = 0.55f),
                        halo.copy(alpha = 0.18f),
                        Color.Transparent,
                    ),
                    center = center,
                    radius = outer,
                ),
                radius = outer,
                center = center,
            )
        }
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(30.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(Color.White)
                .border(2.dp, halo, RoundedCornerShape(10.dp)),
        ) {
            Image(
                painter = painterResource(R.drawable.katydid_mark),
                contentDescription = null,
                modifier = Modifier.size(21.dp),
            )
        }
    }
}

/** "katydid", 20sp Space Grotesk 700. Always lowercase. */
@Composable
fun KatydidWordmark(modifier: Modifier = Modifier) {
    Text(
        text = "katydid",
        color = KatydidColors.TextPrimary,
        fontFamily = SpaceGrotesk,
        fontWeight = FontWeight.Bold,
        fontSize = 20.sp,
        modifier = modifier,
    )
}

/** The colour families a [StatusChip] can take. */
enum class ChipTone {
    GREEN,
    AMBER,
    RED,
    NEUTRAL,
    ;

    internal val foreground: Color
        get() = when (this) {
            GREEN -> KatydidColors.Green
            AMBER -> KatydidColors.Amber
            RED -> KatydidColors.Red
            NEUTRAL -> KatydidColors.TextDimmer
        }

    internal val fill: Color
        get() = when (this) {
            GREEN -> KatydidColors.GreenGlow.copy(alpha = 0.16f)
            AMBER -> KatydidColors.AmberTint
            RED -> KatydidColors.Red.copy(alpha = 0.14f)
            NEUTRAL -> KatydidColors.CardSurface
        }

    internal val outline: Color
        get() = when (this) {
            NEUTRAL -> KatydidColors.CardBorder
            else -> foreground.copy(alpha = 0.45f)
        }
}

/** A small pill: 11sp Space Grotesk 600. */
@Composable
fun StatusChip(
    label: String,
    tone: ChipTone,
    modifier: Modifier = Modifier,
) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .clip(RoundedCornerShape(50))
            .background(tone.fill)
            .border(1.dp, tone.outline, RoundedCornerShape(50))
            .padding(horizontal = 9.dp, vertical = 4.dp),
    ) {
        Text(
            text = label,
            color = tone.foreground,
            fontFamily = SpaceGrotesk,
            fontWeight = FontWeight.SemiBold,
            fontSize = 11.sp,
            maxLines = 1,
        )
    }
}

/** One chip's content, so a screen can hand the header a list. */
data class StatusChipSpec(val label: String, val tone: ChipTone)

/**
 * The top strip: status light, wordmark, then chips pushed to the right.
 *
 * [verdict] is the same value the verdict band receives. There is no second
 * parameter for the halo colour on purpose — the two cannot be set apart.
 */
@Composable
fun KatydidStatusBar(
    verdict: Verdict,
    chips: List<StatusChipSpec>,
    modifier: Modifier = Modifier,
    onBadgeLongPress: (() -> Unit)? = null,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier.fillMaxWidth(),
    ) {
        StatusLightBadge(verdict = verdict, onLongPress = onBadgeLongPress)
        Spacer(modifier = Modifier.width(6.dp))
        KatydidWordmark()
        Spacer(modifier = Modifier.weight(1f))
        for ((index, chip) in chips.withIndex()) {
            if (index > 0) Spacer(modifier = Modifier.width(6.dp))
            StatusChip(label = chip.label, tone = chip.tone)
        }
    }
}

// ---------------------------------------------------------------------------
// Verdict band
// ---------------------------------------------------------------------------

@DrawableRes
private fun verdictIcon(verdict: Verdict): Int = when (verdict) {
    // An ellipsis, not a tick. CLEAR here means "nothing recognised yet",
    // which is not the same as "nothing is there" - a green check over a scan
    // that cannot see silent devices, rotating identifiers or makers missing
    // from the tables is a promise the app has no way to keep.
    Verdict.CLEAR -> R.drawable.ic_verdict_listening
    Verdict.WORTH_A_LOOK -> R.drawable.ic_verdict_look
    Verdict.ALERT -> R.drawable.ic_verdict_alert
}

/**
 * The headline verdict, as a 17dp rounded card coloured by [verdict].
 *
 * Shares its state with [StatusLightBadge] — pass the same [Verdict] to both
 * and they can never disagree.
 *
 * [onClick] is optional. When it is null the band is not clickable, the
 * chevron is hidden, and the row is not offered to a screen reader as
 * actionable: a card that ripples and then does nothing reads as broken.
 */
@Composable
fun VerdictBand(
    verdict: Verdict,
    headline: String,
    subline: String,
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
) {
    val shape = RoundedCornerShape(17.dp)
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .background(verdict.bandFill)
            .border(1.dp, verdict.accent.copy(alpha = 0.45f), shape)
            .then(if (onClick != null) Modifier.clickable { onClick() } else Modifier)
            .padding(horizontal = 14.dp, vertical = 13.dp),
    ) {
        Icon(
            painter = painterResource(verdictIcon(verdict)),
            contentDescription = null,
            tint = verdict.accent,
            modifier = Modifier.size(22.dp),
        )
        Spacer(modifier = Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = headline,
                color = KatydidColors.TextPrimary,
                fontFamily = SpaceGrotesk,
                fontWeight = FontWeight.Bold,
                fontSize = 16.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = subline,
                color = verdict.supportText,
                fontFamily = Inter,
                fontWeight = FontWeight.Normal,
                fontSize = 12.5.sp,
                lineHeight = 17.sp,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (onClick != null) {
            Spacer(modifier = Modifier.width(8.dp))
            Icon(
                painter = painterResource(R.drawable.ic_chevron_right),
                contentDescription = null,
                tint = verdict.accent.copy(alpha = 0.8f),
                modifier = Modifier.size(18.dp),
            )
        }
    }
}

// ---------------------------------------------------------------------------
// Honest radar
// ---------------------------------------------------------------------------

/**
 * One dot on the radar.
 *
 * [strength] is 0..1, where 1 is the strongest signal and lands nearest the
 * centre. [id] exists only to pick a stable arbitrary angle — see
 * [HonestRadar] for why the angle is meaningless and must stay that way.
 */
data class RadarBlip(
    val id: String,
    val strength: Float,
    val color: Color,
    val ringed: Boolean = false,
)

/**
 * The radar, drawn honestly.
 *
 * ## The one rule
 *
 * **A phone radio measures signal strength. It cannot measure bearing.** So a
 * blip's distance from the centre is real information — it comes from
 * [RadarBlip.strength] — and its *angle carries no meaning whatsoever*. The
 * angle is derived from a hash of [RadarBlip.id] purely so a given device sits
 * still between frames instead of skating around the dial.
 *
 * Nothing in this component, and nothing in any caption near it, may imply
 * direction. That is why [radarCaption] ships next to it rather than being
 * left to each caller to word.
 */
@Composable
fun HonestRadar(
    blips: List<RadarBlip>,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier) {
        val centre = Offset(size.width / 2f, size.height / 2f)
        val maxRadius = size.minDimension / 2f * 0.92f

        // Soft glow behind the rings.
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(
                    KatydidColors.Green.copy(alpha = 0.10f),
                    Color.Transparent,
                ),
                center = centre,
                radius = maxRadius,
            ),
            radius = maxRadius,
            center = centre,
        )

        // Three concentric rings.
        val ringColor = KatydidColors.Green.copy(alpha = 0.16f)
        for (step in 1..3) {
            drawCircle(
                color = ringColor,
                radius = maxRadius * step / 3f,
                center = centre,
                style = Stroke(width = 1.dp.toPx()),
            )
        }

        // Faint crosshairs.
        val crossColor = KatydidColors.Green.copy(alpha = 0.10f)
        val crossStroke = 1.dp.toPx()
        drawLine(
            color = crossColor,
            start = Offset(centre.x - maxRadius, centre.y),
            end = Offset(centre.x + maxRadius, centre.y),
            strokeWidth = crossStroke,
        )
        drawLine(
            color = crossColor,
            start = Offset(centre.x, centre.y - maxRadius),
            end = Offset(centre.x, centre.y + maxRadius),
            strokeWidth = crossStroke,
        )

        // Device dots. Radius from strength, angle from a hash — see the KDoc.
        for (blip in blips) {
            val clamped = blip.strength.coerceIn(0f, 1f)
            val fraction = (1f - clamped).coerceIn(0.20f, 0.94f)
            val degrees = (((blip.id.hashCode() % 360) + 360) % 360).toFloat()
            val radians = Math.toRadians(degrees.toDouble())
            val point = Offset(
                x = centre.x + (cos(radians) * maxRadius * fraction).toFloat(),
                y = centre.y + (sin(radians) * maxRadius * fraction).toFloat(),
            )
            val dot = 5.5.dp.toPx()
            if (blip.ringed) {
                drawCircle(
                    color = blip.color.copy(alpha = 0.65f),
                    radius = dot * 1.95f,
                    center = point,
                    style = Stroke(width = 1.4.dp.toPx()),
                )
            }
            drawCircle(color = blip.color, radius = dot, center = point)
        }

        // "You", last, so nothing is drawn over it.
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(KatydidColors.GreenGlow, Color.Transparent),
                center = centre,
                radius = 17.dp.toPx(),
            ),
            radius = 17.dp.toPx(),
            center = centre,
        )
        drawCircle(color = KatydidColors.Green, radius = 7.dp.toPx(), center = centre)
    }
}

/**
 * The caption that must appear under [HonestRadar].
 *
 * Shipped as a component rather than as a string each screen retypes, so the
 * disclaimer cannot drift into something that hints at direction.
 */
@Composable
fun RadarCaption(modifier: Modifier = Modifier) {
    Text(
        text = "Rings show how close a signal is, by strength — not which direction it's in.",
        color = KatydidColors.TextDimmer,
        fontFamily = Inter,
        fontWeight = FontWeight.Normal,
        fontSize = 11.5.sp,
        lineHeight = 16.sp,
        textAlign = TextAlign.Center,
        modifier = modifier.fillMaxWidth(),
    )
}

// ---------------------------------------------------------------------------
// Device row
// ---------------------------------------------------------------------------

/** 1-3 bars. The visual stand-in for a dBm figure, which never appears here. */
@Composable
fun SignalBars(
    level: Int,
    tone: Color = KatydidColors.TextMuted,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier.size(width = 15.dp, height = 12.dp)) {
        val bars = 3
        val gap = size.width * 0.18f
        val barWidth = (size.width - gap * (bars - 1)) / bars
        for (index in 0 until bars) {
            val fraction = 0.42f + 0.58f * (index + 1) / bars
            val barHeight = size.height * fraction
            drawRect(
                color = if (index < level) tone else tone.copy(alpha = 0.22f),
                topLeft = Offset(index * (barWidth + gap), size.height - barHeight),
                size = androidx.compose.ui.geometry.Size(barWidth, barHeight),
            )
        }
    }
}

/**
 * One device in the list.
 *
 * The right-hand side is either a chip or signal bars, never both: the chip is
 * a verdict and the bars are a measurement, and showing them together invited
 * reading the bars as evidence for the chip.
 *
 * [proximityWord] is plain language — "Very close", "Nearby", "Far". No dBm
 * reaches this component, by construction: there is no parameter for it.
 */
@Composable
fun DeviceRow(
    accent: Color,
    @DrawableRes icon: Int,
    name: String,
    subline: String,
    proximityWord: String,
    modifier: Modifier = Modifier,
    chipLabel: String? = null,
    chipTone: ChipTone = ChipTone.AMBER,
    signalLevel: Int? = null,
    /**
     * Colour for the proximity word and the signal bars.
     *
     * Its own parameter, not borrowed from [accent] or [chipTone], because
     * distance and state are independent facts. The proximity word used to
     * take the chip's colour, which meant a flagged device rendered "Very
     * close" in amber - distance wearing the costume of a warning. See
     * KatydidColors.ProximityFar/Nearby/VeryClose for the scale.
     */
    proximityTone: Color = KatydidColors.TextMuted,
    /**
     * The card outline, which is where row STATE lives.
     *
     * Type colour is on the icon and the left bar; state is the border and the
     * chip. Keeping them on separate parts of the row is what lets a violet
     * tracker read as green-because-mine without the two facts fighting.
     */
    borderTone: Color = KatydidColors.CardBorder,
    onClick: (() -> Unit)? = null,
) {
    val shape = RoundedCornerShape(15.dp)
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .background(KatydidColors.CardSurface)
            .border(1.dp, borderTone, shape)
            .then(if (onClick != null) Modifier.clickable { onClick() } else Modifier)
            .padding(end = 12.dp),
    ) {
        // The 4dp category bar, inset so it reads as part of the card.
        Box(
            modifier = Modifier
                .padding(start = 10.dp, top = 12.dp, bottom = 12.dp)
                .width(4.dp)
                .height(38.dp)
                .clip(RoundedCornerShape(50))
                .background(accent),
        )
        Spacer(modifier = Modifier.width(10.dp))
        Icon(
            painter = painterResource(icon),
            contentDescription = null,
            tint = accent,
            modifier = Modifier.size(18.dp),
        )
        Spacer(modifier = Modifier.width(11.dp))
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(vertical = 12.dp),
        ) {
            Text(
                text = name,
                color = KatydidColors.TextPrimary,
                fontFamily = Inter,
                fontWeight = FontWeight.SemiBold,
                fontSize = 14.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (subline.isNotEmpty()) {
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = subline,
                    color = KatydidColors.TextMuted,
                    fontFamily = Inter,
                    fontWeight = FontWeight.Normal,
                    fontSize = 12.sp,
                    lineHeight = 16.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Spacer(modifier = Modifier.width(10.dp))
        Column(horizontalAlignment = Alignment.End) {
            Text(
                text = proximityWord,
                color = proximityTone,
                fontFamily = SpaceGrotesk,
                fontWeight = FontWeight.SemiBold,
                fontSize = 12.sp,
                maxLines = 1,
            )
            if (chipLabel != null) {
                Spacer(modifier = Modifier.height(5.dp))
                StatusChip(label = chipLabel, tone = chipTone)
            } else if (signalLevel != null) {
                Spacer(modifier = Modifier.height(6.dp))
                SignalBars(level = signalLevel, tone = proximityTone)
            }
        }
    }
}

// ---------------------------------------------------------------------------
// Sub-tabs
// ---------------------------------------------------------------------------

/** Pill row. The active pill is a green fill with dark text. */
@Composable
fun SubTabRow(
    labels: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(50))
            .background(KatydidColors.CardSurface)
            .border(1.dp, KatydidColors.CardBorder, RoundedCornerShape(50))
            .padding(3.dp),
        horizontalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        for ((index, label) in labels.withIndex()) {
            val active = index == selectedIndex
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .weight(1f)
                    .height(34.dp)
                    .clip(RoundedCornerShape(50))
                    .background(if (active) KatydidColors.Green else Color.Transparent)
                    .clickable { onSelect(index) },
            ) {
                Text(
                    text = label,
                    color = if (active) KatydidColors.OnGreen else KatydidColors.TextMuted,
                    fontFamily = SpaceGrotesk,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 12.5.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

// ---------------------------------------------------------------------------
// Bottom navigation
// ---------------------------------------------------------------------------

/**
 * One destination.
 *
 * [enabled] exists for a destination the app does not have a screen for yet.
 * It is drawn, so the bar keeps its shape and the user can see where things
 * will live, but it is not clickable and not offered to a screen reader as
 * actionable — a nav item that animates a press and goes nowhere is worse
 * than one that is visibly not ready.
 */
data class NavItem(
    val label: String,
    @DrawableRes val icon: Int,
    val enabled: Boolean = true,
)

@Composable
fun KatydidBottomNav(
    items: List<NavItem>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .background(KatydidColors.BackgroundBase)
            .padding(top = 8.dp, bottom = 8.dp),
    ) {
        for ((index, item) in items.withIndex()) {
            val active = index == selectedIndex
            val tint = when {
                active -> KatydidColors.Green
                item.enabled -> KatydidColors.NavInactive
                else -> KatydidColors.NavInactive.copy(alpha = 0.45f)
            }
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier
                    .weight(1f)
                    .clickable(enabled = item.enabled) { onSelect(index) }
                    .padding(vertical = 4.dp),
            ) {
                Icon(
                    painter = painterResource(item.icon),
                    contentDescription = item.label,
                    tint = tint,
                    modifier = Modifier.size(21.dp),
                )
                Spacer(modifier = Modifier.height(3.dp))
                Text(
                    text = item.label,
                    color = tint,
                    fontFamily = SpaceGrotesk,
                    fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                    fontSize = 10.sp,
                    maxLines = 1,
                )
            }
        }
    }
}

/** The four destinations, in the order the design fixes them. */
@Composable
fun katydidNavItems(settingsEnabled: Boolean = false): List<NavItem> = listOf(
    NavItem("Scan", R.drawable.ic_nav_scan),
    NavItem("Map", R.drawable.ic_nav_map),
    NavItem("Following", R.drawable.ic_nav_following),
    NavItem("Settings", R.drawable.ic_nav_settings, enabled = settingsEnabled),
)
