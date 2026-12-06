package com.kabigonis.sorairo

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ThemeMatchTest {

    private fun argb(hex: String): Int = Contrast.parse(hex)

    /** A flat list of pixels: each (color, count). */
    private fun image(vararg parts: Pair<String, Int>): IntArray =
        parts.flatMap { (hex, n) -> List(n) { argb(hex) } }.toIntArray()

    private fun colorsOf(toml: String): Map<String, Int> =
        Regex("""^\s*([a-z_]+)\s*=\s*"(#[0-9a-f]{6})"""", RegexOption.MULTILINE)
            .findAll(toml).associate { it.groupValues[1] to argb(it.groupValues[2]) }

    private val greenTown = image(
        "#0b1f14" to 600, "#12301f" to 200, "#2f8f5b" to 120, "#7fd6a1" to 60, "#000000" to 20
    )

    @Test
    fun sameImageAlwaysGivesTheSameTheme() {
        val a = ThemeMatch.generate(greenTown)
        val b = ThemeMatch.generate(greenTown)
        assertNotNull(a)
        assertEquals(a!!.toml, b!!.toml)
    }

    @Test
    fun emptyOrTransparentImageGivesNothing() {
        assertNull(ThemeMatch.generate(IntArray(0)))
        assertNull(ThemeMatch.generate(IntArray(100) { 0x00112233 }))
    }

    @Test
    fun darkThemeHasADarkBackgroundAndReadableText() {
        val colors = colorsOf(ThemeMatch.generate(greenTown, null, false)!!.toml)
        val bg = colors.getValue("background")
        assertTrue(Contrast.luminance(bg) < 0.05)
        assertTrue(Contrast.ratio(colors.getValue("foreground"), bg) >= 4.5)
        for (role in listOf("red", "green", "yellow", "blue", "magenta", "cyan")) {
            assertTrue(role, Contrast.ratio(colors.getValue(role), bg) >= 3.0)
            assertTrue("bright_$role", colors.containsKey("bright_$role"))
        }
    }

    @Test
    fun lightThemeHasALightBackground() {
        val light = image("#f2efe6" to 700, "#c9b99a" to 150, "#3b6ea8" to 100, "#a83b3b" to 50)
        val result = ThemeMatch.generate(light, null, true)!!
        assertTrue(result.light)
        assertTrue(result.toml.contains("mode = \"light\""))
        assertTrue(Contrast.luminance(colorsOf(result.toml).getValue("background")) > 0.7)
    }

    @Test
    fun accentComesFromTheImagesKeyColor() {
        val accent = colorsOf(ThemeMatch.generate(greenTown)!!.toml).getValue("sorairo_accent")
        val lab = ThemeMatch.toLab(accent)
        val hue = (Math.toDegrees(Math.atan2(lab[2], lab[1])) + 360.0) % 360.0
        assertTrue("hue $hue", hue in 110.0..190.0)
    }

    @Test
    fun grayImagesStayMutedAndSaturatedOnesGetColorful() {
        val gray = image("#202020" to 500, "#808080" to 300, "#d0d0d0" to 200)
        assertEquals(ThemeMatch.Style.MUTED, ThemeMatch.generate(gray)!!.style)
        val vivid = image("#101018" to 500, "#ff0040" to 200, "#00a0ff" to 200, "#20ff60" to 100)
        assertEquals(ThemeMatch.Style.COLORFUL, ThemeMatch.generate(vivid)!!.style)
    }

    @Test
    fun chosenStyleIsKept() {
        assertEquals(ThemeMatch.Style.PASTEL, ThemeMatch.generate(greenTown, ThemeMatch.Style.PASTEL)!!.style)
    }

    @Test
    fun lchRoundTripStaysInsideSrgb() {
        // Very high chroma at any hue must be pulled back into gamut, never wrap around.
        for (hue in 0 until 360 step 15) {
            val rgb = ThemeMatch.lchToArgb(60.0, 200.0, hue.toDouble())
            assertEquals(0xFF, (rgb ushr 24) and 0xFF)
            val lab = ThemeMatch.toLab(rgb)
            assertTrue(Math.abs(lab[0] - 60.0) < 3.0)
        }
    }

    @Test
    fun closestFindsTheIdenticalPalette() {
        val a = List(16) { argb("#102030") + it * 0x020406 }
        val b = List(16) { argb("#f0e0d0") - it * 0x020406 }
        val found = ThemeMatch.closest(a, listOf(b, a))!!
        assertEquals(1, found.first)
        assertTrue(found.second < 0.5)
    }

    @Test
    fun badgesFollowWcagThresholds() {
        assertEquals("AAA", ThemeMatch.badge(7.0))
        assertEquals("AA", ThemeMatch.badge(4.6))
        assertEquals("A", ThemeMatch.badge(3.1))
        assertEquals("low", ThemeMatch.badge(2.9))
    }
}
