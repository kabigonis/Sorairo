/*
 * Kotlin port of Aether's internal/extraction/palette_monochrome.go: monochrome detection helpers,
 * the grayscale and tinted monochrome generators, and the explicit `monochromatic` mode.
 *
 * Original: https://github.com/omacom/aether (MIT License, Copyright (c) 2026 omacom).
 * See THIRD_PARTY.md for the full licence text.
 *
 * The float loops in neutralReadableL step by 0.01 with += exactly like Go, so they visit the same
 * values.
 */
package com.kabigonis.sorairo.palette

import com.kabigonis.sorairo.palette.PaletteConstants as K
import kotlin.math.cos
import kotlin.math.atan2
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/** Result of [PaletteMonochrome.detectMonochromeTint]. */
internal class MonochromeTint(val hue: Double, val hasTint: Boolean, val strength: Double)

internal object PaletteMonochrome {

    /**
     * A more conservative variant of synthesizeBgIfTooMid: only replaces a clearly muddy
     * background (L > 0.35 in dark mode, < 0.75 in light mode), so Nord-like muted backgrounds stay.
     */
    fun synthesizeMonoBgIfMuddy(bgColor: String, lightMode: Boolean): String {
        val lch = AetherColor.hexToOklch(bgColor)
        if (lightMode) {
            if (lch.l >= 0.75) return bgColor
            return AetherColor.oklchToHex(Oklch(0.94, min(lch.c, 0.04), lch.h))
        }
        if (lch.l <= 0.35) return bgColor
        return AetherColor.oklchToHex(Oklch(0.14, min(lch.c, 0.06), lch.h))
    }

    /**
     * The dominant tint of mostly-gray colors, as a chroma-weighted circular mean in OKLCH.
     * hasTint is false below MIN_MEANINGFUL_TINT_CHROMA average chroma, so JPEG noise in a
     * black-and-white photo doesn't become a "tint". strength = concentration * average chroma.
     */
    fun detectMonochromeTint(colors: List<String>): MonochromeTint {
        if (colors.isEmpty()) return MonochromeTint(0.0, false, 0.0)
        var sinSum = 0.0
        var cosSum = 0.0
        var chromaSum = 0.0

        for (c in colors) {
            val lch = AetherColor.hexToOklch(c)
            if (lch.c > 0.005) {
                val weight = lch.c
                val rad = lch.h * Math.PI / 180
                sinSum += sin(rad) * weight
                cosSum += cos(rad) * weight
                chromaSum += weight
            }
        }

        // Average over ALL dominant samples: a near-grayscale image has a very low average even if
        // its few noisy samples cluster perfectly.
        val avgChroma = chromaSum / colors.size.toDouble()
        if (avgChroma < K.MIN_MEANINGFUL_TINT_CHROMA) return MonochromeTint(0.0, false, 0.0)

        val meanSin = sinSum / chromaSum
        val meanCos = cosSum / chromaSum
        val avgHue = (atan2(meanSin, meanCos) * 180 / Math.PI + 360) % 360
        val concentration = sqrt(meanSin * meanSin + meanCos * meanCos)
        return MonochromeTint(avgHue, true, concentration * avgChroma)
    }

    /**
     * A high-percentile (about the 90th) OKLCH chroma across the dominant colors: a proxy for the
     * saturation of the image's most colorful regions, robust against one noisy bucket.
     */
    fun salientChroma(colors: List<String>): Double {
        if (colors.isEmpty()) return 0.0
        val chromas = DoubleArray(colors.size) { AetherColor.hexToOklch(colors[it]).c }
        chromas.sort()
        val idx = AetherColor.goRound(0.9 * (chromas.size - 1).toDouble()).toInt()
        return chromas[idx]
    }

    fun mean6(v: DoubleArray): Double {
        var sum = 0.0
        for (x in v) sum += x
        return sum / 6
    }

    /** Scales the canonical mono chroma arrays into [MONO_CHROMA_FACTOR_FLOOR, 1] by the image's salient chroma. */
    fun monoChromaFactor(dominantColors: List<String>, refMean: Double): Double =
        PaletteModes.clampF(salientChroma(dominantColors) / refMean, K.MONO_CHROMA_FACTOR_FLOOR, 1.0)

    /**
     * Maps a canonical ANSI hue into an arc of half-width [arcDeg] centered on [baseHue], keeping
     * the circular order: the base hue lands on the base, the opposite hue at the arc edge.
     */
    fun foldHueIntoArc(canonicalHue: Double, baseHue: Double, arcDeg: Double): Double {
        val d = (canonicalHue - baseHue + 540) % 360 - 180
        return (baseHue + (d / 180.0) * arcDeg + 360) % 360
    }

    /** ANSI slot indices (into OKLCH_ANSI_HUES) by natural lightness: blue darkest ... yellow lightest. */
    private val CANONICAL_LIGHTNESS_ORDER = intArrayOf(3, 0, 4, 1, 5, 2)

    /**
     * OKLab lightness for each of the six accent slots (indexed by slot) on background [bg]: a ramp
     * starting just past the AA-readable threshold, stepping outward by at least MONO_ACCENT_MIN_L_STEP.
     */
    fun monoAccentRamp(bg: String, lightMode: Boolean): DoubleArray {
        val start: Double
        val step: Double
        if (lightMode) {
            val hi = neutralReadableL(bg, true, K.MIN_CONTRAST_RATIO) - 0.02
            start = hi
            step = -max(K.MONO_ACCENT_MIN_L_STEP, (hi - 0.16) / 5.0)
        } else {
            val lo = neutralReadableL(bg, false, K.MIN_CONTRAST_RATIO) + 0.02
            start = lo
            step = max(K.MONO_ACCENT_MIN_L_STEP, (0.92 - lo) / 5.0)
        }
        val slotL = DoubleArray(6)
        for ((pos, slot) in CANONICAL_LIGHTNESS_ORDER.withIndex()) {
            slotL[slot] = PaletteModes.clampF(start + step * pos.toDouble(), 0.06, 0.97)
        }
        return slotL
    }

    /** Darkens (or lightens, in light mode) a mono background just enough for the accent ramp to stay distinct. */
    fun ensureMonoHeadroom(bg: String, lightMode: Boolean): String {
        val lch = AetherColor.hexToOklch(bg)
        if (lightMode) {
            if (neutralReadableL(bg, true, K.MIN_CONTRAST_RATIO) < 0.42) {
                return AetherColor.oklchToHex(Oklch(0.95, min(lch.c, 0.04), lch.h))
            }
            return bg
        }
        if (neutralReadableL(bg, false, K.MIN_CONTRAST_RATIO) > 0.60) {
            return AetherColor.oklchToHex(Oklch(0.13, min(lch.c, 0.06), lch.h))
        }
        return bg
    }

    /**
     * The palette for an auto-detected monochrome image: pure grayscale when there is no real tint,
     * otherwise the tinted generator with the wider AUTO_MONO_ARC_DEG fold.
     */
    fun generateMonochromePalette(grayColors: List<String>, lightMode: Boolean): Array<String> {
        val tint = detectMonochromeTint(grayColors)
        if (!tint.hasTint) return generateGrayscaleMonochromaticPalette(grayColors, lightMode)
        return generateTintedMonochromaticPalette(grayColors, lightMode, tint.hue, K.AUTO_MONO_ARC_DEG)
    }

    /** The explicit `monochromatic` mode: tighter fold arc (EXPLICIT_MONO_ARC_DEG) around the dominant hue. */
    fun generateMonochromaticPalette(dominantColors: List<String>, lightMode: Boolean): Array<String> {
        val tint = detectMonochromeTint(dominantColors)
        if (!tint.hasTint) return generateGrayscaleMonochromaticPalette(dominantColors, lightMode)
        return generateTintedMonochromaticPalette(dominantColors, lightMode, tint.hue, K.EXPLICIT_MONO_ARC_DEG)
    }

    /**
     * Scans neutral-gray lightness away from the background and returns the first L that clears
     * [ratio] contrast (upward for a dark bg, downward for a light bg).
     */
    fun neutralReadableL(bg: String, lightMode: Boolean, ratio: Double): Double {
        fun gray(l: Double): String = AetherColor.oklchToHex(Oklch(l, 0.0, 0.0))
        if (!lightMode) {
            var l = 0.20
            while (l <= 0.95) {
                if (AetherColor.contrastRatio(bg, gray(l)) >= ratio) return l
                l += 0.01
            }
            return 0.55
        }
        var l = 0.80
        while (l >= 0.05) {
            if (AetherColor.contrastRatio(bg, gray(l)) >= ratio) return l
            l -= 0.01
        }
        return 0.45
    }

    /** A pure-grayscale palette for images with no usable hue: slots 1-6 are a ramp of neutral grays. */
    fun generateGrayscaleMonochromaticPalette(dominantColors: List<String>, lightMode: Boolean): Array<String> {
        val sortedByLightness = PaletteAnalysis.sortColorsByLightness(dominantColors)
        val darkest = sortedByLightness[0]
        val lightest = sortedByLightness[sortedByLightness.size - 1]

        val palette = PaletteChromatic.emptyPalette()

        if (lightMode) {
            palette[0] = AetherColor.oklchToHex(Oklch(max(0.94, lightest.lightness), 0.0, 0.0))
            palette[7] = AetherColor.oklchToHex(Oklch(min(0.22, darkest.lightness), 0.0, 0.0))
        } else {
            palette[0] = AetherColor.oklchToHex(Oklch(min(0.14, darkest.lightness), 0.0, 0.0))
            palette[7] = AetherColor.oklchToHex(Oklch(max(0.88, lightest.lightness), 0.0, 0.0))
        }

        palette[0] = ensureMonoHeadroom(palette[0], lightMode)
        val slotL = monoAccentRamp(palette[0], lightMode)
        for (i in 0 until 6) {
            palette[i + 1] = AetherColor.oklchToHex(Oklch(slotL[i], 0.0, 0.0))
        }

        palette[8] = PaletteChromatic.generateCommentColor(palette[0])

        val bump = if (lightMode) -0.06 else 0.06
        for (i in 0 until 6) {
            val l = max(0.05, min(0.97, slotL[i] + bump))
            palette[i + 9] = AetherColor.oklchToHex(Oklch(l, 0.0, 0.0))
        }

        palette[15] = if (lightMode) {
            AetherColor.oklchToHex(Oklch(0.04, 0.0, 0.0))
        } else {
            AetherColor.oklchToHex(Oklch(0.99, 0.0, 0.0))
        }
        return palette
    }

    /**
     * The chromatic mono path: slots 1-6 fold the canonical hues into an arc of half-width [arcDeg]
     * around [baseHue], so every accent stays inside the wallpaper's color family. Bg/fg come from
     * the image, with a synthesized bg only when the image's is too muddy.
     */
    fun generateTintedMonochromaticPalette(
        dominantColors: List<String>,
        lightMode: Boolean,
        baseHue: Double,
        arcDeg: Double
    ): Array<String> {
        val sortedByLightness = PaletteAnalysis.sortColorsByLightness(dominantColors)
        val darkest = sortedByLightness[0]
        val lightest = sortedByLightness[sortedByLightness.size - 1]

        val palette = PaletteChromatic.emptyPalette()

        if (lightMode) {
            palette[0] = synthesizeMonoBgIfMuddy(lightest.color, lightMode)
            palette[7] = darkest.color
        } else {
            palette[0] = synthesizeMonoBgIfMuddy(darkest.color, lightMode)
            palette[7] = lightest.color
        }
        palette[0] = ensureMonoHeadroom(palette[0], lightMode)

        // Contrast guard for gray photos where darkest and lightest are close together.
        if (AetherColor.contrastRatio(palette[0], palette[7]) < K.MIN_FG_BG_CONTRAST) {
            val bgLab = AetherColor.hexToOklab(palette[0])
            val fgLab = AetherColor.hexToOklab(palette[7])
            val newL = if (bgLab.l < 0.5) 0.97 else 0.05
            palette[7] = AetherColor.oklabToHex(fgLab.copy(l = newL))
        }

        val chromaLevels = doubleArrayOf(0.09, 0.11, 0.13, 0.10, 0.12, 0.14)
        val brightChromaLevels = doubleArrayOf(0.11, 0.14, 0.16, 0.12, 0.15, 0.17)
        val chromaFactor = monoChromaFactor(dominantColors, mean6(chromaLevels))

        val slotL = monoAccentRamp(palette[0], lightMode)

        for (i in 0 until 6) {
            val hue = foldHueIntoArc(K.OKLCH_ANSI_HUES[i], baseHue, arcDeg)
            palette[i + 1] = AetherColor.oklchToHex(Oklch(slotL[i], chromaLevels[i] * chromaFactor, hue))
        }

        palette[8] = PaletteChromatic.generateCommentColor(palette[0])

        val brightAdj = if (lightMode) -0.07 else 0.07
        for (i in 0 until 6) {
            val hue = foldHueIntoArc(K.OKLCH_ANSI_HUES[i], baseHue, arcDeg)
            val l = PaletteModes.clampF(slotL[i] + brightAdj, 0.18, 0.96)
            palette[i + 9] = AetherColor.oklchToHex(Oklch(l, brightChromaLevels[i] * chromaFactor, hue))
        }

        palette[15] = if (lightMode) {
            AetherColor.oklchToHex(Oklch(0.08, 0.03, baseHue))
        } else {
            AetherColor.oklchToHex(Oklch(0.97, 0.015, baseHue))
        }
        return palette
    }
}
