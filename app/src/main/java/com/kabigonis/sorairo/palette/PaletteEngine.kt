/*
 * Kotlin port of Aether's internal/extraction/extractor.go (PaletteFromPixels, normalizeCounts,
 * GeneratePaletteByMode, the mode list). Together with the other files in this package it is a
 * pure-Kotlin version of Aether's palette engine.
 *
 * Original: https://github.com/omacom/aether (MIT License, Copyright (c) 2026 omacom).
 * See THIRD_PARTY.md for the full licence text.
 *
 * Usage:
 *   1. Scale and sample the wallpaper as described in [PixelSampler] (400 px max, up to 50,000
 *      pixels, alpha < 128 skipped) to get an IntArray of ARGB pixels.
 *   2. val palette = PaletteEngine.fromPixels(pixels, lightMode = false, mode = PaletteMode.NORMAL)
 *   3. palette is 16 "#rrggbb" strings in Aether's slot order: 0 background, 1-6 red, green,
 *      yellow, blue, magenta, cyan, 7 foreground, 8 comment (dim), 9-14 bright red .. bright cyan,
 *      15 bright foreground.
 *
 * Not ported (out of scope): the on-disk cache, image decoding and scaling, multi-image extraction,
 * and Aether's color adjustments and gradients.
 *
 * Deviation: the output hex strings are lowercased. Aether copies a few colors verbatim from its
 * dominant list, which is uppercase, so its raw output can mix cases.
 */
package com.kabigonis.sorairo.palette

/** Thrown when a palette can't be built (too few pixels or colors). */
class PaletteException(message: String) : Exception(message)

/** Aether's 23 extraction modes, in Aether's order. [key] is the name Aether uses. */
enum class PaletteMode(val key: String) {
    NORMAL("normal"),
    MONOCHROMATIC("monochromatic"),
    ANALOGOUS("analogous"),
    PASTEL("pastel"),
    MATERIAL("material"),
    COLORFUL("colorful"),
    MUTED("muted"),
    BRIGHT("bright"),
    COMPLEMENTARY("complementary"),
    TRIADIC("triadic"),
    SPLIT_COMPLEMENTARY("split-complementary"),
    TETRADIC("tetradic"),
    FIRE("fire"),
    OCEAN("ocean"),
    FOREST("forest"),
    EARTHTONE("earthtone"),
    NEON("neon"),
    SUNSET("sunset"),
    VAPORWAVE("vaporwave"),
    MIDNIGHT("midnight"),
    AURORA("aurora"),
    HIGH_CONTRAST("high-contrast"),
    DUOTONE("duotone");

    companion object {
        /** The mode with this key, or null when Aether has no such mode. */
        fun fromKey(key: String): PaletteMode? = values().firstOrNull { it.key == key }
    }
}

object PaletteEngine {

    /**
     * Builds the 16-color palette from sampled ARGB [pixels]. Pixels with alpha < 128 are skipped
     * (a no-op when the caller already used [PixelSampler]). In NORMAL mode the engine decides
     * between the monochrome and chromatic generators by itself.
     * Throws [PaletteException] when there are fewer than 100 usable pixels or fewer than 8
     * distinct dominant colors (for example a perfectly flat image).
     */
    fun fromPixels(pixels: IntArray, lightMode: Boolean, mode: PaletteMode = PaletteMode.NORMAL): List<String> {
        val rgb = ArrayList<Rgb>(pixels.size)
        for (px in pixels) {
            if ((px ushr 24) < PixelSampler.MIN_ALPHA) continue
            rgb.add(Rgb(((px shr 16) and 0xFF).toDouble(), ((px shr 8) and 0xFF).toDouble(), (px and 0xFF).toDouble()))
        }
        return paletteFromRgb(rgb, lightMode, mode).map { it.lowercase() }
    }

    /** Like [fromPixels], but null instead of an exception. */
    fun fromPixelsOrNull(pixels: IntArray, lightMode: Boolean, mode: PaletteMode = PaletteMode.NORMAL): List<String>? =
        try {
            fromPixels(pixels, lightMode, mode)
        } catch (e: PaletteException) {
            null
        }

    /** PaletteFromPixels: dominant colors, coverage weights, the mode's generator, then NormalizeBrightness. */
    internal fun paletteFromRgb(pixels: List<Rgb>, lightMode: Boolean, mode: PaletteMode): Array<String> {
        val dominant = MedianCut.extractDominantColorsFromPixels(pixels, PaletteConstants.DOMINANT_COLORS_TO_EXTRACT)
        if (dominant.hex.size < 8) throw PaletteException("not enough colors extracted from image")

        val weights = normalizeCounts(dominant.counts)
        return PaletteAnalysis.normalizeBrightness(generatePaletteByMode(dominant.hex, weights, lightMode, mode))
    }

    /**
     * Pixel counts to coverage shares in [0, 1] (each count over the total). Null for empty or
     * all-zero input, so callers fall back to lightness-only selection.
     */
    internal fun normalizeCounts(counts: List<Int>): List<Double>? {
        var total = 0
        for (c in counts) total += c
        if (total == 0) return null
        return counts.map { it.toDouble() / total.toDouble() }
    }

    /**
     * Dispatches to the generator for [mode]. [weights] (aligned with [dominantColors], optional) is
     * only used by the default path, which in NORMAL mode picks the monochrome generator for
     * monochrome images and the chromatic one otherwise.
     */
    internal fun generatePaletteByMode(
        dominantColors: List<String>,
        weights: List<Double>?,
        lightMode: Boolean,
        mode: PaletteMode
    ): Array<String> = when (mode) {
        PaletteMode.MONOCHROMATIC -> PaletteMonochrome.generateMonochromaticPalette(dominantColors, lightMode)
        PaletteMode.ANALOGOUS -> PaletteModes.generateAnalogousPalette(dominantColors, lightMode)
        PaletteMode.PASTEL -> PaletteModes.generatePastelPalette(dominantColors, lightMode)
        PaletteMode.MATERIAL -> PaletteModes.generateMaterialPalette(dominantColors, lightMode)
        PaletteMode.COLORFUL -> PaletteModes.generateColorfulPalette(dominantColors, lightMode)
        PaletteMode.MUTED -> PaletteModes.generateMutedPalette(dominantColors, lightMode)
        PaletteMode.BRIGHT -> PaletteModes.generateBrightPalette(dominantColors, lightMode)
        PaletteMode.COMPLEMENTARY -> PaletteSchemes.generateComplementaryPalette(dominantColors, lightMode)
        PaletteMode.TRIADIC -> PaletteSchemes.generateTriadicPalette(dominantColors, lightMode)
        PaletteMode.SPLIT_COMPLEMENTARY -> PaletteSchemes.generateSplitComplementaryPalette(dominantColors, lightMode)
        PaletteMode.TETRADIC -> PaletteSchemes.generateTetradicPalette(dominantColors, lightMode)
        PaletteMode.FIRE -> PaletteMoods.generateFirePalette(dominantColors, lightMode)
        PaletteMode.OCEAN -> PaletteMoods.generateOceanPalette(dominantColors, lightMode)
        PaletteMode.FOREST -> PaletteMoods.generateForestPalette(dominantColors, lightMode)
        PaletteMode.EARTHTONE -> PaletteMoods.generateEarthtonePalette(dominantColors, lightMode)
        PaletteMode.NEON -> PaletteMoods.generateNeonPalette(dominantColors, lightMode)
        PaletteMode.SUNSET -> PaletteMoods.generateSunsetPalette(dominantColors, lightMode)
        PaletteMode.VAPORWAVE -> PaletteMoods.generateVaporwavePalette(dominantColors, lightMode)
        PaletteMode.MIDNIGHT -> PaletteMoods.generateMidnightPalette(dominantColors, lightMode)
        PaletteMode.AURORA -> PaletteMoods.generateAuroraPalette(dominantColors, lightMode)
        PaletteMode.HIGH_CONTRAST -> PalettePractical.generateHighContrastPalette(dominantColors, lightMode)
        PaletteMode.DUOTONE -> PalettePractical.generateDuotonePalette(dominantColors, lightMode)
        PaletteMode.NORMAL ->
            if (PaletteAnalysis.isMonochromeWeighted(dominantColors, weights)) {
                PaletteMonochrome.generateMonochromePalette(dominantColors, lightMode)
            } else {
                PaletteChromatic.generateChromaticPalette(dominantColors, weights, lightMode)
            }
    }
}
