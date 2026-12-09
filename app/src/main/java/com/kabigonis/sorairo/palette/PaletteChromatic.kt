/*
 * Kotlin port of Aether's internal/extraction/palette_chromatic.go: the default chromatic path,
 * including normalizeChromaticAccents, the pass that keeps accents inside the hues the wallpaper
 * really contains (no invented hues).
 *
 * Original: https://github.com/omacom/aether (MIT License, Copyright (c) 2026 omacom).
 * See THIRD_PARTY.md for the full licence text.
 *
 * A palette is an Array<String> of 16 hex colors in Aether's slot order:
 * 0 background, 1-6 red/green/yellow/blue/magenta/cyan, 7 foreground, 8 comment (dim),
 * 9-14 bright variants of 1-6, 15 bright foreground. Unset slots are "" (Go's zero value).
 */
package com.kabigonis.sorairo.palette

import com.kabigonis.sorairo.palette.PaletteConstants as K
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/** A populated band of the image's coverage-weighted hue histogram. */
internal class HueCluster(val hue: Double, val coverage: Double)

internal object PaletteChromatic {

    fun emptyPalette(): Array<String> = Array(16) { "" }

    /**
     * Fills slots 0 (bg), 7 (fg) and 1-6 (ANSI) from image colors. Slots 8 and 9-15 stay empty
     * (finalizePalette fills them). Slots 1-6 are taken verbatim from the image's best matches.
     * [weights] (aligned with [dominantColors], or null) biases bg/fg toward colors covering more
     * of the image.
     */
    fun extractChromaticHues(dominantColors: List<String>, weights: List<Double>?, lightMode: Boolean): Array<String> {
        val topCount = min(12, dominantColors.size)
        val topColors = dominantColors.subList(0, topCount)
        val topWeights = weights?.take(topCount)

        var (bgColor, bgIndex) = PaletteAnalysis.findBackgroundColor(topColors, topWeights, lightMode)
        bgColor = synthesizeBgIfTooMid(bgColor, lightMode)
        val usedIndices = HashSet<Int>()
        usedIndices.add(bgIndex)

        val (fgColor, fgIndex) = PaletteAnalysis.findForegroundColor(dominantColors, weights, lightMode, bgColor, usedIndices)
        if (fgIndex >= 0) usedIndices.add(fgIndex)

        val palette = emptyPalette()
        palette[0] = bgColor
        palette[7] = fgColor

        val assignments = PaletteAnalysis.findOptimalAnsiAssignment(dominantColors, usedIndices, lightMode)
        for (i in 0 until 6) {
            val assignment = assignments[i]
                ?: throw PaletteException("not enough distinct colors to fill the six ANSI slots")
            palette[i + 1] = dominantColors[assignment.poolIndex]
            usedIndices.add(assignment.poolIndex)
        }
        return palette
    }

    /**
     * Replaces a mid-lightness image background with an OKLCH color at a sane lightness, keeping
     * the hue. Without this, images with no truly dark (or light) pixels give muddy backgrounds.
     */
    fun synthesizeBgIfTooMid(bgColor: String, lightMode: Boolean): String {
        val lch = AetherColor.hexToOklch(bgColor)
        if (lightMode) {
            if (lch.l >= 0.85) return bgColor
            return AetherColor.oklchToHex(Oklch(0.94, min(lch.c, 0.04), lch.h))
        }
        if (lch.l <= 0.20) return bgColor
        return AetherColor.oklchToHex(Oklch(0.12, min(lch.c, 0.05), lch.h))
    }

    /**
     * The default ("normal" mode) chromatic palette: image-derived hues, optimal ANSI assignment,
     * contrast-aware bg/fg, accents normalized to the image's own hue gamut, then slots 8 and 9-15
     * derived and AA contrast enforced.
     */
    fun generateChromaticPalette(dominantColors: List<String>, weights: List<Double>?, lightMode: Boolean): Array<String> {
        val palette = extractChromaticHues(dominantColors, weights, lightMode)
        normalizeChromaticAccents(palette, dominantColors, weights, lightMode)
        PaletteModes.finalizePalette(palette)
        return palette
    }

    /**
     * Bins the chromatic dominant colors into a coverage-weighted histogram of twelve 30-degree hue
     * bands and returns the bands carrying at least MIN_ACCENT_HUE_SUPPORT of the frame. Only these
     * hues may be used by an accent. [weights] may be null (equal weighting).
     */
    fun supportedHueClusters(dominantColors: List<String>, weights: List<Double>?): List<HueCluster> {
        val bins = 12
        val binW = DoubleArray(bins)
        val binSin = DoubleArray(bins)
        val binCos = DoubleArray(bins)
        for ((k, c) in dominantColors.withIndex()) {
            val lch = AetherColor.hexToOklch(c)
            if (lch.c < K.ACCENT_SUPPORT_CHROMA) continue
            var w = 1.0 / dominantColors.size.toDouble()
            if (weights != null && k < weights.size) w = weights[k]
            var b = (lch.h / 30).toInt() % bins
            if (b < 0) b += bins
            val rad = lch.h * Math.PI / 180
            binW[b] += w
            binSin[b] += sin(rad) * w
            binCos[b] += cos(rad) * w
        }
        val out = ArrayList<HueCluster>()
        for (b in 0 until bins) {
            if (binW[b] >= K.MIN_ACCENT_HUE_SUPPORT) {
                val h = (atan2(binSin[b], binCos[b]) * 180 / Math.PI + 360) % 360
                out.add(HueCluster(h, binW[b]))
            }
        }
        return out
    }

    /** The supported-cluster hue closest to [target]; the flag is false when there is no cluster. */
    fun nearestClusterHue(target: Double, clusters: List<HueCluster>): Pair<Double, Boolean> {
        var best = Double.POSITIVE_INFINITY
        var bestHue = 0.0
        for (c in clusters) {
            val d = PaletteAnalysis.calculateHueDistance(target, c.hue)
            if (d < best) {
                best = d
                bestHue = c.hue
            }
        }
        return bestHue to clusters.isNotEmpty()
    }

    /**
     * Keeps the image-derived accents (slots 1-6) inside the image's actual hue gamut, in place:
     *  - an accent whose hue lands in a populated cluster is kept;
     *  - an accent that is near-gray, or whose hue has no coverage support (a minority hue), is
     *    folded to the nearest supported cluster hue, so a warm image's "blue" and "cyan" slots
     *    become warm in-family accents instead of an invented cool color;
     *  - if the image has no supported chromatic cluster, near-gray slots stay neutral;
     *  - chroma is lifted toward the image's salient saturation so accents pop;
     *  - near-identical accents are separated by lightness only.
     * Multi-hue wallpapers, where every slot lands in a real cluster, are left untouched.
     */
    fun normalizeChromaticAccents(p: Array<String>, dominantColors: List<String>, weights: List<Double>?, lightMode: Boolean) {
        val target = PaletteModes.clampF(
            PaletteMonochrome.salientChroma(dominantColors) * 0.85,
            K.ACCENT_CHROMA_FLOOR,
            K.ACCENT_CHROMA_CEIL
        )
        val clusters = supportedHueClusters(dominantColors, weights)

        for (i in 1..6) {
            var lch = AetherColor.hexToOklch(p[i])
            val grayPick = lch.c < K.NEAR_ACHROMATIC_CHROMA
            var supported = false
            for (cl in clusters) {
                if (PaletteAnalysis.calculateHueDistance(lch.h, cl.hue) <= K.HUE_SUPPORT_TOL) {
                    supported = true
                    break
                }
            }
            if (grayPick || !supported) {
                val (h, ok) = nearestClusterHue(K.OKLCH_ANSI_HUES[i - 1], clusters)
                if (ok) {
                    lch = lch.copy(h = h) // fold into the wallpaper's nearest real hue cluster
                } else if (grayPick) {
                    lch = lch.copy(c = 0.0) // no chromatic content at all: stay neutral
                }
            }
            if (lch.c > 0 && lch.c < target) lch = lch.copy(c = target)
            p[i] = AetherColor.oklchToHex(lch)
        }

        // Lightness-only distinctness pass: nudge a colliding accent away from its peer.
        for (i in 1..6) {
            for (j in i + 1..6) {
                if (AetherColor.oklabDistance(AetherColor.hexToOklab(p[i]), AetherColor.hexToOklab(p[j])) < K.ACCENT_MIN_DELTA_E) {
                    var lch = AetherColor.hexToOklch(p[j])
                    lch = if (lightMode) {
                        lch.copy(l = PaletteModes.clampF(lch.l - 0.10, 0.20, 0.85))
                    } else {
                        lch.copy(l = PaletteModes.clampF(lch.l + 0.10, 0.30, 0.92))
                    }
                    p[j] = AetherColor.oklchToHex(lch)
                }
            }
        }
    }

    /** A gray, slightly tinted color for comments (slot 8) with enough contrast against [bgColor]. */
    fun generateCommentColor(bgColor: String): String {
        val bgLab = AetherColor.hexToOklab(bgColor)
        val bgLch = AetherColor.oklabToOklch(bgLab)

        var targetL = if (bgLab.l < 0.5) min(1.0, bgLab.l + 0.30) else max(0.0, bgLab.l - 0.30)

        val commentChroma = 0.01
        var commentColor = AetherColor.oklchToHex(Oklch(targetL, commentChroma, bgLch.h))

        var contrast = AetherColor.contrastRatio(bgColor, commentColor)
        if (contrast < K.MIN_COMMENT_CONTRAST) {
            val step = 0.05
            if (bgLab.l < 0.5) {
                while (targetL < 0.95 && contrast < K.MIN_COMMENT_CONTRAST) {
                    targetL += step
                    commentColor = AetherColor.oklchToHex(Oklch(targetL, commentChroma, bgLch.h))
                    contrast = AetherColor.contrastRatio(bgColor, commentColor)
                }
            } else {
                while (targetL > 0.05 && contrast < K.MIN_COMMENT_CONTRAST) {
                    targetL -= step
                    commentColor = AetherColor.oklchToHex(Oklch(targetL, commentChroma, bgLch.h))
                    contrast = AetherColor.contrastRatio(bgColor, commentColor)
                }
            }
        }
        return commentColor
    }

    /** Steps a color's OKLab lightness until it meets [targetRatio] against the background, keeping hue and chroma. */
    fun boostContrastAgainstBg(hex: String, bgColor: String, targetRatio: Double): String {
        val lab = AetherColor.hexToOklab(hex)
        var lch = AetherColor.oklabToOklch(lab)
        val bgLab = AetherColor.hexToOklab(bgColor)

        val step = 0.03
        if (bgLab.l < 0.5) {
            while (lch.l < 0.95) {
                lch = lch.copy(l = lch.l + step)
                val candidate = AetherColor.oklchToHex(lch)
                if (AetherColor.contrastRatio(bgColor, candidate) >= targetRatio) return candidate
            }
        } else {
            while (lch.l > 0.05) {
                lch = lch.copy(l = lch.l - step)
                val candidate = AetherColor.oklchToHex(lch)
                if (AetherColor.contrastRatio(bgColor, candidate) >= targetRatio) return candidate
            }
        }
        return AetherColor.oklchToHex(lch)
    }
}
