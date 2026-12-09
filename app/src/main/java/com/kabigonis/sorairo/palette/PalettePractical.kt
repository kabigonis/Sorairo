/*
 * Kotlin port of Aether's internal/extraction/palette_practical.go: the high-contrast and duotone
 * modes.
 *
 * Original: https://github.com/omacom/aether (MIT License, Copyright (c) 2026 omacom).
 * See THIRD_PARTY.md for the full licence text.
 */
package com.kabigonis.sorairo.palette

import com.kabigonis.sorairo.palette.PaletteConstants as K

internal object PalettePractical {

    /**
     * Image-aware hue assignment with WCAG AAA contrast (7:1) against a hard-extreme background,
     * for low-vision users or glare-prone displays.
     */
    fun generateHighContrastPalette(dominantColors: List<String>, lightMode: Boolean): Array<String> {
        val bgRule = OklchRule(
            light = { lch -> Oklch(0.99, 0.005, lch.h) },
            dark = { lch -> Oklch(0.05, 0.010, lch.h) }
        )
        val fgRule = OklchRule(
            light = { lch -> Oklch(0.10, 0.020, lch.h) },
            dark = { lch -> Oklch(0.95, 0.015, lch.h) }
        )
        val ansiRule = OklchRule(
            light = { lch -> Oklch(0.32, PaletteModes.clampF(lch.c, 0.10, 0.18), lch.h) },
            dark = { lch -> Oklch(0.82, PaletteModes.clampF(lch.c, 0.10, 0.18), lch.h) }
        )
        val stagger = doubleArrayOf(-0.03, +0.01, +0.04, -0.02, -0.01, +0.02)

        val palette = PaletteModes.transformChromaticPalette(dominantColors, lightMode, bgRule, fgRule, ansiRule, stagger)

        for (i in 1..6) {
            if (AetherColor.contrastRatio(palette[0], palette[i]) >= K.MIN_HIGH_CONTRAST_RATIO) continue
            palette[i] = PaletteChromatic.boostContrastAgainstBg(palette[i], palette[0], K.MIN_HIGH_CONTRAST_RATIO)
            palette[i + 8] = PaletteAnalysis.generateBrightVersion(palette[i])
        }
        return palette
    }

    /**
     * Only two hues, the base and its 180 degree complement, at varying lightness: a true two-tone
     * palette whose structure comes from lightness alone.
     */
    fun generateDuotonePalette(dominantColors: List<String>, lightMode: Boolean): Array<String> {
        val baseHue = PaletteModes.extractDominantHue(dominantColors)
        val compHue = (baseHue + 180) % 360

        val palette = PaletteChromatic.emptyPalette()
        if (lightMode) {
            palette[0] = AetherColor.oklchToHex(Oklch(0.97, 0.008, baseHue))
            palette[7] = AetherColor.oklchToHex(Oklch(0.20, 0.025, baseHue))
        } else {
            palette[0] = AetherColor.oklchToHex(Oklch(0.12, 0.018, baseHue))
            palette[7] = AetherColor.oklchToHex(Oklch(0.90, 0.020, baseHue))
        }

        // Three lightness levels per hue, alternating base/comp/base/comp/base/comp.
        val lightnessLevels = doubleArrayOf(-0.10, -0.10, +0.04, +0.04, +0.14, +0.14)
        val hues = doubleArrayOf(baseHue, compHue, baseHue, compHue, baseHue, compHue)
        val chroma = 0.09
        val lightnessBase = if (lightMode) 0.50 else 0.62

        for (i in 0 until 6) {
            val l = PaletteModes.clampF(lightnessBase + lightnessLevels[i], 0.30, 0.85)
            palette[i + 1] = AetherColor.oklchToHex(Oklch(l, chroma, hues[i]))
        }

        PaletteModes.finalizePalette(palette)
        return palette
    }
}
