package com.kabigonis.sorairo.palette

import com.kabigonis.sorairo.OmarchyThemes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class PaletteThemeTest {

    // The keys ThemeMatch.generate writes today, in its order (the contract the match tab relies on).
    private val expectedKeys = listOf(
        "mode", "accent", "sorairo_accent", "selection", "muted", "background", "foreground",
        "bright_foreground", "dark_foreground",
        "red", "bright_red", "green", "bright_green", "yellow", "bright_yellow",
        "blue", "bright_blue", "magenta", "bright_magenta", "cyan", "bright_cyan"
    )
    private val roles = listOf("red", "green", "yellow", "blue", "magenta", "cyan")
    private val hexPattern = Regex("^#[0-9a-f]{6}$")
    private val lineRegex = Regex("""^\s*([A-Za-z0-9_]+)\s*=\s*"([^"]*)"""", RegexOption.MULTILINE)

    private val blue = 266.7
    private val cyan = 194.8
    private val green = 139.1

    private fun keysOf(toml: String): List<String> = lineRegex.findAll(toml).map { it.groupValues[1] }.toList()
    private fun parse(toml: String): Map<String, String> =
        lineRegex.findAll(toml).associate { it.groupValues[1] to it.groupValues[2] }

    private fun engine(pixels: IntArray, light: Boolean, mode: PaletteMode = PaletteMode.NORMAL): List<String> =
        PaletteEngine.fromPixels(pixels, light, mode)

    /** bg + six accents + fg + dim + six brights + bright fg, with the brights equal to the accents. */
    private fun palette16(
        bg: String,
        six: List<String>,
        fg: String = "#e0e0e0",
        dim: String = "#808080",
        brightFg: String = "#f0f0f0"
    ): List<String> = listOf(bg) + six + listOf(fg, dim) + six + listOf(brightFg)

    private fun oklabL(hex: String) = AetherColor.hexToOklab(hex).l

    // ---------------------------------------------------------------- shape and mapping

    @Test
    fun writesTheSameKeysInTheSameOrderAsThemeMatch() {
        val toml = PaletteTheme.toColorsToml(engine(SyntheticImages.multiHue(), false), false)
        assertEquals(expectedKeys, keysOf(toml))
        assertEquals(21, toml.lines().count { it.isNotBlank() })
        assertTrue(toml.endsWith("\n"))
    }

    @Test
    fun modeLineFollowsTheLightFlag() {
        assertEquals("dark", parse(PaletteTheme.toColorsToml(engine(SyntheticImages.multiHue(), false), false))["mode"])
        assertEquals("light", parse(PaletteTheme.toColorsToml(engine(SyntheticImages.multiHue(), true), true))["mode"])
    }

    @Test
    fun everyEngineSlotLandsInItsKey() {
        val images = listOf(SyntheticImages.multiHue(), SyntheticImages.redOrange(), SyntheticImages.gray())
        for (pixels in images) {
            for (light in listOf(false, true)) {
                val c = engine(pixels, light)
                val t = parse(PaletteTheme.toColorsToml(c, light))
                // The round trip asked for: background and foreground are engine slots 0 and 7.
                assertEquals(c[0], t["background"])
                assertEquals(c[7], t["foreground"])
                assertEquals(c[8], t["dark_foreground"])
                assertEquals(c[8], t["muted"])
                assertEquals(c[15], t["bright_foreground"])
                for ((i, role) in roles.withIndex()) {
                    assertEquals(role, c[i + 1], t[role])
                    assertEquals("bright_$role", c[i + 9], t["bright_$role"])
                }
            }
        }
    }

    @Test
    fun sameInputGivesTheSameToml() {
        val c = engine(SyntheticImages.multiHue(), false)
        assertEquals(PaletteTheme.toColorsToml(c, false), PaletteTheme.toColorsToml(c, false))
    }

    // ---------------------------------------------------------------- parses into a Palette

    @Test
    fun everyModeParsesIntoACompletePalette() {
        for (mode in PaletteMode.values()) {
            for (light in listOf(false, true)) {
                val c = engine(SyntheticImages.multiHue(), light, mode)
                val toml = PaletteTheme.toColorsToml(c, light)
                val p = OmarchyThemes.fromColorsToml("adapter-test", toml)
                assertNotNull("${mode.key} light=$light did not parse", p)
                p!!
                for ((name, value) in listOf(
                    "bg" to p.bg, "fg" to p.fg, "dim" to p.dim, "blue" to p.blue,
                    "green" to p.green, "accent" to p.accent, "sel" to p.sel
                )) {
                    assertTrue("${mode.key} light=$light $name = '$value'", hexPattern.matches(value))
                }
                assertEquals("${mode.key} light=$light", 16, p.ansiColors.size)
                assertTrue(p.ansiColors.all { hexPattern.matches(it) })
                assertEquals("${mode.key} light=$light isLight", light, p.isLight)
                // Nothing is dropped on the way: bg and selection pass through OmarchyThemes untouched.
                assertEquals(c[0], p.bg)
                assertEquals(parse(toml)["selection"], p.sel)
            }
        }
    }

    // ---------------------------------------------------------------- no invented hues

    @Test
    fun redOrangeImageGivesNoBlueOrCyanAnywhereInTheTheme() {
        for (light in listOf(false, true)) {
            val toml = PaletteTheme.toColorsToml(engine(SyntheticImages.redOrange(), light), light)
            val t = parse(toml)
            val colorKeys = listOf("accent", "sorairo_accent") + roles + roles.map { "bright_$it" }
            for (key in colorKeys) {
                val lch = AetherColor.hexToOklch(t.getValue(key))
                if (lch.c < 0.02) continue // a near-gray has no meaningful hue
                val distance = minOf(hueDistance(lch.h, blue), hueDistance(lch.h, cyan))
                assertTrue("light=$light $key = ${t[key]} is $distance degrees from blue/cyan", distance > 60.0)
            }
            // The accent itself also stays away from green, as the engine's own accents do.
            val accentHue = hueOf(t.getValue("sorairo_accent"))
            assertTrue("light=$light accent hue $accentHue", hueDistance(accentHue, green) > 35.0)
        }
    }

    @Test
    fun accentIsAlwaysOneOfTheEngineAccents() {
        for (mode in PaletteMode.values()) {
            for (light in listOf(false, true)) {
                val c = engine(SyntheticImages.multiHue(), light, mode)
                val t = parse(PaletteTheme.toColorsToml(c, light))
                assertEquals(t["accent"], t["sorairo_accent"])
                assertTrue("${mode.key} light=$light accent ${t["accent"]}", (1..6).any { c[it] == t["accent"] })
            }
        }
    }

    // ---------------------------------------------------------------- accent choice

    @Test
    fun accentPrefersTheMostVividColorThatIsReadable() {
        // Slot 4 (#1a1aff) is the most vivid but only 2.4:1 on this background, so it must lose to the gold.
        val c = palette16("#101010", listOf("#808080", "#6fa86f", "#ffd700", "#1a1aff", "#a070a0", "#70a0a0"))
        assertTrue(AetherColor.contrastRatio(c[0], "#1a1aff") < 3.5)
        assertEquals("#ffd700", parse(PaletteTheme.toColorsToml(c, false))["sorairo_accent"])
    }

    @Test
    fun accentFallsBackToTheBestContrastWhenNothingReaches3Point5() {
        val c = palette16(
            "#808080", listOf("#7a7a7a", "#858585", "#505050", "#8a8a8a", "#757575", "#909090"),
            fg = "#ffffff", brightFg = "#ffffff"
        )
        assertEquals("#505050", parse(PaletteTheme.toColorsToml(c, false))["sorairo_accent"])
    }

    @Test
    fun grayPaletteBreaksChromaTiesByContrast() {
        val c = palette16("#101010", listOf("#c0c0c0", "#c0c0c0", "#d0d0d0", "#d0d0d0", "#a0a0a0", "#a0a0a0"))
        assertEquals("#d0d0d0", parse(PaletteTheme.toColorsToml(c, false))["sorairo_accent"])
    }

    // ---------------------------------------------------------------- selection

    @Test
    fun selectionIsLighterOnDarkThemesAndDarkerOnLightOnes() {
        for (mode in PaletteMode.values()) {
            for (light in listOf(false, true)) {
                val c = engine(SyntheticImages.multiHue(), light, mode)
                val sel = parse(PaletteTheme.toColorsToml(c, light)).getValue("selection")
                val bgL = oklabL(c[0])
                val selL = oklabL(sel)
                if (light) {
                    assertTrue("${mode.key} light: selection $sel not darker than ${c[0]}", selL < bgL)
                } else {
                    assertTrue("${mode.key} dark: selection $sel not lighter than ${c[0]}", selL > bgL)
                }
            }
        }
    }

    @Test
    fun textStaysReadableOnTheSelection() {
        for (mode in PaletteMode.values()) {
            for (light in listOf(false, true)) {
                val c = engine(SyntheticImages.multiHue(), light, mode)
                val sel = parse(PaletteTheme.toColorsToml(c, light)).getValue("selection")
                assertTrue("${mode.key} light=$light slot 7 on $sel", AetherColor.contrastRatio(c[7], sel) >= 4.5)
                assertTrue("${mode.key} light=$light slot 15 on $sel", AetherColor.contrastRatio(c[15], sel) >= 4.5)
            }
        }
    }

    @Test
    fun selectionIsTintedTowardAVividAccentAndNeutralForAGrayOne() {
        val vividSix = List(6) { "#202020" }.toMutableList().also { it[2] = "#ff3030" }
        val vivid = palette16("#101010", vividSix)
        val sel = parse(PaletteTheme.toColorsToml(vivid, false)).getValue("selection")
        val lch = AetherColor.hexToOklch(sel)
        assertTrue("chroma ${lch.c}", lch.c in 0.03..0.08)
        assertTrue("hue ${lch.h}", hueDistance(lch.h, hueOf("#ff3030")) < 20.0)

        val gray = palette16("#101010", List(6) { "#c0c0c0" })
        val graySel = parse(PaletteTheme.toColorsToml(gray, false)).getValue("selection")
        assertTrue("gray selection chroma", AetherColor.hexToOklch(graySel).c < 0.005)
    }

    @Test
    fun selectionFallsBackToTheBackgroundWhenNoNudgeKeepsTextReadable() {
        // Text colors barely differ from the background, so any nudge would hurt readability.
        val c = palette16(
            "#808080", listOf("#000000", "#101010", "#202020", "#303030", "#404040", "#505050"),
            fg = "#8a8a8a", brightFg = "#8a8a8a"
        )
        assertEquals("#808080", parse(PaletteTheme.toColorsToml(c, false))["selection"])
    }

    // ---------------------------------------------------------------- bad input

    private fun assertRejected(colors: List<String>, mentions: String) {
        try {
            PaletteTheme.toColorsToml(colors, false)
            fail("should have been rejected: mentions '$mentions'")
        } catch (e: PaletteException) {
            assertTrue("message '${e.message}' should mention '$mentions'", e.message!!.contains(mentions))
        }
        assertNull(PaletteTheme.toColorsTomlOrNull(colors, false))
    }

    @Test
    fun rejectsTheWrongNumberOfColors() {
        val good = engine(SyntheticImages.multiHue(), false)
        assertRejected(emptyList(), "got 0")
        assertRejected(good.take(15), "got 15")
        assertRejected(good + "#ffffff", "got 17")
    }

    @Test
    fun rejectsMalformedHexAndNamesTheIndex() {
        val good = engine(SyntheticImages.multiHue(), false)
        val bad = listOf("red", "#12345", "#gg0000", "123456", "#1234567", " #112233", "", "#11 223", "#１２３４５６")
        for (value in bad) {
            val colors = good.toMutableList().also { it[5] = value }
            assertRejected(colors, "color 5")
        }
        // A huge garbage string must not blow up the message.
        val huge = good.toMutableList().also { it[0] = "x".repeat(100_000) }
        try {
            PaletteTheme.toColorsToml(huge, false)
            fail("should have been rejected")
        } catch (e: PaletteException) {
            assertTrue(e.message!!.length < 200)
        }
    }

    @Test
    fun acceptsUppercaseHexAndWritesLowercase() {
        val good = engine(SyntheticImages.multiHue(), false)
        val shouting = good.map { it.uppercase() }
        assertEquals(PaletteTheme.toColorsToml(good, false), PaletteTheme.toColorsToml(shouting, false))
    }
}
