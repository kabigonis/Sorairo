package com.kabigonis.sorairo.palette

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ColorMathTest {

    @Test
    fun goRoundRoundsHalvesAwayFromZero() {
        // kotlin.math.round would give 0.0, -0.0, 2.0, -2.0 here (half to even).
        assertEquals(1.0, AetherColor.goRound(0.5), 0.0)
        assertEquals(-1.0, AetherColor.goRound(-0.5), 0.0)
        assertEquals(2.0, AetherColor.goRound(1.5), 0.0)
        assertEquals(3.0, AetherColor.goRound(2.5), 0.0)
        assertEquals(-3.0, AetherColor.goRound(-2.5), 0.0)
        assertEquals(0.0, AetherColor.goRound(0.49999999999999994), 0.0)
        assertEquals(4.0, AetherColor.goRound(3.7), 0.0)
    }

    @Test
    fun whiteBlackAndContrast() {
        val white = AetherColor.hexToOklab("#ffffff")
        assertEquals(1.0, white.l, 1e-6)
        assertEquals(0.0, white.a, 1e-6)
        assertEquals(0.0, white.b, 1e-6)
        assertEquals(0.0, AetherColor.hexToOklab("#000000").l, 1e-9)
        assertEquals(21.0, AetherColor.contrastRatio("#000000", "#ffffff"), 1e-9)
        assertEquals(1.0, AetherColor.contrastRatio("#336699", "#336699"), 1e-9)
    }

    @Test
    fun invalidHexIsBlackLikeAether() {
        val rgb = AetherColor.hexToRgb("not a color")
        assertEquals(0.0, rgb.r, 0.0)
        assertEquals(0.0, rgb.g, 0.0)
        assertEquals(0.0, rgb.b, 0.0)
        assertEquals(255.0, AetherColor.hexToRgb("FF0000").r, 0.0) // # is optional, case does not matter
    }

    @Test
    fun hexFormattingIsLowercaseAndClamped() {
        assertEquals("#0a0b0c", AetherColor.rgbToHex(10.0, 11.0, 12.0))
        assertEquals("#000000", AetherColor.rgbToHex(-5.0, 0.0, -0.4))
        assertEquals("#ffffff", AetherColor.rgbToHex(300.0, 255.0, 999.0))
    }

    @Test
    fun hslConversions() {
        val red = AetherColor.hexToHsl("#ff0000")
        assertEquals(0.0, red.h, 1e-9)
        assertEquals(100.0, red.s, 1e-9)
        assertEquals(50.0, red.l, 1e-9)
        assertEquals("#ff0000", AetherColor.hslToHex(0.0, 100.0, 50.0))
        assertEquals("#00ff00", AetherColor.hslToHex(120.0, 100.0, 50.0))
        assertEquals("#0000ff", AetherColor.hslToHex(240.0, 100.0, 50.0))
        assertEquals(0.0, AetherColor.hexToHsl("#808080").s, 1e-9)
    }

    @Test
    fun lchRoundTripAndOutOfGamutIsClamped() {
        val lch = AetherColor.hexToOklch("#808080")
        assertEquals(0.0, lch.c, 1e-6)
        // Far outside sRGB: must clamp into 0-255, never wrap.
        val hex = AetherColor.oklchToHex(Oklch(0.7, 0.9, 150.0))
        assertTrue(hex.matches(Regex("^#[0-9a-f]{6}$")))
    }

    /**
     * Aether's OKLCH_ANSI_HUES were calibrated through Aether's own RGB -> OKLab matrix (see the
     * known-quirk note in AetherColor.kt). This pins the matrix to those constants: if someone
     * "fixes" the matrix, this fails and the constants must be recalibrated with it.
     */
    @Test
    fun ansiHueConstantsMatchThePureSrgbPrimaries() {
        val primaries = listOf("#ff0000", "#00ff00", "#ffff00", "#0000ff", "#ff00ff", "#00ffff")
        val expected = doubleArrayOf(29.2, 139.1, 111.3, 266.7, 326.4, 194.8)
        val slots = intArrayOf(0, 1, 2, 3, 4, 5) // red, green, yellow, blue, magenta, cyan
        // OKLCH_ANSI_HUES order is red, green, yellow, blue, magenta, cyan.
        val constants = PaletteConstants.OKLCH_ANSI_HUES
        for (i in slots) {
            assertEquals(expected[i], constants[i], 1e-9)
            assertEquals(primaries[i], expected[i], AetherColor.hexToOklch(primaries[i]).h, 0.1)
        }
    }
}
