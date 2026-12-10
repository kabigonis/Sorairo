package com.kabigonis.sorairo

import com.kabigonis.sorairo.palette.AetherColor
import com.kabigonis.sorairo.palette.PaletteEngine
import com.kabigonis.sorairo.palette.PaletteException
import com.kabigonis.sorairo.palette.PaletteMode
import com.kabigonis.sorairo.palette.PaletteTheme
import com.kabigonis.sorairo.palette.SyntheticImages
import com.kabigonis.sorairo.palette.argb
import com.kabigonis.sorairo.palette.hueDistance
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class MatchGeneratorTest {

    private val lineRegex = Regex("""^\s*([A-Za-z0-9_]+)\s*=\s*"([^"]*)"""", RegexOption.MULTILINE)
    private fun parse(toml: String): Map<String, String> =
        lineRegex.findAll(toml).associate { it.groupValues[1] to it.groupValues[2] }

    @Test
    fun redOrangeWallpaperGetsNoInventedBlueOrCyan() {
        val blue = 266.7
        val cyan = 194.8
        val roles = listOf("red", "green", "yellow", "blue", "magenta", "cyan")
        for (light in listOf(false, true)) {
            val result = MatchGenerator.generate(SyntheticImages.redOrange(), PaletteMode.NORMAL, light)
            val t = parse(result.toml)
            for (key in listOf("accent", "sorairo_accent") + roles + roles.map { "bright_$it" }) {
                val value = t.getValue(key)
                val lch = AetherColor.hexToOklch(value)
                if (lch.c < 0.02) continue // a near-gray has no meaningful hue
                val d = minOf(hueDistance(lch.h, blue), hueDistance(lch.h, cyan))
                assertTrue("light=$light $key = $value is $d degrees from blue/cyan", d > 60.0)
            }
        }
    }

    @Test
    fun everyModeBuildsAThemeTheTabCanPreviewAndSave() {
        for (mode in PaletteMode.values()) {
            for (light in listOf(false, true)) {
                val result = MatchGenerator.generate(SyntheticImages.multiHue(), mode, light)
                assertEquals(mode, result.mode)
                assertEquals(light, result.light)
                assertNotNull("${mode.key} light=$light does not parse", OmarchyThemes.fromColorsToml("preview", result.toml))
            }
        }
    }

    @Test
    fun aWallpaperWithTooFewColorsIsRejectedWithAPaletteException() {
        try {
            MatchGenerator.generate(IntArray(1000) { argb(128, 128, 128) }, PaletteMode.NORMAL, false)
            fail("a flat wallpaper must be rejected")
        } catch (expected: PaletteException) {
        }
        try {
            MatchGenerator.generate(IntArray(1000) { argb(10, 20, 30, 0x00) }, PaletteMode.NORMAL, false)
            fail("a fully transparent wallpaper must be rejected")
        } catch (expected: PaletteException) {
        }
    }

    /** A match saved by the old generator (before the engine switch), frozen as text. It must still parse and have the same keys. */
    @Test
    fun aMatchSavedBeforeTheSwitchStillLoads() {
        val old = """
            mode = "dark"
            accent = "#86d7ae"
            sorairo_accent = "#86d7ae"
            selection = "#172c21"
            muted = "#606564"
            background = "#101413"
            foreground = "#d6dbda"
            bright_foreground = "#d6dbda"
            dark_foreground = "#606564"
            red = "#f8b6b3"
            bright_red = "#ffcfcc"
            green = "#95deb9"
            bright_green = "#aef5d0"
            yellow = "#ebdcac"
            bright_yellow = "#fff1c4"
            blue = "#99bfeb"
            bright_blue = "#b3d6ff"
            magenta = "#e0b3d9"
            bright_magenta = "#f5ccf0"
            cyan = "#8ddfe1"
            bright_cyan = "#a6f6f8"
        """.trimIndent() + "\n"
        val p = OmarchyThemes.fromColorsToml("match_old_pastel", old)
        assertNotNull(p)
        assertEquals("#101413", p!!.bg)
        assertEquals("#86d7ae", p.accent)
        assertEquals(false, p.isLight)
        assertEquals(16, p.ansiColors.size)

        val colors = PaletteEngine.fromPixels(SyntheticImages.multiHue(), false)
        val newKeys = lineRegex.findAll(PaletteTheme.toColorsToml(colors, false)).map { it.groupValues[1] }.toList()
        val oldKeys = lineRegex.findAll(old).map { it.groupValues[1] }.toList()
        assertEquals("the engine's themes use the same keys as saved ones", oldKeys, newKeys)
    }
}
