/*
 * Kotlin port of Aether's internal/extraction/median_cut.go and dominant.go
 * (OKLab median-cut quantization, chroma boost, dominant color weights).
 *
 * Original: https://github.com/omacom/aether (MIT License, Copyright (c) 2026 omacom).
 * See THIRD_PARTY.md for the full licence text.
 *
 * Deliberate differences from the Go original:
 *  - Go's sort.Slice is not stable (it is a pattern-defeating quicksort, insertion sort only up to
 *    12 elements). Kotlin's sorts are stable. Colors that tie on the split axis, or buckets that
 *    tie on pixel count, are therefore ordered by input position instead of Go's arbitrary order.
 *    Ties are rare with real photos (every value is a double) and the results stay equivalent.
 *  - Go's math.Cbrt vs Math.cbrt (see AetherColor).
 */
package com.kabigonis.sorairo.palette

import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/** A group of colors in OKLab for median-cut, with the min/max of each axis. */
internal class OklabBucket(val colors: MutableList<Oklab>) {
    /** ranges[axis] = [min, max]; axis 0 = L, 1 = a, 2 = b. */
    val ranges: Array<DoubleArray> = Array(3) { DoubleArray(2) }

    init {
        computeRanges()
    }

    private fun computeRanges() {
        if (colors.isEmpty()) return
        val first = colors[0]
        ranges[0][0] = first.l; ranges[0][1] = first.l
        ranges[1][0] = first.a; ranges[1][1] = first.a
        ranges[2][0] = first.b; ranges[2][1] = first.b
        for (c in colors) {
            for (ch in 0 until 3) {
                val v = axisValue(c, ch)
                if (v < ranges[ch][0]) ranges[ch][0] = v
                if (v > ranges[ch][1]) ranges[ch][1] = v
            }
        }
    }

    private fun axisRange(axis: Int): Double = ranges[axis][1] - ranges[axis][0]

    /** Widest axis; lightness counts 1.2x because lightness differences are the most visible. */
    fun longestAxis(): Int {
        val lRange = axisRange(0) * 1.2
        val aRange = axisRange(1)
        val bRange = axisRange(2)
        if (lRange >= aRange && lRange >= bRange) return 0
        if (aRange >= bRange) return 1
        return 2
    }

    /** Splits at the median of the longest axis. Sorts [colors] in place, like Go. */
    fun split(): Pair<OklabBucket, OklabBucket> {
        val axis = longestAxis()
        colors.sortWith(Comparator { x, y ->
            val vx = axisValue(x, axis)
            val vy = axisValue(y, axis)
            if (vx < vy) -1 else if (vx > vy) 1 else 0
        })
        val mid = colors.size / 2
        val left = ArrayList(colors.subList(0, mid))
        val right = ArrayList(colors.subList(mid, colors.size))
        return OklabBucket(left) to OklabBucket(right)
    }

    /** Average in OKLab, and the number of colors. */
    fun averageColor(): Pair<Oklab, Int> {
        val count = colors.size
        if (count == 0) return Oklab(0.0, 0.0, 0.0) to 0
        var lSum = 0.0
        var aSum = 0.0
        var bSum = 0.0
        for (c in colors) {
            lSum += c.l
            aSum += c.a
            bSum += c.b
        }
        val n = count.toDouble()
        return Oklab(lSum / n, aSum / n, bSum / n) to count
    }

    fun volume(): Double = axisRange(0) * axisRange(1) * axisRange(2) * colors.size.toDouble()

    companion object {
        fun axisValue(c: Oklab, axis: Int): Double = when (axis) {
            0 -> c.l
            1 -> c.a
            else -> c.b
        }
    }
}

/** An average color (hex) and how many pixels it stands for. */
internal data class ColorEntry(val hex: String, val count: Int)

/** Dominant colors (uppercase hex) with pixel counts, both sorted by count descending. */
internal class DominantColors(val hex: List<String>, val counts: List<Int>)

/** A dominant color with its share of the sampled pixels, in whole percent (the list sums to 100). */
internal data class WeightedColor(val hex: String, val weight: Int)

internal object MedianCut {

    /**
     * Median-cut in OKLab: repeatedly splits the bucket with the largest perceptual volume until
     * [numColors] buckets exist. Returns average colors as hex with pixel counts.
     */
    fun medianCut(colors: List<Oklab>, numColors: Int): List<ColorEntry> {
        if (colors.isEmpty()) return emptyList()
        if (colors.size <= numColors) return deduplicate(colors)

        val buckets = ArrayList<OklabBucket>()
        buckets.add(OklabBucket(ArrayList(colors)))

        while (buckets.size < numColors) {
            val splitIdx = findLargestSplittable(buckets)
            if (splitIdx == -1) break
            val (left, right) = buckets[splitIdx].split()
            buckets.removeAt(splitIdx)
            buckets.add(splitIdx, left)
            buckets.add(splitIdx + 1, right)
        }

        val result = ArrayList<ColorEntry>()
        for (bucket in buckets) {
            val (avg, count) = bucket.averageColor()
            if (count > 0) result.add(ColorEntry(AetherColor.oklabToHex(avg), count))
        }
        return result
    }

    /**
     * The OKLab median-cut pipeline on already-sampled pixels (alpha already filtered).
     * Throws [PaletteException] when there are fewer than MIN_PIXELS_TO_SAMPLE / 10 pixels.
     */
    fun extractDominantColorsFromPixels(pixels: List<Rgb>, numColors: Int): DominantColors {
        if (pixels.size < PaletteConstants.MIN_PIXELS_TO_SAMPLE / 10) {
            throw PaletteException("not enough pixels to extract colors")
        }
        val oklab = ArrayList<Oklab>(pixels.size)
        for (px in pixels) oklab.add(AetherColor.rgbToOklab(px))

        val boosted = boostChromaticPixels(oklab)
        val quantized = medianCut(boosted, numColors)
        if (quantized.isEmpty()) throw PaletteException("no colors extracted from image")

        val sorted = quantized.sortedByDescending { it.count }
        return DominantColors(
            sorted.map { it.hex.uppercase() },
            sorted.map { it.count }
        )
    }

    /**
     * Duplicates pixels with high OKLCH chroma so colorful regions keep their influence next to
     * large uniform backgrounds. One extra copy just above the threshold, ramping linearly to
     * CHROMA_BOOST_MAX_EXTRA for the most vivid pixels.
     */
    fun boostChromaticPixels(pixels: List<Oklab>): List<Oklab> {
        val result = ArrayList<Oklab>(pixels.size * 2)
        for (px in pixels) {
            result.add(px)
            val chroma = sqrt(px.a * px.a + px.b * px.b)
            if (chroma <= PaletteConstants.CHROMA_BOOST_THRESHOLD) continue

            val t = (chroma - PaletteConstants.CHROMA_BOOST_THRESHOLD) / PaletteConstants.CHROMA_BOOST_RAMP_CHROMA
            val extra = max(
                1,
                min(
                    AetherColor.goRound(t * PaletteConstants.CHROMA_BOOST_MAX_EXTRA.toDouble()).toInt(),
                    PaletteConstants.CHROMA_BOOST_MAX_EXTRA
                )
            )
            for (j in 0 until extra) result.add(px)
        }
        return result
    }

    /** Removes near-duplicates (OKLab distance under 0.01), keeping the first of each. */
    private fun deduplicate(colors: List<Oklab>): List<ColorEntry> {
        val unique = ArrayList<ColorEntry>()
        val threshold = 0.01
        for (c in colors) {
            var isDuplicate = false
            for (u in unique) {
                val uLab = AetherColor.hexToOklab(u.hex)
                if (AetherColor.oklabDistance(c, uLab) < threshold) {
                    isDuplicate = true
                    break
                }
            }
            if (!isDuplicate) unique.add(ColorEntry(AetherColor.oklabToHex(c), 1))
        }
        return unique
    }

    /** Index of the bucket with the largest volume that holds more than one color, or -1. */
    private fun findLargestSplittable(buckets: List<OklabBucket>): Int {
        var maxVolume = 0.0
        var maxIndex = -1
        for ((i, bucket) in buckets.withIndex()) {
            if (bucket.colors.size > 1) {
                val volume = bucket.volume()
                if (volume > maxVolume) {
                    maxVolume = volume
                    maxIndex = i
                }
            }
        }
        return maxIndex
    }

    // ---------------------------------------------------------------- dominant.go

    /** OKLab distance under which two median-cut buckets count as the same color. */
    private const val DOMINANT_MERGE_DISTANCE = 0.02

    /**
     * Up to [max] dominant colors by real coverage (no chroma boost), most covering first.
     * Whole-percent weights sum to 100 by largest remainder. Throws [PaletteException] for no
     * pixels or max < 1.
     */
    fun dominantColorWeights(pixels: List<Rgb>, max: Int): List<WeightedColor> {
        if (pixels.isEmpty()) throw PaletteException("no pixels to analyze")
        if (max < 1) throw PaletteException("max must be at least 1")

        val oklab = pixels.map { AetherColor.rgbToOklab(it) }
        var entries = medianCut(oklab, max)
        if (entries.isEmpty()) throw PaletteException("no colors extracted from image")
        entries = mergeSimilarEntries(entries)
        entries = entries.sortedByDescending { it.count }

        val total = entries.sumOf { it.count }
        if (total == 0) throw PaletteException("no colors extracted from image")

        // Largest remainder: floor each share, then give the leftover points to the largest
        // fractional parts.
        val weights = IntArray(entries.size)
        val remainders = IntArray(entries.size)
        var assigned = 0
        for ((i, e) in entries.withIndex()) {
            weights[i] = e.count * 100 / total
            remainders[i] = e.count * 100 % total
            assigned += weights[i]
        }
        val order = entries.indices.sortedByDescending { remainders[it] }
        for (k in 0 until 100 - assigned) {
            weights[order[k % order.size]]++
        }
        return entries.mapIndexed { i, e -> WeightedColor(e.hex.lowercase(), weights[i]) }
    }

    /** Folds each entry into the first larger entry within DOMINANT_MERGE_DISTANCE and adds counts. */
    private fun mergeSimilarEntries(entries: List<ColorEntry>): List<ColorEntry> {
        val sorted = entries.sortedByDescending { it.count }
        val merged = ArrayList<ColorEntry>()
        for (e in sorted) {
            val lab = AetherColor.hexToOklab(e.hex)
            var found = false
            for (i in merged.indices) {
                if (AetherColor.oklabDistance(lab, AetherColor.hexToOklab(merged[i].hex)) < DOMINANT_MERGE_DISTANCE) {
                    merged[i] = ColorEntry(merged[i].hex, merged[i].count + e.count)
                    found = true
                    break
                }
            }
            if (!found) merged.add(e)
        }
        return merged
    }
}
