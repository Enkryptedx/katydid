package com.katydid.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Item 5: a buzz per kind of thing, tellable apart from a pocket. */
class BuzzPatternsTest {

    @Test
    fun `there is a pattern for each thing that buzzes`() {
        assertEquals(8, BuzzPattern.entries.size)
        val labels = BuzzPattern.entries.map { it.label }
        assertTrue(labels.contains("Body camera"))
        assertTrue(labels.contains("Gun holster sensor"))
        assertTrue(labels.contains("Tracker nearby"))
        assertTrue(labels.contains("Recording glasses"))
        // Named for the only place it can come from: a Classic module is
        // unhearable by the live LE scan.
        assertTrue(labels.contains("Card skimmer (Deep scan)"))
        assertTrue(labels.contains("Several clues together"))
        assertTrue(labels.contains("Camera ahead"))
        assertTrue(labels.contains("Camera close"))
    }

    @Test
    fun `every pattern is short enough to be useful`() {
        for (pattern in BuzzPattern.entries) {
            assertTrue(
                pattern.label + " lasts " + pattern.durationMs + "ms",
                pattern.durationMs <= BuzzPatterns.LONGEST_MS,
            )
            // Long enough to feel - except the two map patterns, which are
            // whatever the map already fires. Amber is a deliberately brief
            // 60 ms tick because it repeats as you approach, and changing it
            // would change the alert itself.
            if (pattern != BuzzPattern.CAMERA_AHEAD && pattern != BuzzPattern.CAMERA_CLOSE) {
                assertTrue(pattern.label, pattern.durationMs >= 100)
            }
        }
    }

    @Test
    fun `no two patterns feel the same`() {
        // Tellable apart means a different count OR a clearly different
        // length - not merely a different strength, which a pocket hides.
        val entries = BuzzPattern.entries
        for (i in entries.indices) {
            for (j in i + 1 until entries.size) {
                val a = entries[i]
                val b = entries[j]
                val sameCount = a.pulseCount == b.pulseCount
                val closeLength = kotlin.math.abs(a.durationMs - b.durationMs) < 120
                assertTrue(
                    a.label + " feels like " + b.label,
                    !(sameCount && closeLength),
                )
            }
        }
    }

    @Test
    fun `timings and strengths line up`() {
        for (pattern in BuzzPattern.entries) {
            assertEquals(pattern.label, pattern.timings.size, pattern.amplitudes.size)
            // Waits are silent, buzzes are not.
            pattern.timings.indices.forEach { i ->
                if (i % 2 == 0) {
                    assertEquals(pattern.label, 0, pattern.amplitudes[i])
                } else {
                    assertTrue(pattern.label, pattern.amplitudes[i] > 0)
                }
            }
        }
    }

    @Test
    fun `each family gets its own buzz, and weak families get none`() {
        assertEquals(BuzzPattern.BODY_CAMERA, BuzzPatterns.forCategory(SignatureCategory.BODY_CAMERA))
        assertEquals(BuzzPattern.HOLSTER_SENSOR, BuzzPatterns.forCategory(SignatureCategory.HOLSTER_SENSOR))
        assertEquals(BuzzPattern.CARD_SKIMMER, BuzzPatterns.forCategory(SignatureCategory.CARD_SKIMMER))
        assertEquals(BuzzPattern.RECORDING_GLASSES, BuzzPatterns.forCategory(SignatureCategory.RECORDING_GLASSES))
        assertEquals(BuzzPattern.TRACKER, BuzzPatterns.forCategory(SignatureCategory.TRACKER))
        // Everything listed-but-silent has no pattern at all.
        for (quiet in listOf(
            SignatureCategory.VEHICLE_ROUTER, SignatureCategory.PUBLIC_SAFETY,
            SignatureCategory.SPEED_RADAR, SignatureCategory.PLATE_READER,
            SignatureCategory.FLEET_VIDEO, SignatureCategory.GUNSHOT_SENSOR,
            SignatureCategory.SURVEILLANCE_TRAILER, SignatureCategory.FINGERPRINT_SCANNER,
            SignatureCategory.HOME_CAMERA, SignatureCategory.DRONE_MAKER,
        )) {
            assertNull(quiet.name, BuzzPatterns.forCategory(quiet))
            assertTrue(quiet.name + " should be silent", !quiet.alerts)
        }
        assertNull(BuzzPatterns.forCategory(null))
    }

    @Test
    fun `two at once plays only the more serious`() {
        assertEquals(
            BuzzPattern.BODY_CAMERA,
            BuzzPatterns.mostSerious(listOf(BuzzPattern.TRACKER, BuzzPattern.BODY_CAMERA)),
        )
        assertEquals(
            BuzzPattern.HOLSTER_SENSOR,
            BuzzPatterns.mostSerious(listOf(BuzzPattern.SEVERAL_CLUES, BuzzPattern.HOLSTER_SENSOR)),
        )
        assertEquals(
            BuzzPattern.CARD_SKIMMER,
            BuzzPatterns.mostSerious(listOf(BuzzPattern.CAMERA_AHEAD, BuzzPattern.CARD_SKIMMER, null)),
        )
        assertNull(BuzzPatterns.mostSerious(listOf(null, null)))
        assertNull(BuzzPatterns.mostSerious(emptyList()))
    }

    @Test
    fun `a body camera outranks everything and a mapped camera outranks nothing`() {
        val ranked = BuzzPatterns.inOrder
        assertEquals(BuzzPattern.BODY_CAMERA, ranked.first())
        assertEquals(BuzzPattern.CAMERA_AHEAD, ranked.last())
        assertEquals(BuzzPattern.entries.size, ranked.size)
        // Several clues sits below the strong single things and above the quietest.
        val several = ranked.indexOf(BuzzPattern.SEVERAL_CLUES)
        assertTrue(several > ranked.indexOf(BuzzPattern.BODY_CAMERA))
        assertTrue(several < ranked.indexOf(BuzzPattern.CAMERA_AHEAD))
    }

    @Test
    fun `the two map patterns are exactly what the map really fires`() {
        // "Feel each one" must play the real thing, not an impression of it.
        assertTrue(BuzzPattern.CAMERA_AHEAD.timings.contentEquals(Tuning.AMBER_PATTERN))
        assertTrue(BuzzPattern.CAMERA_AHEAD.amplitudes.contentEquals(Tuning.AMBER_AMPLITUDES))
        assertTrue(BuzzPattern.CAMERA_CLOSE.timings.contentEquals(Tuning.RED_PATTERN))
        assertTrue(BuzzPattern.CAMERA_CLOSE.amplitudes.contentEquals(Tuning.RED_AMPLITUDES))
    }

    @Test
    fun `only what lands within two seconds plays together`() {
        val found = 1_000_000L
        // A body camera found twenty seconds ago must not speak for a skimmer
        // found now.
        assertEquals(
            BuzzPattern.CARD_SKIMMER,
            BuzzPatterns.playFor(
                justFound = BuzzPattern.CARD_SKIMMER,
                others = listOf(BuzzPattern.BODY_CAMERA to found - 20_000),
                justFoundAtMs = found,
            ),
        )
        // Both within two seconds: only the more serious plays.
        assertEquals(
            BuzzPattern.BODY_CAMERA,
            BuzzPatterns.playFor(
                justFound = BuzzPattern.CARD_SKIMMER,
                others = listOf(BuzzPattern.BODY_CAMERA to found - 1_500),
                justFoundAtMs = found,
            ),
        )
        // Exactly on the boundary still counts as together.
        assertEquals(
            BuzzPattern.BODY_CAMERA,
            BuzzPatterns.playFor(
                justFound = BuzzPattern.CARD_SKIMMER,
                others = listOf(BuzzPattern.BODY_CAMERA to found - BuzzPatterns.TOGETHER_MS),
                justFoundAtMs = found,
            ),
        )
        // Nothing else around: whatever was just found.
        assertEquals(
            BuzzPattern.TRACKER,
            BuzzPatterns.playFor(BuzzPattern.TRACKER, emptyList(), found),
        )
    }

    @Test
    fun `a skimmer heard all minute does not outrank what just arrived`() {
        // The skimmer first fired a minute ago and has been heard every
        // second since. Comparing against when it was last HEARD made it look
        // as though it had just landed, so it stole the several-clues buzz.
        val firstFired = 1_000_000L
        val now = firstFired + 60_000
        assertEquals(
            BuzzPattern.SEVERAL_CLUES,
            BuzzPatterns.playFor(
                justFound = BuzzPattern.SEVERAL_CLUES,
                others = listOf(BuzzPattern.CARD_SKIMMER to firstFired),
                justFoundAtMs = now,
            ),
        )
        // Had it genuinely just fired, it would win.
        assertEquals(
            BuzzPattern.CARD_SKIMMER,
            BuzzPatterns.playFor(
                justFound = BuzzPattern.SEVERAL_CLUES,
                others = listOf(BuzzPattern.CARD_SKIMMER to now - 500),
                justFoundAtMs = now,
            ),
        )
    }

    @Test
    fun `the Settings wording is plain and never says clear`() {
        assertEquals("Feel each one", BuzzPatterns.FEEL_TITLE)
        assertTrue(BuzzPatterns.FEEL_SUBTITLE.contains("tell them apart"))
        assertTrue(!BuzzPatterns.FEEL_TITLE.contains("clear", true))
        assertTrue(!BuzzPatterns.FEEL_SUBTITLE.contains("clear", true))
        for (pattern in BuzzPattern.entries) {
            assertTrue(pattern.label, !pattern.label.contains("clear", true))
        }
    }
}
