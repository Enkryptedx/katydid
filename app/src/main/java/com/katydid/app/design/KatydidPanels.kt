package com.katydid.app.design

import androidx.annotation.DrawableRes
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Screen-level pieces shared by Following me, Map and Locate.
 *
 * Same rule as [KatydidComponents]: plain values in, no app model, so any
 * screen can use any of these.
 */

// ---------------------------------------------------------------------------
// Headings and footnotes
// ---------------------------------------------------------------------------

/** Big screen title plus its one-line explanation. */
@Composable
fun ScreenTitle(
    title: String,
    subtitle: String,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier.fillMaxWidth()) {
        Text(
            text = title,
            color = KatydidColors.TextPrimary,
            fontFamily = SpaceGrotesk,
            fontWeight = FontWeight.Bold,
            fontSize = 22.sp,
        )
        if (subtitle.isNotEmpty()) {
            Spacer(modifier = Modifier.height(3.dp))
            Text(
                text = subtitle,
                color = KatydidColors.TextMuted,
                fontFamily = Inter,
                fontWeight = FontWeight.Normal,
                fontSize = 13.sp,
                lineHeight = 18.sp,
            )
        }
    }
}

/** Small all-caps divider label, e.g. "EVERY TIME IT WAS NEAR YOU". */
@Composable
fun SectionLabel(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text.uppercase(),
        color = KatydidColors.TextDimmer,
        fontFamily = SpaceGrotesk,
        fontWeight = FontWeight.SemiBold,
        fontSize = 10.5.sp,
        letterSpacing = 1.sp,
        modifier = modifier,
    )
}

/** Centred footnote with a small leading icon — the privacy/encryption lines. */
@Composable
fun FootnoteWithIcon(
    @DrawableRes icon: Int,
    text: String,
    modifier: Modifier = Modifier,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
        modifier = modifier.fillMaxWidth(),
    ) {
        Icon(
            painter = painterResource(icon),
            contentDescription = null,
            tint = KatydidColors.TextFaint,
            modifier = Modifier.size(12.dp),
        )
        Spacer(modifier = Modifier.width(6.dp))
        Text(
            text = text,
            color = KatydidColors.TextFaint,
            fontFamily = Inter,
            fontWeight = FontWeight.Normal,
            fontSize = 11.sp,
            textAlign = TextAlign.Center,
        )
    }
}

// ---------------------------------------------------------------------------
// Buttons
// ---------------------------------------------------------------------------

/**
 * The green primary action.
 *
 * [enabled] drives the click as well as the colours — a hand-drawn button that
 * only *looks* disabled still ripples, still fires and still reads as
 * actionable to a screen reader.
 */
@Composable
fun KatydidPrimaryButton(
    label: String,
    modifier: Modifier = Modifier,
    @DrawableRes icon: Int? = null,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    val shape = RoundedCornerShape(14.dp)
    val fill = if (enabled) KatydidColors.Green else KatydidColors.Green.copy(alpha = 0.28f)
    val ink = if (enabled) KatydidColors.OnGreen else KatydidColors.OnGreen.copy(alpha = 0.55f)
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
        modifier = modifier
            .fillMaxWidth()
            .height(52.dp)
            .clip(shape)
            .background(fill)
            .clickable(enabled = enabled) { onClick() },
    ) {
        if (icon != null) {
            Icon(
                painter = painterResource(icon),
                contentDescription = null,
                tint = ink,
                modifier = Modifier.size(18.dp),
            )
            Spacer(modifier = Modifier.width(9.dp))
        }
        Text(
            text = label,
            color = ink,
            fontFamily = SpaceGrotesk,
            fontWeight = FontWeight.Bold,
            fontSize = 15.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/**
 * The quiet outlined action that sits under a primary.
 *
 * @param fillWidth true for the usual case - a block-level action under a
 *   primary, spanning the card. **Set it false for a button sitting in a Row
 *   beside other content.** This composable used to call [fillMaxWidth]
 *   unconditionally, inside itself, where no caller could override it: a
 *   `Modifier.width(...)` passed in was simply beaten by the chain below it.
 *   In a Row next to a `weight(1f)` column that made the button claim the whole
 *   width and left the label none, which is exactly how "Feel each one" lost
 *   every buzz name and became a column of tall empty rows with one Play.
 */
@Composable
fun KatydidGhostButton(
    label: String,
    modifier: Modifier = Modifier,
    tone: Color = KatydidColors.TextPrimary,
    enabled: Boolean = true,
    fillWidth: Boolean = true,
    onClick: () -> Unit,
) {
    val shape = RoundedCornerShape(14.dp)
    val ink = if (enabled) tone else tone.copy(alpha = 0.4f)
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .then(
                // Wide enough for a short label at a large font scale, and no
                // wider than it needs: the Row's other child keeps the rest.
                if (fillWidth) Modifier.fillMaxWidth() else Modifier.widthIn(min = 88.dp),
            )
            .height(48.dp)
            .clip(shape)
            .background(KatydidColors.CardSurface)
            .border(1.dp, KatydidColors.CardBorder, shape)
            .clickable(enabled = enabled) { onClick() },
    ) {
        Text(
            text = label,
            color = ink,
            fontFamily = SpaceGrotesk,
            fontWeight = FontWeight.SemiBold,
            fontSize = 14.sp,
            maxLines = 1,
        )
    }
}

// ---------------------------------------------------------------------------
// Following me: summary stats and the occasion timeline
// ---------------------------------------------------------------------------

/** One number with its label underneath. */
@Composable
fun StatCell(
    value: String,
    label: String,
    modifier: Modifier = Modifier,
    tone: Color = KatydidColors.TextPrimary,
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = modifier,
    ) {
        Text(
            text = value,
            color = tone,
            fontFamily = SpaceGrotesk,
            fontWeight = FontWeight.Bold,
            fontSize = 19.sp,
            maxLines = 1,
        )
        Spacer(modifier = Modifier.height(1.dp))
        Text(
            text = label,
            color = KatydidColors.TextDimmer,
            fontFamily = Inter,
            fontWeight = FontWeight.Normal,
            fontSize = 10.5.sp,
            maxLines = 1,
        )
    }
}

/**
 * The occasion timeline.
 *
 * One dot per occasion, joined by a hairline. **A hollow dot means that
 * occasion had no location fix** — the record exists, the position does not.
 * That distinction is the whole reason the strip is drawn rather than
 * summarised: "4 occasions" hides the fact that one of them cannot be placed,
 * and a report that quietly implies four known positions would be wrong.
 */
@Composable
fun TimelineStrip(
    /** One entry per occasion; true when that occasion carried a position. */
    hasFix: List<Boolean>,
    modifier: Modifier = Modifier,
    tone: Color = KatydidColors.Amber,
) {
    if (hasFix.isEmpty()) return
    Canvas(
        modifier = modifier
            .fillMaxWidth()
            .height(16.dp),
    ) {
        val r = 4.5.dp.toPx()
        val y = size.height / 2f
        val count = hasFix.size
        val startX = r
        val endX = size.width - r
        val step = if (count > 1) (endX - startX) / (count - 1) else 0f

        drawLine(
            color = tone.copy(alpha = 0.30f),
            start = Offset(startX, y),
            end = Offset(if (count > 1) endX else startX, y),
            strokeWidth = 1.dp.toPx(),
        )
        hasFix.forEachIndexed { index, placed ->
            val x = startX + step * index
            if (placed) {
                drawCircle(color = tone, radius = r, center = Offset(x, y))
            } else {
                // Hollow: the occasion happened, the position is unknown.
                drawCircle(
                    color = KatydidColors.BackgroundBase,
                    radius = r,
                    center = Offset(x, y),
                )
                drawCircle(
                    color = tone,
                    radius = r,
                    center = Offset(x, y),
                    style = Stroke(width = 1.6.dp.toPx()),
                )
            }
        }
    }
}

/** One row of the occasion list: time, where, and how close. */
@Composable
fun OccasionRow(
    time: String,
    place: String,
    closeness: String,
    modifier: Modifier = Modifier,
    placed: Boolean = true,
    tone: Color = KatydidColors.Amber,
    /** Tap to reveal the exact coordinates for this occasion. */
    onClick: (() -> Unit)? = null,
) {
    val shape = RoundedCornerShape(12.dp)
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .background(KatydidColors.CardSurface)
            .then(if (onClick != null) Modifier.clickable { onClick() } else Modifier)
            .padding(horizontal = 13.dp, vertical = 11.dp),
    ) {
        Text(
            text = time,
            color = KatydidColors.TextPrimary,
            fontFamily = SpaceGrotesk,
            fontWeight = FontWeight.SemiBold,
            fontSize = 12.5.sp,
            maxLines = 1,
        )
        Spacer(modifier = Modifier.width(12.dp))
        Text(
            text = place,
            color = if (placed) KatydidColors.TextMuted else KatydidColors.TextFaint,
            fontFamily = Inter,
            fontWeight = FontWeight.Normal,
            fontSize = 12.5.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        if (closeness.isNotEmpty()) {
            Spacer(modifier = Modifier.width(10.dp))
            Text(
                text = closeness,
                color = if (placed) tone else KatydidColors.TextDimmer,
                fontFamily = SpaceGrotesk,
                fontWeight = FontWeight.SemiBold,
                fontSize = 11.sp,
                maxLines = 1,
            )
        }
    }
}

// ---------------------------------------------------------------------------
// Locate: trend pill and the proximity meter
// ---------------------------------------------------------------------------

/** "Getting warmer" / "Getting colder" / "Holding steady". */
@Composable
fun TrendPill(
    label: String,
    tone: Color,
    modifier: Modifier = Modifier,
    @DrawableRes icon: Int? = null,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier
            .clip(RoundedCornerShape(50))
            .background(tone.copy(alpha = 0.14f))
            .border(1.dp, tone.copy(alpha = 0.45f), RoundedCornerShape(50))
            .padding(horizontal = 14.dp, vertical = 7.dp),
    ) {
        if (icon != null) {
            Icon(
                painter = painterResource(icon),
                contentDescription = null,
                tint = tone,
                modifier = Modifier.size(13.dp),
            )
            Spacer(modifier = Modifier.width(6.dp))
        }
        Text(
            text = label,
            color = tone,
            fontFamily = SpaceGrotesk,
            fontWeight = FontWeight.SemiBold,
            fontSize = 13.sp,
            maxLines = 1,
        )
    }
}

/**
 * The big circular proximity meter.
 *
 * ## What the ring means, and what it must never mean
 *
 * The sweep is **signal strength only**. It is a radial dial because that is a
 * familiar way to read "more or less", not because any part of the circle
 * points anywhere: a phone radio measures strength and cannot measure bearing.
 * The arc therefore always starts at the same place and grows the same way
 * regardless of which way the phone is held, and the caption under it says so.
 *
 * [fraction] is 0..1 strength. [headline] is the plain-language word; [reading]
 * is the honest technical line underneath, which is the one place on this
 * screen a dBm figure is allowed, because here the user has deliberately
 * entered a hunting mode and the raw number genuinely helps.
 */
@Composable
fun ProximityMeter(
    fraction: Float,
    headline: String,
    reading: String,
    tone: Color,
    modifier: Modifier = Modifier,
) {
    Box(contentAlignment = Alignment.Center, modifier = modifier) {
        Canvas(modifier = Modifier.fillMaxWidth().height(260.dp)) {
            val stroke = 16.dp.toPx()
            val diameter = minOf(size.width, size.height) - stroke * 2f
            val topLeft = Offset(
                x = (size.width - diameter) / 2f,
                y = (size.height - diameter) / 2f,
            )
            val arcSize = Size(diameter, diameter)
            val centre = Offset(size.width / 2f, size.height / 2f)

            // Soft inner glow, so the centre reads as lit rather than hollow.
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(tone.copy(alpha = 0.16f), Color.Transparent),
                    center = centre,
                    radius = diameter / 2f,
                ),
                radius = diameter / 2f,
                center = centre,
            )

            // Track.
            drawArc(
                color = tone.copy(alpha = 0.16f),
                startAngle = 135f,
                sweepAngle = 270f,
                useCenter = false,
                topLeft = topLeft,
                size = arcSize,
                style = Stroke(width = stroke, cap = StrokeCap.Round),
            )
            // Value.
            drawArc(
                color = tone,
                startAngle = 135f,
                sweepAngle = 270f * fraction.coerceIn(0f, 1f),
                useCenter = false,
                topLeft = topLeft,
                size = arcSize,
                style = Stroke(width = stroke, cap = StrokeCap.Round),
            )
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                text = headline,
                color = KatydidColors.TextPrimary,
                fontFamily = SpaceGrotesk,
                fontWeight = FontWeight.Bold,
                fontSize = 30.sp,
                maxLines = 1,
            )
            Spacer(modifier = Modifier.height(5.dp))
            Text(
                text = reading,
                color = KatydidColors.TextDimmer,
                fontFamily = Inter,
                fontWeight = FontWeight.Normal,
                fontSize = 12.5.sp,
                maxLines = 1,
            )
        }
    }
}

// ---------------------------------------------------------------------------
// Map: honest counts and the legend
// ---------------------------------------------------------------------------

/**
 * One per-kind count chip.
 *
 * A zero is **dimmed, never hidden**. "0 cameras" and no camera chip at all
 * say different things: the first means this app looked and found none mapped
 * here, the second would let the user assume the category was never checked.
 */
@Composable
fun CountChip(
    label: String,
    dotColor: Color,
    zero: Boolean,
    modifier: Modifier = Modifier,
) {
    val alpha = if (zero) 0.38f else 1f
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier
            .clip(RoundedCornerShape(50))
            .background(
                if (zero) KatydidColors.CardSurface else dotColor.copy(alpha = 0.14f),
            )
            .border(
                1.dp,
                if (zero) KatydidColors.CardBorder else dotColor.copy(alpha = 0.45f),
                RoundedCornerShape(50),
            )
            .padding(horizontal = 10.dp, vertical = 5.dp),
    ) {
        Box(
            modifier = Modifier
                .size(7.dp)
                .clip(CircleShape)
                .background(dotColor.copy(alpha = alpha)),
        )
        Spacer(modifier = Modifier.width(6.dp))
        Text(
            text = label,
            color = if (zero) KatydidColors.TextDimmer else dotColor,
            fontFamily = SpaceGrotesk,
            fontWeight = FontWeight.SemiBold,
            fontSize = 11.sp,
            maxLines = 1,
        )
    }
}

/** One dot-and-name pair in the map legend. */
@Composable
fun LegendEntry(
    label: String,
    color: Color,
    modifier: Modifier = Modifier,
) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = modifier) {
        Box(
            modifier = Modifier
                .size(7.dp)
                .clip(CircleShape)
                .background(color),
        )
        Spacer(modifier = Modifier.width(5.dp))
        Text(
            text = label,
            color = KatydidColors.TextMuted,
            fontFamily = Inter,
            fontWeight = FontWeight.Normal,
            fontSize = 11.sp,
            maxLines = 1,
        )
    }
}
