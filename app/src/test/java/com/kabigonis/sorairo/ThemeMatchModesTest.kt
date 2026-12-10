package com.kabigonis.sorairo

import com.kabigonis.sorairo.palette.PaletteMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ThemeMatchModesTest {

    @Test
    fun pickerShowsAll23ModesExactlyOnce() {
        val shown = ThemeMatchModes.groups.flatMap { it.modes }
        assertEquals(23, shown.size)
        assertEquals("a mode is listed twice", shown.size, shown.toSet().size)
        assertEquals(PaletteMode.values().toSet(), shown.toSet())
    }

    @Test
    fun groupsAndOrderFollowTheHandoff() {
        assertEquals(
            listOf("styles", "color schemes", "moods", "practical"),
            ThemeMatchModes.groups.map { it.title }
        )
        val keys = ThemeMatchModes.groups.map { group -> group.modes.map { it.key } }
        assertEquals(
            listOf("normal", "monochromatic", "analogous", "pastel", "material", "colorful", "muted", "bright"),
            keys[0]
        )
        assertEquals(listOf("complementary", "triadic", "split-complementary", "tetradic"), keys[1])
        assertEquals(
            listOf("fire", "ocean", "forest", "earthtone", "neon", "sunset", "vaporwave", "midnight", "aurora"),
            keys[2]
        )
        assertEquals(listOf("high-contrast", "duotone"), keys[3])
    }

    @Test
    fun theOldAutoIsNowNormal() {
        assertEquals(PaletteMode.NORMAL, ThemeMatchModes.DEFAULT)
        assertTrue(ThemeMatchModes.groups.first().modes.first() == PaletteMode.NORMAL)
    }
}
