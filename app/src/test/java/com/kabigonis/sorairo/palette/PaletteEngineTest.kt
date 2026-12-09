package com.kabigonis.sorairo.palette

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/**
 * Engine tests: ports of Aether's extractor_test.go and extraction_test.go, plus synthetic-image
 * tests for the "no invented hues" behaviour. The synthetic images are fully deterministic
 * (see SyntheticImages).
 */
class PaletteEngineTest {

    // OKLCH hues of the pure sRGB primaries (Aether's OKLCH_ANSI_HUES).
    private val blue = 266.7
    private val cyan = 194.8
    private val green = 139.1

    private val hexPattern = Regex("^#[0-9a-f]{6}$")

    private fun accents(palette: List<String>): List<String> = (1..6).map { palette[it] }

    private fun minDistanceToAny(hex: List<String>, hues: List<Double>): Double =
        hex.minOf { c -> hues.minOf { hueDistance(hueOf(c), it) } }

    private fun minAccentContrast(palette: List<String>): Double =
        accents(palette).minOf { AetherColor.contrastRatio(palette[0], it) }

    // ---------------------------------------------------------------- no invented hues

    @Test
    fun redOrangeImageProducesNoBlueCyanOrGreenAccents() {
        for (light in listOf(false, true)) {
            val palette = PaletteEngine.fromPixels(SyntheticImages.redOrange(), light)
            val distance = minDistanceToAny(accents(palette), listOf(blue, cyan, green))
            assertTrue(
                "light=$light: an accent is only $distance degrees from blue/cyan/green: ${accents(palette)}",
                distance > 35.0
            )
        }
    }

    @Test
    fun multiHueImageKeepsItsDistinctHues() {
        for (light in listOf(false, true)) {
            val palette = PaletteEngine.fromPixels(SyntheticImages.multiHue(), light)
            val hues = accents(palette).map { hueOf(it) }
            val families = hues.map { (it / 60).toInt() }.toSet().size
            assertTrue("light=$light: only $families hue families in $hues", families >= 4)
            assertTrue("light=$light: no blue accent in $hues", hues.any { hueDistance(it, blue) < 30 })
            assertTrue("light=$light: no green accent in $hues", hues.any { hueDistance(it, green) < 30 })
        }
    }

    @Test
    fun grayscaleImageStaysNeutral() {
        for (light in listOf(false, true)) {
            val palette = PaletteEngine.fromPixels(SyntheticImages.gray(), light)
            for ((slot, hex) in palette.withIndex()) {
                val chroma = AetherColor.hexToOklch(hex).c
                if (slot == 8) {
                    // The comment color is deliberately generated with a faint 0.01 chroma.
                    assertTrue("slot 8 chroma $chroma", chroma < 0.02)
                } else {
                    assertTrue("light=$light slot $slot ($hex) chroma $chroma", chroma < 0.001)
                }
            }
        }
    }

    @Test
    fun everyAccentMeetsContrastAgainstTheBackground() {
        val images = mapOf(
            "redOrange" to SyntheticImages.redOrange(),
            "multiHue" to SyntheticImages.multiHue(),
            "gray" to SyntheticImages.gray(),
            "warmWithCoolSpeck" to SyntheticImages.warmWithCoolSpeck()
        )
        for ((name, pixels) in images) {
            for (light in listOf(false, true)) {
                val palette = PaletteEngine.fromPixels(pixels, light)
                val worst = minAccentContrast(palette)
                assertTrue("$name light=$light: worst accent contrast $worst", worst >= 4.5)
            }
        }
    }

    /**
     * The chromatic path itself (not the monochrome one): a warm image with a tiny blue speck. Without
     * normalizeChromaticAccents the speck's blue would be picked as an accent; with it, that slot is
     * folded into the wallpaper's own warm hues.
     */
    @Test
    fun chromaticPathFoldsAMinorityHueIntoTheImagesOwnFamily() {
        val pixels = SyntheticImages.warmWithCoolSpeck()
        val dominant = MedianCut.extractDominantColorsFromPixels(SyntheticImages.toRgb(pixels), 48)
        val weights = PaletteEngine.normalizeCounts(dominant.counts)
        assertFalse("this scene must not be classified monochrome", PaletteAnalysis.isMonochromeWeighted(dominant.hex, weights))

        for (light in listOf(false, true)) {
            val raw = PaletteChromatic.extractChromaticHues(dominant.hex, weights, light)
            val rawHues = (1..6).map { hueOf(raw[it]) }
            assertTrue("before normalization the speck's blue is picked: $rawHues", rawHues.any { hueDistance(it, blue) < 30 })

            val palette = PaletteEngine.fromPixels(pixels, light)
            val distance = minDistanceToAny(accents(palette), listOf(blue, cyan))
            assertTrue("light=$light: accents still near blue/cyan ($distance): ${accents(palette)}", distance > 35.0)
        }
    }

    // ---------------------------------------------------------------- output shape and modes

    @Test
    fun modeListIsExactlyAethers23() {
        val expected = listOf(
            "normal", "monochromatic", "analogous", "pastel", "material", "colorful", "muted", "bright",
            "complementary", "triadic", "split-complementary", "tetradic", "fire", "ocean", "forest",
            "earthtone", "neon", "sunset", "vaporwave", "midnight", "aurora", "high-contrast", "duotone"
        )
        assertEquals(23, PaletteMode.values().size)
        assertEquals(expected, PaletteMode.values().map { it.key })
        for (mode in PaletteMode.values()) assertEquals(mode, PaletteMode.fromKey(mode.key))
        assertNull(PaletteMode.fromKey("not-a-mode"))
        assertNull(PaletteMode.fromKey("NORMAL"))
    }

    @Test
    fun everyModeGivesSixteenValidColorsWithReadableAccents() {
        val pixels = SyntheticImages.multiHue()
        for (mode in PaletteMode.values()) {
            for (light in listOf(false, true)) {
                val palette = PaletteEngine.fromPixels(pixels, light, mode)
                assertEquals("${mode.key} light=$light", 16, palette.size)
                for ((slot, hex) in palette.withIndex()) {
                    assertTrue("${mode.key} light=$light slot $slot: '$hex'", hexPattern.matches(hex))
                }
                val worst = minAccentContrast(palette)
                assertTrue("${mode.key} light=$light: worst accent contrast $worst", worst >= 4.5)
            }
        }
    }

    @Test
    fun sameInputGivesTheSamePalette() {
        for (mode in listOf(PaletteMode.NORMAL, PaletteMode.MONOCHROMATIC, PaletteMode.NEON)) {
            val a = PaletteEngine.fromPixels(SyntheticImages.multiHue(), false, mode)
            val b = PaletteEngine.fromPixels(SyntheticImages.multiHue(), false, mode)
            assertEquals(mode.key, a, b)
        }
    }

    @Test
    fun transparentPixelsDoNotChangeTheResult() {
        val opaque = SyntheticImages.redOrange()
        val withGhosts = opaque + IntArray(opaque.size) { argb(0, 0, 255, 0x00) }
        assertEquals(PaletteEngine.fromPixels(opaque, false), PaletteEngine.fromPixels(withGhosts, false))
    }

    // ---------------------------------------------------------------- extractor_test.go

    @Test
    fun rejectsBadInput() {
        try {
            PaletteEngine.fromPixels(IntArray(0), false)
            fail("empty input must throw")
        } catch (expected: PaletteException) {
        }
        try {
            PaletteEngine.fromPixels(IntArray(99) { argb(10, 20, 30) }, false)
            fail("fewer than 100 pixels must throw")
        } catch (expected: PaletteException) {
        }
        try {
            // Enough pixels but one flat color: median cut finds a single color, fewer than 8.
            PaletteEngine.fromPixels(IntArray(1000) { argb(128, 128, 128) }, false)
            fail("a flat image must throw")
        } catch (expected: PaletteException) {
        }
        assertNull(PaletteEngine.fromPixelsOrNull(IntArray(0), false))
        assertNotNull(PaletteEngine.fromPixelsOrNull(SyntheticImages.multiHue(), false))
    }

    // ---------------------------------------------------------------- extraction_test.go

    @Test
    fun normalizeCountsGivesSharesOrNull() {
        assertEquals(listOf(0.25, 0.75), PaletteEngine.normalizeCounts(listOf(1, 3)))
        assertNull(PaletteEngine.normalizeCounts(emptyList()))
        assertNull(PaletteEngine.normalizeCounts(listOf(0, 0)))
    }

    @Test
    fun findBackgroundColorWithoutWeightsPicksTheExtremeLightness() {
        val colors = listOf("#202020", "#000000", "#808080")
        assertEquals(1, PaletteAnalysis.findBackgroundColor(colors, null, false).second)
        assertEquals(2, PaletteAnalysis.findBackgroundColor(colors, null, true).second)
    }

    @Test
    fun findBackgroundColorLetsCoverageBreakNearTies() {
        val colors = listOf("#050505", "#10243a")
        assertEquals(0, PaletteAnalysis.findBackgroundColor(colors, null, false).second)
        val weights = PaletteEngine.normalizeCounts(listOf(2, 98))
        assertEquals(1, PaletteAnalysis.findBackgroundColor(colors, weights, false).second)
    }

    @Test
    fun coverageNeverFlipsDarkToLight() {
        val colors = listOf("#101010", "#f0f0f0")
        val weights = PaletteEngine.normalizeCounts(listOf(5, 95))
        assertEquals(0, PaletteAnalysis.findBackgroundColor(colors, weights, false).second)
    }
}
