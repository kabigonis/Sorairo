package com.kabigonis.sorairo

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt

/*
 * Halftone-dot network graph: pure logic (no Android imports, so it runs in JVM unit tests).
 *
 * Ported from ASCII Magic (MIT, Copyright (c) 2026 ASCII Magic (ascii-magic.com)):
 *   - runtime/canvas.js, function paintTone: the four dot sizes (SIZES), the 4x4 Bayer matrix (B4) that
 *     chooses between two neighbouring sizes, the dot-size factor and the dot density of 1.31.
 *   - pieces/network-traffic.js: the layout idea (download graph, upload graph, scale on the right).
 * Repository (from the package.json of the reference zip; not verified online):
 *   https://github.com/kailashsr38/ascii-magic-art
 * See THIRD_PARTY.md for the licence text.
 *
 * What is NOT ported: the piece's simulated numbers. All values come from the real NetGraphHistory.
 */

/** Dot levels, Bayer dithering between levels, and dot geometry. */
internal object Halftone {
    /** Radius factor of each dot level (paintTone SIZES). Level 0 is a speck, level 3 overlaps its neighbours. */
    val LEVELS = floatArrayOf(0.2f, 0.5f, 0.85f, 1.32f)

    /** Dots per cell side (paintTone density). The grid spacing is cellUnit / DENSITY. */
    const val DENSITY = 1.31f

    /** paintTone size 0.51 relative to a full-cell dot of 0.85. */
    const val DOT_SIZE = 0.6f

    const val NONE: Byte = -1

    private val BAYER4 = intArrayOf(0, 8, 2, 10, 12, 4, 14, 6, 3, 11, 1, 9, 15, 7, 13, 5)

    /** Threshold in (0,1) of cell (col,row) in the repeating 4x4 Bayer tile. */
    fun bayerThreshold(col: Int, row: Int): Float = (BAYER4[(row and 3) * 4 + (col and 3)] + 0.5f) / 16f

    /**
     * Dot level for a coverage in 0..1, or -1 for no dot. Coverage is mapped onto the level scale and the
     * fractional part is compared with the Bayer threshold, so a coverage between two levels gives a mix of
     * both in a regular pattern. Same rule as paintTone, except that coverage 0 is always empty (in the
     * original, empty cells are skipped before this step).
     */
    fun level(coverage: Float, col: Int, row: Int): Int {
        if (coverage.isNaN() || coverage <= 0f) return -1
        val t = min(coverage, 1f)
        val n = LEVELS.size
        val x = t * n - 0.5f
        var lvl = floor(x).toInt()
        if (x - lvl > bayerThreshold(col, row)) lvl++
        return if (lvl < 0) -1 else min(lvl, n - 1)
    }

    /** Dot radius in pixels for a level, given the grid step in pixels. */
    fun radius(level: Int, step: Float): Float =
        0.5f * step * DENSITY * DOT_SIZE * LEVELS[level.coerceIn(0, LEVELS.size - 1)]
}

/** Round-number axis scale in the units used by the monitor (1024-based B/s, KB/s, MB/s, like fmtSpeed). */
internal class AxisScale(val maxBytes: Float, val unitBytes: Float, val unitName: String) {
    /** Label for the tick at [frac] of the axis (0 = bottom, 1 = top). */
    fun tickLabel(frac: Float, withUnit: Boolean = true): String {
        if (frac <= 0f) return "0"
        val v = maxBytes * frac / unitBytes
        val whole = abs(v - v.roundToInt()) < 0.05f
        val num = if (whole) "${v.roundToInt()}" else "%.1f".format(v)
        return if (withUnit) "$num $unitName" else num
    }
}

/** Smallest 1, 2, 5 x 10^n that is >= x. Returns 1 for zero, negative or non-finite input. */
internal fun niceCeil(x: Float): Float {
    if (x.isNaN() || x.isInfinite() || x <= 0f) return 1f
    val base = 10.0.pow(floor(log10(x.toDouble())))
    val m = x / base
    val nice = when {
        m <= 1.0000001 -> 1.0
        m <= 2.0000001 -> 2.0
        m <= 5.0000001 -> 5.0
        else -> 10.0
    }
    return (nice * base).toFloat()
}

/** Axis whose top is a round number >= [peakBytesPerSec], in the smallest unit that keeps the number <= 1000. */
internal fun axisScaleFor(peakBytesPerSec: Float): AxisScale {
    val peak = if (peakBytesPerSec.isNaN() || peakBytesPerSec <= 0f) 1f else peakBytesPerSec
    val units = arrayOf(1f to "B/s", 1024f to "KB/s", 1048576f to "MB/s")
    for (i in 0 until units.size - 1) {
        val nice = niceCeil(peak / units[i].first)
        if (nice <= 1000f) return AxisScale(nice * units[i].first, units[i].first, units[i].second)
    }
    val u = units.last()
    return AxisScale(niceCeil(peak / u.first) * u.first, u.first, u.second)
}

/** Same text as MainActivity.fmtSpeed (which delegates here): B/s, KB/s, MB/s with 1024-based steps. */
internal fun formatSpeed(b: Long): String = when {
    b >= 1024 * 1024 -> "%.1f MB/s".format(b / 1048576.0)
    b >= 1024 -> "${b / 1024} KB/s"
    else -> "$b B/s"
}

/** Largest of the first [count] values (the valid part of a NetGraphHistory array). 0 when there are none. */
internal fun windowMax(values: FloatArray, count: Int): Float {
    var m = 0f
    for (i in 0 until count.coerceIn(0, values.size)) if (values[i] > m) m = values[i]
    return m
}

/** Largest of the newest [k] samples of a ring buffer (next write slot [head], [count] valid). 0 when none. */
internal fun recentMax(values: FloatArray, count: Int, head: Int, k: Int): Float {
    val ring = values.size
    if (ring == 0) return 0f
    val n = count.coerceIn(0, ring)
    var m = 0f
    for (i in 1..min(k.coerceAtLeast(0), n)) {
        val v = values[((head - i) % ring + ring) % ring]
        if (v > m) m = v
    }
    return m
}

/** A piece of text and which colour role it is drawn in (see [TextRole]). */
internal class TextSeg(val text: String, val role: Int)

/** Colour roles for monitor text; the view maps them to theme colours. */
internal object TextRole {
    const val DIM = 0
    const val FG = 1
    const val DOWN = 2
    const val UP = 3
}

/**
 * Row layout of the monitor graph, from pieces/network-traffic.js (23 rows): header 1 + divider 1, download label 1,
 * download graph 8, blank 1, upload label 1, upload graph 6, blank 1, divider 1, footer 2. The row height is the
 * window height divided by the row count. A short window drops the footer first, then the header, then the upload graph.
 */
internal class MonitorLayout(
    val rows: Int,
    val rowPx: Float,
    val showHeader: Boolean,
    val showFooter: Boolean,
    val showUpload: Boolean
) {
    private val o = if (showHeader) 2 else 0
    val headerRow = if (showHeader) 0 else -1
    val headerDividerRow = if (showHeader) 1 else -1
    val downLabelRow = o
    val downGraphRow = o + 1
    val upLabelRow = if (showUpload) o + 10 else -1
    val upGraphRow = if (showUpload) o + 11 else -1
    val footerDividerRow = if (showFooter) o + 18 else -1
    val footerRow = if (showFooter) o + 19 else -1

    companion object {
        const val DOWN_GRAPH_ROWS = 8
        const val UP_GRAPH_ROWS = 6
        /** Share of the width taken by the graph; the rest is the axis. */
        const val GRAPH_WIDTH_FRACTION = 0.85f

        /** Text-cell columns across the graph in the reference piece. The dot spacing comes from this, not from the row height. */
        const val GRAPH_CELL_COLS = 68

        /**
         * Dot spacing in pixels: one text cell's width (graph width / [GRAPH_CELL_COLS]) divided by the density, like
         * the reference. Never below [minStepPx], so a very narrow window does not get sub-pixel dots.
         */
        fun dotStep(graphWidthPx: Float, minStepPx: Float): Float {
            val s = graphWidthPx / GRAPH_CELL_COLS / Halftone.DENSITY
            return if (s.isNaN()) minStepPx else max(s, minStepPx)
        }

        /** Dot columns that fit in [graphWidthPx] (89 for any width unless the step hit its minimum). */
        fun dotCols(graphWidthPx: Float, step: Float, maxCols: Int): Int =
            if (step.isNaN() || step <= 0f || graphWidthPx.isNaN()) 0 else floor(graphWidthPx / step).toInt().coerceIn(0, maxCols)

        /** Dot rows for a graph [graphHeightPx] high (rounded, so 8 text rows of a 2:1 cell give 21). */
        fun dotRows(graphHeightPx: Float, step: Float): Int =
            if (step.isNaN() || step <= 0f || graphHeightPx.isNaN()) 0 else Math.round(graphHeightPx / step).coerceAtLeast(0)
        private val STEPS = arrayOf(
            intArrayOf(23, 1, 1, 1), intArrayOf(19, 1, 0, 1), intArrayOf(17, 0, 0, 1), intArrayOf(9, 0, 0, 0)
        )

        /** The fullest layout whose rows are at least [minRowPx] high, or null when even the smallest is too tall. */
        fun choose(heightPx: Float, minRowPx: Float): MonitorLayout? {
            if (heightPx.isNaN() || heightPx <= 0f) return null
            for (st in STEPS) {
                val rowPx = heightPx / st[0]
                if (rowPx >= minRowPx) return MonitorLayout(st[0], rowPx, st[1] == 1, st[2] == 1, st[3] == 1)
            }
            return null
        }
    }
}

/** Turns a ring buffer of samples into a grid of dot levels. */
internal object HalftoneGraph {
    /** Rows above the line over which the edge fades in (the soft fringe above the line). */
    const val EDGE_ABOVE = 1.0f

    /** Coverage of the dim dots far below the line: exactly the top of level 0, so they never dither away. */
    const val FLOOR = 0.125f

    /** How fast the dots shrink with depth below the line, in rows. */
    const val DECAY_ROWS = 2.2f

    /** Coverage of a cell whose centre is [depthRows] below the line (negative = above it). */
    fun coverage(depthRows: Float): Float {
        val edge = ((depthRows + EDGE_ABOVE) / (EDGE_ABOVE + 0.5f)).coerceIn(0f, 1f)
        if (edge <= 0f) return 0f
        var shade = FLOOR + (1f - FLOOR) * exp(-max(depthRows, 0f) / DECAY_ROWS)
        if (shade < FLOOR + 0.01f) shade = FLOOR
        return edge * shade
    }

    /** Catmull-Rom value at fractional sample position [pos] (0 = oldest of [n] samples), never negative. */
    private fun sampleAt(values: FloatArray, ring: Int, oldest: Int, n: Int, pos: Float): Float {
        fun v(k: Int): Float {
            val x = values[(oldest + k.coerceIn(0, n - 1)) % ring]
            return if (x > 0f) x else 0f // also catches NaN
        }
        val i1 = floor(pos).toInt().coerceIn(0, n - 1)
        val t = if (n == 1) 0f else (pos - i1).coerceIn(0f, 1f)
        val p0 = v(i1 - 1)
        val p1 = v(i1)
        val p2 = v(i1 + 1)
        val p3 = v(i1 + 2)
        val r = 0.5f * (2f * p1 + (-p0 + p2) * t + (2f * p0 - 5f * p1 + 4f * p2 - p3) * t * t +
            (-p0 + 3f * p1 - 3f * p2 + p3) * t * t * t)
        return if (r > 0f) r else 0f
    }

    /** The graph scrolls this many columns a second (the reference piece does about 8). */
    const val SCROLL_COLS_PER_SEC = 8f

    /** Samples (seconds) per column: 1/8, or slower if the columns would not fit in the stored history. */
    fun samplesPerCol(cols: Int, historySize: Int): Float =
        if (cols <= 1) 0f else min(1f / SCROLL_COLS_PER_SEC, (historySize - 1).coerceAtLeast(1).toFloat() / (cols - 1))

    /**
     * Sample position shown at the right edge, [elapsedSec] after the newest of [count] samples arrived. The graph
     * lags one sample behind so it only interpolates and never extrapolates, and it moves in whole columns
     * (1/[SCROLL_COLS_PER_SEC] s steps), like the reference. Continuous across a new sample.
     */
    fun newestPosition(count: Int, elapsedSec: Float): Float = when {
        count <= 0 -> -1f
        count == 1 -> 0f
        else -> (count - 2) + floor(elapsedSec.coerceIn(0f, 1f) * SCROLL_COLS_PER_SEC) / SCROLL_COLS_PER_SEC
    }

    /**
     * Fills [out] (row-major, row 0 on top, size >= cols * rows) with a dot level per cell, or Halftone.NONE.
     *
     * [values] is a ring buffer of [values].size slots whose next write slot is [head]; [count] of them are valid.
     * Column c shows the sample position [newestPos] - (cols - 1 - c) * [samplesPerCol]; columns before the oldest
     * sample stay empty, so a short history fills only the right part. [maxValue] is the value at the top row.
     * Safe for empty/short history and tiny grids.
     */
    fun fill(
        values: FloatArray, count: Int, head: Int, newestPos: Float, samplesPerCol: Float,
        maxValue: Float, cols: Int, rows: Int, out: ByteArray
    ) {
        if (cols <= 0 || rows <= 0) return
        val need = cols * rows
        if (out.size < need) return
        java.util.Arrays.fill(out, 0, need, Halftone.NONE)
        val ring = values.size
        val n = count.coerceIn(0, ring)
        if (n == 0 || newestPos.isNaN()) return
        val oldest = ((head - n) % ring + ring) % ring
        val maxV = if (maxValue.isNaN() || maxValue <= 0f) 1f else maxValue
        val spc = if (samplesPerCol.isNaN() || samplesPerCol < 0f) 0f else samplesPerCol
        for (c in 0 until cols) {
            val pos = newestPos - (cols - 1 - c) * spc
            if (pos < -0.001f) continue // before the oldest sample
            val v = min(sampleAt(values, ring, oldest, n, pos.coerceIn(0f, (n - 1).toFloat())), maxV)
            val lineRow = (rows - 1) * (1f - v / maxV)
            for (r in 0 until rows) {
                val lvl = Halftone.level(coverage(r - lineRow), c, r)
                if (lvl >= 0) out[r * cols + c] = lvl.toByte()
            }
        }
    }

    /**
     * Writes x,y pixel centres of every cell with [level] into [out] and returns how many dots were written.
     * Cell (0,0) has its top-left corner at ([originX], [originY]); cells are [step] pixels square.
     */
    fun collectPoints(
        levels: ByteArray, cols: Int, rows: Int, level: Int,
        originX: Float, originY: Float, step: Float, out: FloatArray
    ): Int {
        if (cols <= 0 || rows <= 0 || levels.size < cols * rows) return 0
        var k = 0
        val lv = level.toByte()
        for (r in 0 until rows) for (c in 0 until cols) {
            if (levels[r * cols + c] == lv && k + 2 <= out.size) {
                out[k++] = originX + (c + 0.5f) * step
                out[k++] = originY + (r + 0.5f) * step
            }
        }
        return k / 2
    }
}

/**
 * The two footer lines with their columns aligned (monospace): totals since boot, then peak and packets/s.
 * [pkts] is the packet-rate text (for example "812") or null when the device has no packet counters, in which
 * case the item is left out entirely. Pure so the spacing can be tested.
 */
internal fun footerLines(
    totalRx: String, totalTx: String, peakRx: String, peakTx: String, pkts: String?
): Pair<List<TextSeg>, List<TextSeg>> {
    val w1 = max(totalRx.length, peakRx.length)
    val w2 = max(totalTx.length, peakTx.length)
    val l1 = mutableListOf(
        TextSeg("total ", TextRole.DIM),
        TextSeg("\u2193 ", TextRole.DOWN), TextSeg(totalRx.padEnd(w1), TextRole.FG),
        TextSeg("  \u2191 ", TextRole.UP), TextSeg(totalTx.padEnd(w2), TextRole.FG),
        TextSeg("  since boot", TextRole.DIM)
    )
    val l2 = mutableListOf(
        TextSeg("peak  ", TextRole.DIM),
        TextSeg("\u2193 ", TextRole.DOWN), TextSeg(peakRx.padEnd(w1), TextRole.FG),
        TextSeg("  \u2191 ", TextRole.UP), TextSeg(peakTx.padEnd(w2), TextRole.FG)
    )
    if (pkts != null) {
        l2.add(TextSeg("  ", TextRole.DIM))
        l2.add(TextSeg(pkts, TextRole.FG))
        l2.add(TextSeg(" pkt/s", TextRole.DIM))
    }
    return l1 to l2
}

/**
 * Packets per second from the cumulative TrafficStats packet counters (rx + tx).
 * Returns -1 while unknown: counters unsupported, first sample, counter reset, or a gap too long to be a rate.
 */
internal class PacketRateSampler {
    private var hasBase = false
    private var lastT = 0L
    private var lastRx = 0L
    private var lastTx = 0L
    private var rate = -1L

    /** True while the counters report TrafficStats.UNSUPPORTED (-1): the device has no packet counters at all. */
    var unsupported = false
        private set

    fun update(nowMs: Long, rx: Long, tx: Long): Long {
        if (rx < 0L || tx < 0L) { // TrafficStats.UNSUPPORTED
            hasBase = false
            rate = -1L
            unsupported = true
            return -1L
        }
        unsupported = false
        if (!hasBase) return rebase(nowMs, rx, tx)
        val dt = nowMs - lastT
        if (dt < 0L || rx < lastRx || tx < lastTx || dt > MAX_INTERVAL_MS) return rebase(nowMs, rx, tx)
        if (dt < MIN_INTERVAL_MS) return rate // called again too soon: keep the baseline, repeat the last rate
        rate = ((rx - lastRx) + (tx - lastTx)) * 1000L / dt
        lastT = nowMs
        lastRx = rx
        lastTx = tx
        return rate
    }

    private fun rebase(nowMs: Long, rx: Long, tx: Long): Long {
        hasBase = true
        lastT = nowMs
        lastRx = rx
        lastTx = tx
        rate = -1L
        return -1L
    }

    companion object {
        const val MIN_INTERVAL_MS = 800L
        const val MAX_INTERVAL_MS = 5000L
    }
}
