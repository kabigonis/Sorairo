package com.kabigonis.sorairo

import com.kabigonis.sorairo.palette.PaletteEngine
import com.kabigonis.sorairo.palette.PaletteMode
import com.kabigonis.sorairo.palette.PaletteTheme

// Pure (no Android) parts of the Theme match tab: the mode picker's groups, the tab's state, and
// the step that turns sampled pixels into a theme. Kept apart from ThemeMatchUi so they can be tested on the JVM.

/** The mode picker: all 23 engine modes, in groups, in the order they are shown. */
internal object ThemeMatchModes {
    class Group(val title: String, val modes: List<PaletteMode>)

    /** What the picker starts on (and what "reset" goes back to). Replaces the old "auto". */
    val DEFAULT = PaletteMode.NORMAL

    val groups: List<Group> = listOf(
        Group(
            "styles",
            listOf(
                PaletteMode.NORMAL, PaletteMode.MONOCHROMATIC, PaletteMode.ANALOGOUS, PaletteMode.PASTEL,
                PaletteMode.MATERIAL, PaletteMode.COLORFUL, PaletteMode.MUTED, PaletteMode.BRIGHT
            )
        ),
        Group(
            "color schemes",
            listOf(
                PaletteMode.COMPLEMENTARY, PaletteMode.TRIADIC, PaletteMode.SPLIT_COMPLEMENTARY,
                PaletteMode.TETRADIC
            )
        ),
        Group(
            "moods",
            listOf(
                PaletteMode.FIRE, PaletteMode.OCEAN, PaletteMode.FOREST, PaletteMode.EARTHTONE,
                PaletteMode.NEON, PaletteMode.SUNSET, PaletteMode.VAPORWAVE, PaletteMode.MIDNIGHT,
                PaletteMode.AURORA
            )
        ),
        Group("practical", listOf(PaletteMode.HIGH_CONTRAST, PaletteMode.DUOTONE))
    )
}

/** A generated theme before it is saved: which mode and light/dark made it, and its colors.toml text. */
internal class MatchResult(val mode: PaletteMode, val light: Boolean, val toml: String)

/** Engine, then adapter: sampled ARGB pixels to a [MatchResult]. Throws PaletteException when the image can't give a palette. */
internal object MatchGenerator {
    fun generate(pixels: IntArray, mode: PaletteMode, light: Boolean): MatchResult {
        val colors = PaletteEngine.fromPixels(pixels, light, mode)
        return MatchResult(mode, light, PaletteTheme.toColorsToml(colors, light))
    }
}

/**
 * In-memory state of the match tab that depends on the engine's types. (The wallpaper, light/dark,
 * busy and previous-theme state still live on MainActivity.) It also keeps the last wallpaper's
 * sampled pixels, so switching between the 23 modes doesn't decode the image again.
 */
internal object ThemeMatchState {
    @Volatile var mode: PaletteMode = ThemeMatchModes.DEFAULT
    @Volatile var result: MatchResult? = null
    @Volatile var error: String? = null

    private class Samples(val wallpaperId: String, val pixels: IntArray)

    @Volatile private var samples: Samples? = null

    fun cachedSamples(wallpaperId: String): IntArray? = samples?.takeIf { it.wallpaperId == wallpaperId }?.pixels

    fun cacheSamples(wallpaperId: String, pixels: IntArray) {
        samples = Samples(wallpaperId, pixels)
    }
}
