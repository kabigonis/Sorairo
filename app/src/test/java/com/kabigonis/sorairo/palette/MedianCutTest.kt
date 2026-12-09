package com.kabigonis.sorairo.palette

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/** Ports of Aether's dominant_test.go and the chroma-boost tests from extraction_test.go. */
class MedianCutTest {

    // ---- dominant_test.go

    @Test
    fun dominantColorWeightsTwoColors() {
        val pixels = List(750) { Rgb(255.0, 0.0, 0.0) } + List(250) { Rgb(0.0, 0.0, 255.0) }
        val got = MedianCut.dominantColorWeights(pixels, 6)

        assertEquals(100, got.sumOf { it.weight })
        // The most covering color is red, with 75% of the pixels.
        val rgb = AetherColor.hexToRgb(got[0].hex)
        assertTrue("first color should be red, got ${got[0].hex}", rgb.r > 200 && rgb.b < 60)
        assertEquals(75, got[0].weight)
    }

    @Test
    fun dominantColorWeightsRespectsLimitAndSumsTo100() {
        val pixels = ArrayList<Rgb>()
        for (i in 0 until 16) {
            repeat(100) { pixels.add(Rgb((i * 16).toDouble(), (255 - i * 16).toDouble(), (i * 8).toDouble())) }
        }
        val got = MedianCut.dominantColorWeights(pixels, 6)
        assertTrue("at most 6 colors, got ${got.size}", got.size <= 6)
        assertEquals(100, got.sumOf { it.weight })
        // Sorted by weight, most covering first.
        for (i in 1 until got.size) assertTrue(got[i].weight <= got[i - 1].weight)
    }

    @Test
    fun dominantColorWeightsRejectsBadInput() {
        try {
            MedianCut.dominantColorWeights(emptyList(), 6)
            fail("empty input must throw")
        } catch (expected: PaletteException) {
        }
        try {
            MedianCut.dominantColorWeights(List(10) { Rgb(1.0, 2.0, 3.0) }, 0)
            fail("max < 1 must throw")
        } catch (expected: PaletteException) {
        }
    }

    // ---- median cut itself

    @Test
    fun medianCutOfFewColorsDeduplicates() {
        val labs = listOf(
            AetherColor.hexToOklab("#ff0000"),
            AetherColor.hexToOklab("#ff0000"),
            AetherColor.hexToOklab("#0000ff")
        )
        val entries = MedianCut.medianCut(labs, 8)
        assertEquals(2, entries.size)
    }

    @Test
    fun medianCutEntriesCountEveryPixelOnce() {
        val pixels = SyntheticImages.toRgb(SyntheticImages.multiHue(1000))
        val labs = pixels.map { AetherColor.rgbToOklab(it) }
        val entries = MedianCut.medianCut(labs, 12)
        assertEquals(12, entries.size)
        assertEquals(labs.size, entries.sumOf { it.count })
    }

    @Test
    fun extractDominantColorsNeedsEnoughPixelsAndSortsByCount() {
        try {
            MedianCut.extractDominantColorsFromPixels(List(99) { Rgb(10.0, 20.0, 30.0) }, 48)
            fail("fewer than 100 pixels must throw")
        } catch (expected: PaletteException) {
        }
        val dom = MedianCut.extractDominantColorsFromPixels(SyntheticImages.toRgb(SyntheticImages.multiHue()), 48)
        assertEquals(dom.hex.size, dom.counts.size)
        for (i in 1 until dom.counts.size) assertTrue(dom.counts[i] <= dom.counts[i - 1])
        assertTrue(dom.hex.all { it == it.uppercase() && it.startsWith("#") && it.length == 7 })
    }

    // ---- extraction_test.go: chroma boost

    private fun copiesOf(chroma: Double): Int =
        MedianCut.boostChromaticPixels(listOf(Oklab(0.5, chroma, 0.0))).size

    @Test
    fun boostGivesMoreCopiesToMoreVividPixels() {
        val k = PaletteConstants
        assertEquals("achromatic", 1, copiesOf(0.0))
        assertEquals("at the threshold", 1, copiesOf(k.CHROMA_BOOST_THRESHOLD))
        assertEquals("just above the threshold", 2, copiesOf(k.CHROMA_BOOST_THRESHOLD + 0.001))
        assertEquals("very vivid", 1 + k.CHROMA_BOOST_MAX_EXTRA, copiesOf(k.CHROMA_BOOST_THRESHOLD + k.CHROMA_BOOST_RAMP_CHROMA))
        assertEquals("capped", 1 + k.CHROMA_BOOST_MAX_EXTRA, copiesOf(k.CHROMA_BOOST_THRESHOLD + 2 * k.CHROMA_BOOST_RAMP_CHROMA))

        var previous = 0
        var chroma = 0.0
        while (chroma <= 0.3) {
            val copies = copiesOf(chroma)
            assertTrue("copies must not shrink as chroma grows (chroma $chroma)", copies >= previous)
            previous = copies
            chroma += 0.01
        }
        assertNotEquals(copiesOf(0.0), copiesOf(0.3))
    }
}
