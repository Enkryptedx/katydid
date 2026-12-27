package com.katydid.app.design

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RadialGradientShader
import androidx.compose.ui.graphics.Shader
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import com.katydid.app.R

/**
 * Katydid's shared design foundation.
 *
 * ## Why this file exists
 *
 * Every screen built before this one picked its own hex codes inline, so
 * "the green" was four slightly different greens and a restyle meant a
 * find-and-replace across the whole app. These are the tokens; screens name
 * them and never write a literal colour.
 *
 * ## What this file is not
 *
 * Not a `MaterialTheme`. The app takes its theme from the platform
 * (`android:Theme.Material.Light.NoActionBar`), so there is no Material colour
 * scheme in composition and nothing here tries to install one — components
 * take explicit colours instead. Keep it that way: dropping a Material3
 * `TextField` or an untinted `Surface` into this app lands it on the default
 * *light* scheme and it disappears against the dark background.
 */
object KatydidColors {

    // --- Surfaces -----------------------------------------------------------

    /** The base the whole app sits on. */
    val BackgroundBase = Color(0xFF080D0B)

    /** The top of the soft radial glow. See [katydidBackground]. */
    val GlowTop = Color(0xFF0F1C16)

    /** Cards, rows, panels. */
    val CardSurface = Color(0xFF111A16)

    /** The 1dp hairline around a card. */
    val CardBorder = Color(0xFF1E2A25)

    // --- Verdict / primary --------------------------------------------------

    /** Primary, "you", and safe. */
    val Green = Color(0xFF4ADE80)

    /** Text and icons drawn *on* a filled green surface. */
    val OnGreen = Color(0xFF07100C)

    /** rgba(74, 222, 128, 0.25) — the glow behind a green element. */
    val GreenGlow = Color(0x404ADE80)

    /** Dim green, for supporting text in a green context. */
    val GreenDim = Color(0xFFCDEBD8)

    /** Caution. */
    val Amber = Color(0xFFF5B942)

    /** Lighter amber, for the sub-line inside an amber band. */
    val AmberLight = Color(0xFFF7E4B8)

    /** rgba(245, 185, 66, 0.13) — amber fill behind amber content. */
    val AmberTint = Color(0x21F5B942)

    /** Alert. */
    val Red = Color(0xFFFF5A5A)

    // --- Category -----------------------------------------------------------
    //
    // One palette shared by the Map legend and the Scan device list, so a
    // camera is the same blue wherever the user meets it.

    val CategoryPlateReader = Color(0xFFF6A74B)
    val CategoryCamera = Color(0xFF5AA9FF)
    val CategoryGunshot = Color(0xFFFF79C6)

    // --- Device type, for the Scan list -------------------------------------
    //
    // A device row now carries two independent facts, and they must not borrow
    // each other's colours:
    //
    //   WHAT it is   -> these, on the icon and the 4dp left bar
    //   WHAT STATE   -> Green/Amber/Red, on the chip and the card border
    //
    // So every hue here deliberately avoids the green/amber/red wedges. The
    // old tracker colour was CategoryPlateReader, an orange close enough to
    // Amber that a tracker row looked flagged whether or not it was; it is a
    // violet here for exactly that reason.

    val TypeCamera = Color(0xFF5AA9FF)
    val TypeTracker = Color(0xFFC084FC)
    val TypeWifi = Color(0xFF22D3EE)
    val TypePhone = Color(0xFF818CF8)
    val TypeFindMy = Color(0xFFF472B6)
    val TypeUnknown = Color(0xFF6F827A)

    // --- Proximity, as its own scale ----------------------------------------
    //
    // Distance gets a scale of its own so "Very close" can never read as a
    // threat. Deliberately a **cool, desaturated ramp from dim to bright**
    // rather than another hue: lightness is the one visual channel none of the
    // state colours use, so a bright ice-blue "Very close" cannot be confused
    // with an amber warning no matter how briefly it is glanced at.
    //
    // Far is dim because a distant thing should recede; very close is bright
    // because it is the row worth looking at first - the emphasis is about
    // attention, not alarm.

    // The bright end carries real chroma rather than near-white. #DCF0FF was
    // about 96% white, which reads fine as a 12sp word but renders as "plain
    // white" on a 15dp signal bar - the ramp was there and simply could not be
    // seen at that size. Ice blue keeps the dim-to-bright lightness ramp while
    // giving the bars something to actually be.
    //
    // Kept paler and less saturated than TypeWifi (#22D3EE) so a strong-signal
    // bar on the right of a row cannot be mistaken for a Wi-Fi type bar on the
    // left of one, and still nowhere near the green/amber/red wedges.
    val ProximityFar = Color(0xFF5A6B78)
    val ProximityNearby = Color(0xFF93BDD4)
    val ProximityVeryClose = Color(0xFFA8E9FF)

    // --- Text ---------------------------------------------------------------

    val TextPrimary = Color(0xFFE8F1EC)
    val TextMuted = Color(0xFF9FB0A8)
    val TextDimmer = Color(0xFF73857C)
    val TextFaint = Color(0xFF5C6B63)
    val NavInactive = Color(0xFF6F827A)
}

/**
 * The app background: [KatydidColors.BackgroundBase] with a soft glow toward
 * [KatydidColors.GlowTop] at the top.
 *
 * A [ShaderBrush] rather than a plain `Brush.radialGradient`, because the glow
 * has to be positioned against the *drawn size* — a fixed-pixel gradient would
 * sit in a different place on every screen height. The radius is floored at 1
 * so a zero-sized measure pass cannot hand the shader an invalid radius.
 */
val katydidBackground: Brush = object : ShaderBrush() {
    override fun createShader(size: Size): Shader = RadialGradientShader(
        center = Offset(size.width / 2f, size.height * 0.02f),
        radius = maxOf(size.maxDimension * 0.95f, 1f),
        colors = listOf(KatydidColors.GlowTop, KatydidColors.BackgroundBase),
        colorStops = listOf(0f, 1f),
    )
}

/**
 * Headings, labels, numbers, the wordmark, proximity words.
 *
 * Bundled rather than downloadable: a downloadable font arrives late and the
 * first frame renders in something else, which on a screen whose whole job is
 * to look trustworthy reads as a broken app. Weights are 500/600/700 only —
 * Space Grotesk has no 400, and asking for one resolves to the nearest, which
 * is Medium.
 */
val SpaceGrotesk = FontFamily(
    Font(R.font.space_grotesk_medium, FontWeight.Medium),
    Font(R.font.space_grotesk_semibold, FontWeight.SemiBold),
    Font(R.font.space_grotesk_bold, FontWeight.Bold),
)

/** Body text and device names. */
val Inter = FontFamily(
    Font(R.font.inter_regular, FontWeight.Normal),
    Font(R.font.inter_medium, FontWeight.Medium),
    Font(R.font.inter_semibold, FontWeight.SemiBold),
    Font(R.font.inter_bold, FontWeight.Bold),
)

/**
 * The one piece of state that colours both the status-light halo and the
 * verdict band.
 *
 * Deliberately a single enum passed to both, rather than each component
 * deciding for itself: the badge and the band sit a few dp apart, and a green
 * light above an amber band would be the app contradicting itself on screen.
 *
 * The wording is the user's, not the engine's. [WORTH_A_LOOK] is the honest
 * middle — something recurred and is worth your attention — and never claims
 * the stronger thing [ALERT] says.
 */
enum class Verdict {
    /** Nothing worth worrying about. The resting state. */
    CLEAR,

    /** A tag has recurred near you. */
    WORTH_A_LOOK,

    /** Something is following you. */
    ALERT,
    ;

    /** The halo, band fill and chip colour for this state. */
    val accent: Color
        get() = when (this) {
            CLEAR -> KatydidColors.Green
            WORTH_A_LOOK -> KatydidColors.Amber
            ALERT -> KatydidColors.Red
        }

    /** Supporting text inside a band of this colour. */
    val supportText: Color
        get() = when (this) {
            CLEAR -> KatydidColors.GreenDim
            WORTH_A_LOOK -> KatydidColors.AmberLight
            ALERT -> KatydidColors.AmberLight
        }

    /** The band's fill: the accent at low alpha, so the text stays readable. */
    val bandFill: Color
        get() = when (this) {
            CLEAR -> KatydidColors.GreenGlow.copy(alpha = 0.13f)
            WORTH_A_LOOK -> KatydidColors.AmberTint
            ALERT -> KatydidColors.Red.copy(alpha = 0.13f)
        }
}
