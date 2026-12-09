/*
 * Kotlin port of Aether's internal/extraction/palette_schemes.go: the color-theory modes
 * complementary, triadic, split-complementary and tetradic.
 *
 * Original: https://github.com/omacom/aether (MIT License, Copyright (c) 2026 omacom).
 * See THIRD_PARTY.md for the full licence text.
 */
package com.kabigonis.sorairo.palette

internal object PaletteSchemes {

    /** Near-extreme bg and fg with a subtle tint of [baseHue], so the hue relationships do the work. */
    fun schemeBackground(baseHue: Double, lightMode: Boolean): Pair<String, String> {
        return if (lightMode) {
            AetherColor.oklchToHex(Oklch(0.96, 0.012, baseHue)) to
                AetherColor.oklchToHex(Oklch(0.22, 0.04, baseHue))
        } else {
            AetherColor.oklchToHex(Oklch(0.13, 0.022, baseHue)) to
                AetherColor.oklchToHex(Oklch(0.88, 0.025, baseHue))
        }
    }

    /** Builds a palette from per-slot (hue, chroma, lightness offset) for the six ANSI slots. */
    fun buildSchemePalette(
        baseHue: Double,
        lightMode: Boolean,
        hues: DoubleArray,
        chromas: DoubleArray,
        lightnessOffsets: DoubleArray
    ): Array<String> {
        val lightnessBase = if (lightMode) 0.48 else 0.65

        val palette = PaletteChromatic.emptyPalette()
        val (bg, fg) = schemeBackground(baseHue, lightMode)
        palette[0] = bg
        palette[7] = fg

        for (i in 0 until 6) {
            val l = PaletteModes.clampF(lightnessBase + lightnessOffsets[i], 0.30, 0.85)
            palette[i + 1] = AetherColor.oklchToHex(Oklch(l, chromas[i], (hues[i] + 360) % 360))
        }

        PaletteModes.finalizePalette(palette)
        return palette
    }

    /** Alternating base hue and its 180 degree opposite across slots 1-6 (teal/orange terminals). */
    fun generateComplementaryPalette(dominantColors: List<String>, lightMode: Boolean): Array<String> {
        val baseHue = PaletteModes.extractDominantHue(dominantColors)
        val compHue = (baseHue + 180) % 360

        val hues = doubleArrayOf(
            baseHue - 8, compHue - 8,
            baseHue, compHue,
            baseHue + 8, compHue + 8
        )
        val chromas = doubleArrayOf(0.14, 0.14, 0.11, 0.11, 0.16, 0.16)
        val lightnessOffsets = doubleArrayOf(-0.06, -0.04, +0.04, +0.02, +0.08, +0.06)

        return buildSchemePalette(baseHue, lightMode, hues, chromas, lightnessOffsets)
    }

    /** Three hues at 120 degree spacing, two slots per hue at varying lightness. */
    fun generateTriadicPalette(dominantColors: List<String>, lightMode: Boolean): Array<String> {
        val baseHue = PaletteModes.extractDominantHue(dominantColors)
        val h2 = (baseHue + 120) % 360
        val h3 = (baseHue + 240) % 360

        val hues = doubleArrayOf(baseHue, h2, h3, baseHue, h2, h3)
        val chromas = doubleArrayOf(0.13, 0.13, 0.13, 0.16, 0.16, 0.16)
        val lightnessOffsets = doubleArrayOf(+0.05, +0.05, +0.05, -0.07, -0.07, -0.07)

        return buildSchemePalette(baseHue, lightMode, hues, chromas, lightnessOffsets)
    }

    /** The base hue plus the two hues 30 degrees either side of its complement. */
    fun generateSplitComplementaryPalette(dominantColors: List<String>, lightMode: Boolean): Array<String> {
        val baseHue = PaletteModes.extractDominantHue(dominantColors)
        val h2 = (baseHue + 150) % 360
        val h3 = (baseHue + 210) % 360

        val hues = doubleArrayOf(baseHue, h2, h3, baseHue, h2, h3)
        val chromas = doubleArrayOf(0.14, 0.13, 0.13, 0.17, 0.16, 0.16)
        val lightnessOffsets = doubleArrayOf(+0.05, +0.05, +0.05, -0.06, -0.06, -0.06)

        return buildSchemePalette(baseHue, lightMode, hues, chromas, lightnessOffsets)
    }

    /** Four hues at 90 degree spacing; slots 5 and 6 reuse two of them at brighter lightness. */
    fun generateTetradicPalette(dominantColors: List<String>, lightMode: Boolean): Array<String> {
        val baseHue = PaletteModes.extractDominantHue(dominantColors)
        val h2 = (baseHue + 90) % 360
        val h3 = (baseHue + 180) % 360
        val h4 = (baseHue + 270) % 360

        val hues = doubleArrayOf(baseHue, h2, h3, h4, baseHue, h3)
        // Slightly lower chroma overall: tetradic risks clashing if every slot is max chroma.
        val chromas = doubleArrayOf(0.12, 0.12, 0.12, 0.12, 0.15, 0.15)
        val lightnessOffsets = doubleArrayOf(+0.04, -0.02, +0.04, -0.02, +0.10, +0.10)

        return buildSchemePalette(baseHue, lightMode, hues, chromas, lightnessOffsets)
    }
}
