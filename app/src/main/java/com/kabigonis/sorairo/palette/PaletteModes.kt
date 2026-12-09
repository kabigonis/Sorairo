/*
 * Kotlin port of Aether's internal/extraction/palette_modes.go: the shared palette helpers
 * (finalizePalette, transformChromaticPalette, ...) and the style modes pastel, colorful, muted,
 * bright and material, plus the analogous color-theory mode.
 *
 * Original: https://github.com/omacom/aether (MIT License, Copyright (c) 2026 omacom).
 * See THIRD_PARTY.md for the full licence text.
 *
 * Material is intentionally HSL based in Aether (it follows the Material spec's neutral bg/fg and
 * HSL accent contract), so it stays HSL here too.
 */
package com.kabigonis.sorairo.palette

import com.kabigonis.sorairo.palette.PaletteConstants as K
import kotlin.math.max
import kotlin.math.min

/** Shapes an OKLCH color into a mode-specific output, one rule per base mode. */
internal class OklchRule(val light: (Oklch) -> Oklch, val dark: (Oklch) -> Oklch)

internal object PaletteModes {

    fun applyOklchRule(rule: OklchRule, lch: Oklch, lightMode: Boolean): Oklch =
        if (lightMode) rule.light(lch) else rule.dark(lch)

    fun clampF(v: Double, lo: Double, hi: Double): Double = max(lo, min(hi, v))

    /**
     * Regenerates the derived slots (8, 9-14, 15) from the already-set bg, fg and ANSI colors, then
     * enforces AA contrast for slots 1-6 against the background. Works in place.
     * The caller must set slots 0, 7 and 1-6 first.
     */
    fun finalizePalette(p: Array<String>) {
        p[8] = PaletteChromatic.generateCommentColor(p[0])

        for (i in 1..6) p[i + 8] = PaletteAnalysis.generateBrightVersion(p[i])
        p[15] = PaletteAnalysis.generateBrightVersion(p[7])

        for (i in 1..6) {
            if (AetherColor.contrastRatio(p[0], p[i]) < K.MIN_CONTRAST_RATIO) {
                p[i] = PaletteChromatic.boostContrastAgainstBg(p[i], p[0], K.MIN_CONTRAST_RATIO)
                p[i + 8] = PaletteAnalysis.generateBrightVersion(p[i])
            }
        }
    }

    /** Moves [hue] toward [target] by [strength] (0 keeps it, 1 returns the target) along the shorter arc. */
    fun pullHueToward(hue: Double, target: Double, strength: Double): Double {
        val diff = (target - hue + 540) % 360 - 180
        return (hue + diff * strength + 360) % 360
    }

    /**
     * The hue of the image's most chromatic dominant color: the "color identity" schemes and moods
     * pivot on. Gives 0 (red) for a fully achromatic image.
     */
    fun extractDominantHue(dominantColors: List<String>): Double {
        var hue = 0.0
        var bestChroma = 0.0
        for (c in dominantColors) {
            val lch = AetherColor.hexToOklch(c)
            if (lch.c > bestChroma) {
                bestChroma = lch.c
                hue = lch.h
            }
        }
        return hue
    }

    /**
     * Extracts image-derived hues and rebuilds the palette in OKLCH: [bgRule] shapes slot 0,
     * [fgRule] slot 7, [ansiRule] slots 1-6, then [ansiLightnessOffsets] nudges each slot's
     * lightness so colors stay distinguishable. finalizePalette derives the rest.
     * Coverage weights are not used here: the rules overwrite L and C, only the hue survives.
     */
    fun transformChromaticPalette(
        dominantColors: List<String>,
        lightMode: Boolean,
        bgRule: OklchRule,
        fgRule: OklchRule,
        ansiRule: OklchRule,
        ansiLightnessOffsets: DoubleArray
    ): Array<String> {
        val base = PaletteChromatic.extractChromaticHues(dominantColors, null, lightMode)

        val result = PaletteChromatic.emptyPalette()

        val bgLch = AetherColor.hexToOklch(base[0])
        val fgLch = AetherColor.hexToOklch(base[7])
        result[0] = AetherColor.oklchToHex(applyOklchRule(bgRule, bgLch, lightMode))
        result[7] = AetherColor.oklchToHex(applyOklchRule(fgRule, fgLch, lightMode))

        for (i in 0 until 6) {
            val slot = i + 1
            val lch = AetherColor.hexToOklch(base[slot])
            val shaped = applyOklchRule(ansiRule, lch, lightMode)
            result[slot] = AetherColor.oklchToHex(
                shaped.copy(l = clampF(shaped.l + ansiLightnessOffsets[i], 0.05, 0.95))
            )
        }

        finalizePalette(result)
        return result
    }

    // The lightness staggers below are well above the OKLCH just-noticeable difference (~0.015),
    // so slots stay distinguishable when a mode flattens chroma.

    fun generatePastelPalette(dominantColors: List<String>, lightMode: Boolean): Array<String> {
        val bgRule = OklchRule(
            light = { lch -> Oklch(0.96, 0.012, lch.h) },
            dark = { lch -> Oklch(0.20, 0.022, lch.h) }
        )
        val fgRule = OklchRule(
            light = { lch -> Oklch(0.32, 0.05, lch.h) },
            dark = { lch -> Oklch(0.85, 0.04, lch.h) }
        )
        val ansiRule = OklchRule(
            light = { lch -> Oklch(0.55, clampF(lch.c, 0.045, 0.07), lch.h) },
            dark = { lch -> Oklch(0.78, clampF(lch.c, 0.05, 0.075), lch.h) }
        )
        val stagger = doubleArrayOf(-0.04, +0.02, +0.05, -0.03, -0.01, +0.03)
        return transformChromaticPalette(dominantColors, lightMode, bgRule, fgRule, ansiRule, stagger)
    }

    fun generateColorfulPalette(dominantColors: List<String>, lightMode: Boolean): Array<String> {
        val bgRule = OklchRule(
            light = { lch -> Oklch(0.97, 0.012, lch.h) },
            dark = { lch -> Oklch(0.10, 0.022, lch.h) }
        )
        val fgRule = OklchRule(
            light = { lch -> Oklch(0.18, 0.04, lch.h) },
            dark = { lch -> Oklch(0.92, 0.03, lch.h) }
        )
        val ansiRule = OklchRule(
            light = { lch -> Oklch(0.50, clampF(max(lch.c, 0.14), 0.14, 0.20), lch.h) },
            dark = { lch -> Oklch(0.65, clampF(max(lch.c, 0.14), 0.14, 0.20), lch.h) }
        )
        val stagger = doubleArrayOf(-0.05, +0.02, +0.06, -0.03, -0.02, +0.04)
        return transformChromaticPalette(dominantColors, lightMode, bgRule, fgRule, ansiRule, stagger)
    }

    /** Low-chroma and subdued, with a wider lightness stagger because chroma can't separate the slots. */
    fun generateMutedPalette(dominantColors: List<String>, lightMode: Boolean): Array<String> {
        val bgRule = OklchRule(
            light = { lch -> Oklch(0.94, 0.010, lch.h) },
            dark = { lch -> Oklch(0.16, 0.018, lch.h) }
        )
        val fgRule = OklchRule(
            light = { lch -> Oklch(0.28, 0.045, lch.h) },
            dark = { lch -> Oklch(0.84, 0.035, lch.h) }
        )
        val ansiRule = OklchRule(
            light = { lch -> Oklch(0.48, clampF(lch.c * 0.5, 0.035, 0.065), lch.h) },
            dark = { lch -> Oklch(0.62, clampF(lch.c * 0.5, 0.035, 0.065), lch.h) }
        )
        val stagger = doubleArrayOf(-0.10, -0.04, +0.04, +0.10, -0.07, +0.07)
        return transformChromaticPalette(dominantColors, lightMode, bgRule, fgRule, ansiRule, stagger)
    }

    fun generateBrightPalette(dominantColors: List<String>, lightMode: Boolean): Array<String> {
        val bgRule = OklchRule(
            light = { lch -> Oklch(0.98, 0.010, lch.h) },
            dark = { lch -> Oklch(0.10, 0.020, lch.h) }
        )
        val fgRule = OklchRule(
            light = { lch -> Oklch(0.15, 0.04, lch.h) },
            dark = { lch -> Oklch(0.92, 0.025, lch.h) }
        )
        val ansiRule = OklchRule(
            light = { lch -> Oklch(0.42, clampF(max(lch.c, 0.10), 0.10, 0.18), lch.h) },
            dark = { lch -> Oklch(0.78, clampF(max(lch.c, 0.10), 0.10, 0.18), lch.h) }
        )
        val stagger = doubleArrayOf(-0.04, +0.01, +0.06, -0.03, -0.02, +0.03)
        return transformChromaticPalette(dominantColors, lightMode, bgRule, fgRule, ansiRule, stagger)
    }

    /**
     * A Material Design inspired palette. HSL on purpose (see the file header): fixed neutral
     * bg/fg and accents picked from the image with HSL saturation and lightness bands.
     */
    fun generateMaterialPalette(dominantColors: List<String>, lightMode: Boolean): Array<String> {
        val palette = PaletteChromatic.emptyPalette()
        val usedIndices = HashSet<Int>()

        if (lightMode) {
            palette[0] = "#fafafa"
            palette[7] = "#212121"
        } else {
            palette[0] = "#121212"
            palette[7] = "#ffffff"
        }

        for (i in K.OKLCH_ANSI_HUES.indices) {
            val matchIndex = PaletteAnalysis.findBestColorMatch(K.OKLCH_ANSI_HUES[i], dominantColors, usedIndices, lightMode)
            val matchedColor = dominantColors[matchIndex]
            val hsl = AetherColor.hexToHsl(matchedColor)

            val refinedSaturation = max(hsl.s, 35.0)
            val refinedLightness = if (lightMode) {
                max(35.0, min(60.0, hsl.l))
            } else {
                max(45.0, min(70.0, hsl.l))
            }

            palette[i + 1] = AetherColor.hslToHex(hsl.h, refinedSaturation, refinedLightness)
            usedIndices.add(matchIndex)
        }

        palette[8] = if (lightMode) "#757575" else "#9e9e9e"

        for (i in 1..6) {
            val hsl = AetherColor.hexToHsl(palette[i])
            val brightSaturation = min(100.0, hsl.s + 8)
            val brightLightness = if (lightMode) max(30.0, hsl.l - 8) else min(75.0, hsl.l + 8)
            palette[i + 8] = AetherColor.hslToHex(hsl.h, brightSaturation, brightLightness)
        }

        palette[15] = if (lightMode) "#000000" else "#ffffff"
        return palette
    }

    /**
     * Analogous: six hues within +/-30 degrees of the dominant hue, with lightness alternating
     * between dim and bright slots so close hues stay distinguishable.
     */
    fun generateAnalogousPalette(dominantColors: List<String>, lightMode: Boolean): Array<String> {
        val baseHue = extractDominantHue(dominantColors)
        val sortedByLightness = PaletteAnalysis.sortColorsByLightness(dominantColors)
        val darkest = sortedByLightness[0]
        val lightest = sortedByLightness[sortedByLightness.size - 1]

        val palette = PaletteChromatic.emptyPalette()

        if (lightMode) {
            palette[0] = AetherColor.oklchToHex(Oklch(max(0.92, lightest.lightness), 0.02, baseHue))
            palette[7] = AetherColor.oklchToHex(Oklch(min(0.28, darkest.lightness + 0.05), 0.04, baseHue))
        } else {
            palette[0] = AetherColor.oklchToHex(Oklch(min(0.16, darkest.lightness), 0.03, baseHue))
            palette[7] = AetherColor.oklchToHex(Oklch(max(0.88, lightest.lightness - 0.05), 0.025, baseHue))
        }

        val analogousOffsets = doubleArrayOf(-30.0, -18.0, -6.0, 6.0, 18.0, 30.0)
        val chromaLevels = doubleArrayOf(0.10, 0.13, 0.09, 0.14, 0.10, 0.12)
        val lightnessStagger = doubleArrayOf(-0.06, +0.04, -0.04, +0.06, -0.05, +0.05)
        val lightnessBase = if (lightMode) 0.50 else 0.62

        for (i in 0 until 6) {
            val hue = (baseHue + analogousOffsets[i] + 360) % 360
            val lightness = clampF(lightnessBase + lightnessStagger[i], 0.30, 0.85)
            palette[i + 1] = AetherColor.oklchToHex(Oklch(lightness, chromaLevels[i], hue))
        }

        palette[8] = PaletteChromatic.generateCommentColor(palette[0])

        for (i in 0 until 6) {
            val hue = (baseHue + analogousOffsets[i] + 360) % 360
            var brightL = clampF(lightnessBase + lightnessStagger[i] + 0.10, 0.30, 0.92)
            if (lightMode) {
                brightL = clampF(lightnessBase + lightnessStagger[i] - 0.10, 0.20, 0.70)
            }
            palette[i + 9] = AetherColor.oklchToHex(Oklch(brightL, chromaLevels[i] + 0.02, hue))
        }

        palette[15] = if (lightMode) {
            AetherColor.oklchToHex(Oklch(0.10, 0.04, baseHue))
        } else {
            AetherColor.oklchToHex(Oklch(0.97, 0.015, baseHue))
        }
        return palette
    }
}
