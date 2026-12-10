package com.kabigonis.sorairo

import com.kabigonis.sorairo.palette.PaletteMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Saved matches are found again by id. Themes saved before the engine switch used the old style's key,
 * so the five styles that exist in both worlds must give exactly the same ids: re-applying then replaces
 * the saved theme instead of adding a second one.
 */
class GeneratedThemeIdTest {

    private val safeId = Regex("^[a-z0-9._-]{1,80}$")

    @Test
    fun theFiveOldStylesKeepTheirIds() {
        val pairs = listOf(
            ThemeMatch.Style.PASTEL to PaletteMode.PASTEL,
            ThemeMatch.Style.MUTED to PaletteMode.MUTED,
            ThemeMatch.Style.BRIGHT to PaletteMode.BRIGHT,
            ThemeMatch.Style.COLORFUL to PaletteMode.COLORFUL,
            ThemeMatch.Style.MATERIAL to PaletteMode.MATERIAL
        )
        for ((style, mode) in pairs) {
            for (light in listOf(false, true)) {
                assertEquals(
                    "$style light=$light",
                    GeneratedThemes.idFor("wall-1", style, light),
                    GeneratedThemes.idFor("wall-1", mode, light)
                )
            }
        }
    }

    @Test
    fun idsAreFrozenToTheFormatAlreadySavedOnDevices() {
        // Literal values: these ids already exist in users' generated-themes folders. Do not change them.
        assertEquals("match_wall-1_pastel", GeneratedThemes.idFor("wall-1", PaletteMode.PASTEL, false))
        assertEquals("match_wall-1_pastel_light", GeneratedThemes.idFor("wall-1", PaletteMode.PASTEL, true))
        assertEquals("match_wall-1_material", GeneratedThemes.idFor("wall-1", ThemeMatch.Style.MATERIAL, false))
        assertEquals("match_my-wall-paper.jpg_muted", GeneratedThemes.idFor("My Wall/Paper.JPG", PaletteMode.MUTED, false))
    }

    @Test
    fun newModesGetTheirOwnKeys() {
        assertEquals("match_wall-1_normal", GeneratedThemes.idFor("wall-1", PaletteMode.NORMAL, false))
        assertEquals("match_wall-1_split-complementary_light", GeneratedThemes.idFor("wall-1", PaletteMode.SPLIT_COMPLEMENTARY, true))
        assertEquals("match_wall-1_high-contrast", GeneratedThemes.idFor("wall-1", PaletteMode.HIGH_CONTRAST, false))
    }

    @Test
    fun everyModeGivesASafeAndDistinctIdEvenForAHugeWallpaperId() {
        val huge = "A".repeat(200) + "/ weird name.png"
        val ids = PaletteMode.values().flatMap { mode ->
            listOf(false, true).map { light -> GeneratedThemes.idFor(huge, mode, light) }
        }
        assertEquals(46, ids.toSet().size)
        for (id in ids) assertTrue("'$id' (${id.length} chars)", safeId.matches(id))
    }
}
