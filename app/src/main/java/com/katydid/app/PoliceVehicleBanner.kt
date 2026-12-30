package com.katydid.app

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.saveable.Saver
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.material3.Text
import com.katydid.app.design.Inter
import com.katydid.app.design.KatydidColors

/**
 * Saves the episode across a rebuild of the screen.
 *
 * Three nullable instants, stored as longs with -1 for absent. Without this
 * the memory went back to empty whenever the activity was recreated, and the
 * same parked vehicle could buzz a second time.
 */
val PoliceVehicleMemorySaver: Saver<PoliceVehicleClues.Memory, List<Long>> = Saver(
    save = { memory ->
        listOf(
            memory.lastValidMs ?: -1L,
            memory.buzzedAtMs ?: -1L,
            memory.lastWeakBuzzMs ?: -1L,
        )
    },
    restore = { saved ->
        PoliceVehicleClues.Memory(
            lastValidMs = saved.getOrNull(0)?.takeIf { it >= 0L },
            buzzedAtMs = saved.getOrNull(1)?.takeIf { it >= 0L },
            lastWeakBuzzMs = saved.getOrNull(2)?.takeIf { it >= 0L },
        )
    },
)

/**
 * The banner for several clues together: one headline, the clues that were
 * heard, and what else it could be. Never alarming on its own - the whole
 * point is that each clue alone means little.
 */
@Composable
fun PoliceVehicleBanner(verdict: PoliceVehicleClues.Verdict, modifier: Modifier = Modifier) {
    if (!verdict.show) return
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(KatydidColors.CardSurface)
            .padding(horizontal = 12.dp, vertical = 10.dp),
    ) {
        Text(
            text = verdict.headline,
            color = KatydidColors.TextPrimary,
            fontFamily = Inter,
            fontWeight = FontWeight.SemiBold,
            fontSize = 13.5.sp,
        )
        for (clue in verdict.clues) {
            Text(
                text = "\u2022 " + clue,
                color = KatydidColors.TextFaint,
                fontFamily = Inter,
                fontSize = 11.5.sp,
                lineHeight = 16.sp,
                modifier = Modifier.padding(top = 2.dp),
            )
        }
        Text(
            text = verdict.alsoCouldBe,
            color = KatydidColors.TextFaint,
            fontFamily = Inter,
            fontSize = 11.5.sp,
            lineHeight = 16.sp,
            modifier = Modifier.padding(top = 6.dp),
        )
    }
}
