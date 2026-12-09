/*
 * Kotlin port of Aether's internal/extraction/analysis.go and normalize.go: background and
 * foreground choice, ANSI slot scoring and assignment, bright variants, monochrome detection and
 * the final readability pass (NormalizeBrightness).
 *
 * Original: https://github.com/omacom/aether (MIT License, Copyright (c) 2026 omacom).
 * See THIRD_PARTY.md for the full licence text.
 *
 * Go's sort.Slice is not stable; Kotlin's sorts are. Only ties are affected (see MedianCut.kt).
 * Go maps of ints to bool are Kotlin sets of ints (a nil Go map reads as empty).
 */
package com.kabigonis.sorairo.palette

import com.kabigonis.sorairo.palette.PaletteConstants as K
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/** One dominant color with its OKLab lightness and OKLCH hue. */
internal class ColorLightnessInfo(val color: String, val lightness: Double, val hue: Double)

/** A pool color assigned to an ANSI slot, with its score (lower = better). */
internal class AnsiAssignment(val poolIndex: Int, val score: Double)

internal object PaletteAnalysis {

    fun isDarkColor(hex: String): Boolean = AetherColor.hexToOklab(hex).l < K.DARK_COLOR_THRESHOLD

    /** Circular distance between two hues, 0 to 180. */
    fun calculateHueDistance(hue1: Double, hue2: Double): Double {
        var diff = abs(hue1 - hue2)
        if (diff > 180) diff = 360 - diff
        return diff
    }

    /**
     * True when the dominant colors are mostly achromatic, or their hues cluster tightly
     * (a solid blue wallpaper). Counts every dominant color equally; see [isMonochromeWeighted].
     */
    fun isMonochromeImage(colors: List<String>): Boolean {
        if (colors.isEmpty()) return false

        var lowChromaCount = 0
        var sinSum = 0.0
        var cosSum = 0.0
        var chromaticCount = 0

        for (c in colors) {
            val lch = AetherColor.hexToOklch(c)
            if (lch.c < K.MONOCHROME_CHROMA_THRESHOLD) {
                lowChromaCount++
                continue
            }
            val rad = lch.h * Math.PI / 180
            sinSum += sin(rad)
            cosSum += cos(rad)
            chromaticCount++
        }

        if (lowChromaCount.toDouble() / colors.size.toDouble() > K.MONOCHROME_IMAGE_THRESHOLD) return true

        // Circular variance: |sum of e^(i*theta)| / N close to 1 means the hues are tightly clustered.
        if (chromaticCount >= 4) {
            val mag = sqrt(sinSum * sinSum + cosSum * cosSum) / chromaticCount.toDouble()
            if (mag > K.HUE_CLUSTER_MAGNITUDE_THRESHOLD) return true
        }
        return false
    }

    /**
     * The monochrome classifier the extraction path uses: weights each dominant color by its image
     * coverage, so the chroma boost can't make an image look more colorful than it is. [weights] may
     * be null, which falls back to [isMonochromeImage].
     */
    fun isMonochromeWeighted(colors: List<String>, weights: List<Double>?): Boolean {
        if (colors.isEmpty()) return false
        if (weights == null) return isMonochromeImage(colors)

        var achroW = 0.0
        var chromaW = 0.0
        var sinSum = 0.0
        var cosSum = 0.0
        for ((i, c) in colors.withIndex()) {
            val w = if (i < weights.size) weights[i] else 0.0
            val lch = AetherColor.hexToOklch(c)
            if (lch.c < K.MONOCHROME_CHROMA_THRESHOLD) {
                achroW += w
                continue
            }
            chromaW += w
            val rad = lch.h * Math.PI / 180
            sinSum += sin(rad) * w
            cosSum += cos(rad) * w
        }

        val total = achroW + chromaW
        if (total == 0.0) return false
        if (chromaW / total < K.MONO_CHROMATIC_COVERAGE_FLOOR) return true
        val mag = sqrt(sinSum * sinSum + cosSum * cosSum) / chromaW
        return mag > K.HUE_CLUSTER_MAGNITUDE_THRESHOLD
    }

    /**
     * Finds a color by OKLab lightness extremity, nudged by coverage when [weights] is given
     * (BACKGROUND_DOMINANCE_WEIGHT). Returns the color and its index.
     */
    fun findColorByPerceptualLightness(
        colors: List<String>,
        weights: List<Double>?,
        findLightest: Boolean,
        excludeIndices: Set<Int>?
    ): Pair<String, Int> {
        var bestIndex = 0
        var bestScore = Double.NEGATIVE_INFINITY

        for (i in colors.indices) {
            if (excludeIndices != null && excludeIndices.contains(i)) continue

            val lab = AetherColor.hexToOklab(colors[i])
            var score = lab.l
            if (!findLightest) score = 1 - lab.l
            if (weights != null && i < weights.size) score += K.BACKGROUND_DOMINANCE_WEIGHT * weights[i]

            if (score > bestScore) {
                bestScore = score
                bestIndex = i
            }
        }
        return colors[bestIndex] to bestIndex
    }

    /** Dark mode: darkest (and most dominant). Light mode: lightest. */
    fun findBackgroundColor(colors: List<String>, weights: List<Double>?, lightMode: Boolean): Pair<String, Int> =
        findColorByPerceptualLightness(colors, weights, lightMode, null)

    /**
     * The foreground, opposite to the background, with at least MIN_FG_BG_CONTRAST if possible.
     * Index -1 means the color was synthesized, so no pool color is locked out.
     */
    fun findForegroundColor(
        colors: List<String>,
        weights: List<Double>?,
        lightMode: Boolean,
        bgColor: String,
        usedIndices: Set<Int>?
    ): Pair<String, Int> {
        val (fgColor, fgIndex) = findColorByPerceptualLightness(colors, weights, !lightMode, usedIndices)

        val contrast = AetherColor.contrastRatio(bgColor, fgColor)
        if (contrast >= K.MIN_FG_BG_CONTRAST) return fgColor to fgIndex

        // Other candidates, best contrast first.
        class Candidate(val index: Int, val contrast: Double)
        val candidates = ArrayList<Candidate>()
        for ((i, c) in colors.withIndex()) {
            if (usedIndices != null && usedIndices.contains(i)) continue
            val cr = AetherColor.contrastRatio(bgColor, c)
            if (cr > contrast) candidates.add(Candidate(i, cr))
        }
        val sorted = candidates.sortedByDescending { it.contrast }

        if (sorted.isNotEmpty() && sorted[0].contrast >= K.MIN_CONTRAST_RATIO) {
            return colors[sorted[0].index] to sorted[0].index
        }

        // Fallback: synthesize a foreground at the contrast extreme.
        val bgLab = AetherColor.hexToOklab(bgColor)
        val fgLab = AetherColor.hexToOklab(fgColor)
        val newL = if (bgLab.l < 0.5) 0.97 else 0.05
        return AetherColor.oklabToHex(fgLab.copy(l = newL)) to -1
    }

    /** Scores a candidate for an ANSI slot. Lower is better. */
    fun calculateColorScore(lch: Oklch, targetHue: Double, lightMode: Boolean): Double {
        val hueScore = calculateHueDistance(lch.h, targetHue) * 2.0

        val chromaScore: Double = when {
            lch.c < K.MIN_CHROMA_FOR_ANSI_MATCH -> 80.0
            lch.c < K.LOW_CHROMA_THRESHOLD -> 40.0
            lch.c < K.IDEAL_CHROMA_MIN -> 15.0
            lch.c <= K.IDEAL_CHROMA_MAX -> 0.0
            else -> (lch.c - K.IDEAL_CHROMA_MAX) * 50
        }

        val idealL = if (lightMode) 0.45 else 0.60

        val lightnessScore: Double = when {
            lch.l < K.TOO_DARK_LIGHTNESS -> (K.TOO_DARK_LIGHTNESS - lch.l) * 200
            lch.l > K.TOO_BRIGHT_LIGHTNESS -> (lch.l - K.TOO_BRIGHT_LIGHTNESS) * 150
            else -> abs(lch.l - idealL) * 20
        }

        return hueScore + chromaScore + lightnessScore
    }

    /** Index of the best pool color for one ANSI hue, skipping [usedIndices]. 0 when none is left. */
    fun findBestColorMatch(targetHue: Double, colorPool: List<String>, usedIndices: Set<Int>, lightMode: Boolean): Int {
        var bestIndex = -1
        var bestScore = Double.POSITIVE_INFINITY

        for (i in colorPool.indices) {
            if (usedIndices.contains(i)) continue
            val lch = AetherColor.hexToOklch(colorPool[i])
            val score = calculateColorScore(lch, targetHue, lightMode)
            if (score < bestScore) {
                bestScore = score
                bestIndex = i
            }
        }
        return if (bestIndex != -1) bestIndex else 0
    }

    /**
     * A distinct "bright" variant for slots 9-14. Mid-lightness bases mostly gain lightness; bases
     * already at L >= 0.78 (yellow) gain chroma instead, otherwise bright yellow would equal yellow.
     */
    fun generateBrightVersion(hex: String): String {
        val lab = AetherColor.hexToOklab(hex)
        val lch = AetherColor.oklabToOklch(lab)

        if (lab.l >= 0.78) {
            val newL = min(0.94, lab.l + 0.04)
            val newC = min(0.32, max(lch.c + 0.04, lch.c * 1.3))
            return AetherColor.oklchToHex(Oklch(newL, newC, lch.h))
        }

        val headroom = 0.92 - lab.l
        val boost = max(0.04, min(K.BRIGHT_COLOR_LIGHTNESS_BOOST, headroom * 0.6))
        val newL = min(0.92, lab.l + boost)
        val newC = min(0.30, lch.c * K.BRIGHT_COLOR_SATURATION_BOOST)

        return AetherColor.oklchToHex(Oklch(newL, newC, lch.h))
    }

    /** Colors sorted by OKLab lightness, darkest first. */
    fun sortColorsByLightness(colors: List<String>): List<ColorLightnessInfo> {
        val result = colors.map {
            val lch = AetherColor.hexToOklch(it)
            ColorLightnessInfo(it, lch.l, lch.h)
        }
        return result.sortedBy { it.lightness }
    }

    /**
     * Global greedy matching of pool colors to the six ANSI slots: at each step the best
     * (slot, color) pair over all unassigned slots wins, so an early slot can't steal a later
     * slot's best match. Entries stay null for slots that found nothing.
     */
    fun findOptimalAnsiAssignment(colorPool: List<String>, usedIndices: Set<Int>, lightMode: Boolean): Array<AnsiAssignment?> {
        class Candidate(val poolIndex: Int, val score: Double)

        val lchPool = colorPool.map { AetherColor.hexToOklch(it) }
        val allScores = ArrayList<List<Candidate>>(6)
        for (a in 0 until 6) {
            val targetHue = K.OKLCH_ANSI_HUES[a]
            val candidates = colorPool.indices.map { i ->
                if (usedIndices.contains(i)) {
                    Candidate(i, Double.POSITIVE_INFINITY)
                } else {
                    Candidate(i, calculateColorScore(lchPool[i], targetHue, lightMode))
                }
            }
            allScores.add(candidates.sortedBy { it.score })
        }

        val assignments = arrayOfNulls<AnsiAssignment>(6)
        val assignedPoolIndices = HashSet<Int>(usedIndices)

        for (round in 0 until 6) {
            var bestAnsi = -1
            var bestPoolIndex = -1
            var bestScore = Double.POSITIVE_INFINITY

            for (a in 0 until 6) {
                if (assignments[a] != null) continue
                for (cand in allScores[a]) {
                    if (assignedPoolIndices.contains(cand.poolIndex)) continue
                    if (cand.score < bestScore) {
                        bestScore = cand.score
                        bestAnsi = a
                        bestPoolIndex = cand.poolIndex
                    }
                    break // first unassigned is the best (the list is sorted)
                }
            }

            if (bestAnsi == -1) break
            assignments[bestAnsi] = AnsiAssignment(bestPoolIndex, bestScore)
            assignedPoolIndices.add(bestPoolIndex)
        }
        return assignments
    }

    // ---------------------------------------------------------------- normalize.go

    /**
     * Makes every ANSI color (slots 1-6) meet WCAG AA against the background by raising lightness in
     * OKLCH where needed. It does not flatten lightness: yellow staying brighter than blue is intended.
     */
    fun normalizeBrightness(palette: Array<String>): Array<String> {
        val p = palette.copyOf()
        for (i in 1..6) {
            if (AetherColor.contrastRatio(p[0], p[i]) < K.MIN_CONTRAST_RATIO) {
                p[i] = PaletteChromatic.boostContrastAgainstBg(p[i], p[0], K.MIN_CONTRAST_RATIO)
                p[i + 8] = generateBrightVersion(p[i])
            }
        }
        return p
    }
}
