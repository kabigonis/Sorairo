package com.kabigonis.sorairo

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale

class HalftoneGridTest {
    private val none = Halftone.NONE.toInt()

    // ---- coverage -> dot level ----

    @Test fun zeroCoverageIsAlwaysEmpty() {
        for (r in 0 until 4) for (c in 0 until 4) assertEquals(-1, Halftone.level(0f, c, r))
    }

    @Test fun fullCoverageIsAlwaysBiggestDot() {
        for (r in 0 until 4) for (c in 0 until 4) assertEquals(3, Halftone.level(1f, c, r))
    }

    @Test fun outOfRangeAndNaNAreSafe() {
        assertEquals(3, Halftone.level(5f, 0, 0))
        assertEquals(-1, Halftone.level(-1f, 0, 0))
        assertEquals(-1, Halftone.level(Float.NaN, 1, 1))
    }

    @Test fun topOfLevelZeroNeverDithers() {
        // coverage 0.125 sits exactly on level 0, so every cell of the tile gets level 0
        for (r in 0 until 4) for (c in 0 until 4) assertEquals(0, Halftone.level(0.125f, c, r))
    }

    @Test fun halfwayBetweenLevelsMixesBothHalfAndHalf() {
        // coverage 0.25 is halfway between level 0 and level 1: 8 of the 16 Bayer cells go up
        val counts = IntArray(4)
        for (r in 0 until 4) for (c in 0 until 4) counts[Halftone.level(0.25f, c, r)]++
        assertEquals(8, counts[0])
        assertEquals(8, counts[1])
    }

    @Test fun averageDotAreaNeverDecreasesWithCoverage() {
        var prev = -1.0
        var t = 0.01f
        while (t <= 1f) {
            var area = 0.0
            for (r in 0 until 4) for (c in 0 until 4) {
                val l = Halftone.level(t, c, r)
                if (l >= 0) area += Halftone.LEVELS[l].toDouble() * Halftone.LEVELS[l]
            }
            assertTrue("area dropped at t=$t", area >= prev - 1e-9)
            prev = area
            t += 0.01f
        }
    }

    @Test fun levelsAndDensityMatchTheReference() {
        assertEquals(listOf(0.2f, 0.5f, 0.85f, 1.32f), Halftone.LEVELS.toList())
        assertEquals(1.31f, Halftone.DENSITY, 0f)
    }

    @Test fun radiusGrowsWithLevel() {
        for (l in 1..3) assertTrue(Halftone.radius(l, 10f) > Halftone.radius(l - 1, 10f))
        assertEquals(0.5f * 10f * 1.31f * 0.6f * 0.2f, Halftone.radius(0, 10f), 1e-5f)
    }

    // ---- Bayer ----

    @Test fun bayerTileUsesEachThresholdOnce() {
        val seen = HashSet<Float>()
        var sum = 0f
        for (r in 0 until 4) for (c in 0 until 4) {
            val t = Halftone.bayerThreshold(c, r)
            assertTrue(t > 0f && t < 1f)
            seen.add(t)
            sum += t
        }
        assertEquals(16, seen.size)
        assertEquals(8f, sum, 1e-4f)
    }

    @Test fun bayerRepeatsEveryFourCells() {
        assertEquals(Halftone.bayerThreshold(1, 2), Halftone.bayerThreshold(5, 6), 0f)
        assertEquals(Halftone.bayerThreshold(3, 3), Halftone.bayerThreshold(-1, -1), 0f)
        assertEquals(0.5f / 16f, Halftone.bayerThreshold(0, 0), 1e-6f)
    }

    // ---- axis scaling ----

    @Test fun niceCeilPicksOneTwoFive() {
        assertEquals(0.5f, niceCeil(0.3f), 1e-6f)
        assertEquals(1f, niceCeil(1f), 0f)
        assertEquals(2f, niceCeil(1.01f), 0f)
        assertEquals(5f, niceCeil(4.2f), 0f)
        assertEquals(5f, niceCeil(5f), 0f)
        assertEquals(10f, niceCeil(7f), 0f)
        assertEquals(200f, niceCeil(120f), 0f)
        assertEquals(1f, niceCeil(0f), 0f)
        assertEquals(1f, niceCeil(Float.NaN), 0f)
        assertEquals(1f, niceCeil(-3f), 0f)
    }

    @Test fun axisScaleCoversPeakWithinReason() {
        var peak = 1f
        while (peak < 5e9f) {
            val s = axisScaleFor(peak)
            assertTrue("max below peak at $peak", s.maxBytes >= peak * 0.9999f)
            assertTrue("max too far above peak at $peak", s.maxBytes <= peak * 2.5f + 1f)
            peak *= 1.37f
        }
    }

    @Test fun axisScaleUnitsAndLabels() {
        val old = Locale.getDefault()
        Locale.setDefault(Locale.US)
        try {
            val a = axisScaleFor(1500000f)
            assertEquals("MB/s", a.unitName)
            assertEquals("2 MB/s", a.tickLabel(1f))
            assertEquals("1 MB/s", a.tickLabel(0.5f))
            assertEquals("0", a.tickLabel(0f))
            assertEquals("1000 KB/s", axisScaleFor(600f * 1024f).tickLabel(1f))
            assertEquals("1 MB/s", axisScaleFor(1040000f).tickLabel(1f)) // 1015 KB would need 2000 KB
            assertEquals("2.5 MB/s", axisScaleFor(4.2f * 1048576f).let { AxisScale(it.maxBytes, it.unitBytes, it.unitName).tickLabel(0.5f) })
            assertEquals("1 KB/s", axisScaleFor(1024f).tickLabel(1f))
        } finally {
            Locale.setDefault(old)
        }
    }

    @Test fun axisScaleSurvivesBadPeaks() {
        assertTrue(axisScaleFor(0f).maxBytes > 0f)
        assertTrue(axisScaleFor(Float.NaN).maxBytes > 0f)
        assertTrue(axisScaleFor(-5f).maxBytes > 0f)
    }

    @Test fun formatSpeedMatchesTheOldFmtSpeed() {
        val old = Locale.getDefault()
        Locale.setDefault(Locale.US)
        try {
            assertEquals("0 B/s", formatSpeed(0))
            assertEquals("1023 B/s", formatSpeed(1023))
            assertEquals("1 KB/s", formatSpeed(1024))
            assertEquals("1023 KB/s", formatSpeed(1024L * 1024 - 1))
            assertEquals("1.0 MB/s", formatSpeed(1024L * 1024))
            assertEquals("2.5 MB/s", formatSpeed((2.5 * 1048576).toLong()))
        } finally {
            Locale.setDefault(old)
        }
    }

    @Test fun windowMaxOnlyLooksAtValidSamples() {
        val v = floatArrayOf(1f, 5f, 3f, 99f)
        assertEquals(5f, windowMax(v, 3), 0f)
        assertEquals(0f, windowMax(v, 0), 0f)
        assertEquals(99f, windowMax(v, 100), 0f)
    }

    // ---- history -> grid ----

    private fun ring(size: Int, vararg samples: Float): Triple<FloatArray, Int, Int> {
        val a = FloatArray(size)
        var head = 0
        for (s in samples) { a[head] = s; head = (head + 1) % size }
        return Triple(a, minOf(samples.size, size), head)
    }

    private fun grid(values: FloatArray, count: Int, head: Int, max: Float, cols: Int, rows: Int): ByteArray {
        val out = ByteArray(maxOf(cols * rows, 1))
        HalftoneGraph.fill(values, count, head, values.size, max, cols, rows, out)
        return out
    }

    private fun filledCount(g: ByteArray, cols: Int, rows: Int) =
        (0 until cols * rows).count { g[it].toInt() != none }

    @Test fun emptyHistoryGivesEmptyGrid() {
        val g = grid(FloatArray(62), 0, 0, 1000f, 40, 10)
        assertEquals(0, filledCount(g, 40, 10))
    }

    @Test fun singleSampleOnlyFillsTheRightmostColumn() {
        val (v, n, h) = ring(62, 500f)
        val g = grid(v, n, h, 1000f, 40, 10)
        for (c in 0 until 39) for (r in 0 until 10) assertEquals(none, g[r * 40 + c].toInt())
        assertTrue((0 until 10).any { g[it * 40 + 39].toInt() != none })
    }

    @Test fun shortHistoryLeavesTheLeftEmpty() {
        val (v, n, h) = ring(62, 100f, 200f, 300f, 400f, 500f)
        val g = grid(v, n, h, 1000f, 62, 10)
        for (c in 0 until 40) for (r in 0 until 10) assertEquals(none, g[r * 62 + c].toInt())
        assertTrue((0 until 10).any { g[it * 62 + 61].toInt() != none })
    }

    @Test fun fullHistoryFillsEveryColumnAndLineRowHasBigDots() {
        val v = FloatArray(62) { 500f }
        val cols = 124
        val rows = 11 // value is half of max, so the line is on row 5
        val g = grid(v, 62, 0, 1000f, cols, rows)
        for (c in 0 until cols) {
            assertTrue("empty column $c", (0 until rows).any { g[it * cols + c].toInt() != none })
            assertTrue("line row too small at $c", g[5 * cols + c] >= 2)
            assertEquals("dots far above the line at $c", none, g[0 * cols + c].toInt())
            assertTrue("bottom row should be small dots at $c", g[(rows - 1) * cols + c] in 0..1)
        }
    }

    @Test fun valueAboveMaxClampsToTopRow() {
        val v = FloatArray(62) { 5000f }
        val g = grid(v, 62, 0, 1000f, 30, 8)
        assertTrue(g[0 * 30 + 15] >= 2)
    }

    @Test fun zeroValueKeepsTheLineAtTheBottom() {
        val v = FloatArray(62)
        val g = grid(v, 62, 0, 1000f, 30, 8)
        assertTrue(g[7 * 30 + 15] >= 2)
        assertEquals(none, g[3 * 30 + 15].toInt())
    }

    @Test fun newestSampleIsOnTheRightEvenWhenTheRingHasWrapped() {
        val size = 62
        val v = FloatArray(size)
        var head = 0
        for (i in 0 until 100) { v[head] = i * 10f; head = (head + 1) % size } // rising, ring wrapped
        val cols = 62
        val rows = 20
        val g = grid(v, size, head, 1000f, cols, rows)
        fun topRow(c: Int) = (0 until rows).first { g[it * cols + c].toInt() >= 2 }
        assertTrue("rising data must end higher (smaller row) on the right", topRow(cols - 1) < topRow(0))
    }

    @Test fun nanNegativeAndZeroMaxDoNotCrash() {
        val v = FloatArray(62) { if (it % 2 == 0) Float.NaN else -5f }
        grid(v, 62, 0, 1000f, 30, 8)
        grid(FloatArray(62) { 10f }, 62, 0, 0f, 30, 8)
        grid(FloatArray(62) { 10f }, 62, 0, Float.NaN, 30, 8)
    }

    @Test fun tinyAndDegenerateGridsDoNotCrash() {
        val v = FloatArray(62) { 10f }
        grid(v, 62, 0, 100f, 1, 1)
        grid(v, 62, 0, 100f, 1, 5)
        grid(v, 62, 0, 100f, 5, 1)
        HalftoneGraph.fill(v, 62, 0, 62, 100f, 0, 5, ByteArray(0))
        HalftoneGraph.fill(v, 62, 0, 62, 100f, 5, 0, ByteArray(0))
        HalftoneGraph.fill(v, 62, 0, 62, 100f, 10, 10, ByteArray(3)) // output too small: ignored
        HalftoneGraph.fill(v, 999, 7, 1, 100f, 10, 10, ByteArray(100)) // count > ring, window < 2
    }

    @Test fun collectPointsReturnsCentresOfTheRequestedLevel() {
        val levels = byteArrayOf(0, 1, 1, -1, 1, 0)
        val out = FloatArray(12)
        val n = HalftoneGraph.collectPoints(levels, 3, 2, 1, 10f, 20f, 4f, out)
        assertEquals(3, n)
        assertEquals(listOf(16f, 22f, 20f, 22f, 16f, 26f), out.take(6))
        assertEquals(0, HalftoneGraph.collectPoints(levels, 3, 2, 3, 0f, 0f, 4f, out))
        assertEquals(0, HalftoneGraph.collectPoints(levels, 0, 2, 1, 0f, 0f, 4f, out))
        // a too-small output buffer stops cleanly
        assertEquals(1, HalftoneGraph.collectPoints(levels, 3, 2, 1, 0f, 0f, 4f, FloatArray(2)))
    }

    // ---- packets per second ----

    @Test fun packetRateNeedsTwoSamples() {
        val s = PacketRateSampler()
        assertEquals(-1L, s.update(1000, 100, 50))
        assertEquals(150L, s.update(2000, 200, 100)) // 100 rx + 50 tx in 1 s
    }

    @Test fun packetRateScalesWithElapsedTime() {
        val s = PacketRateSampler()
        s.update(0, 0, 0)
        assertEquals(500L, s.update(2000, 600, 400)) // 1000 packets over 2 s
    }

    @Test fun packetRateIgnoresCallsThatComeTooSoon() {
        val s = PacketRateSampler()
        s.update(0, 0, 0)
        assertEquals(100L, s.update(1000, 60, 40))
        assertEquals(100L, s.update(1200, 5000, 5000)) // too soon: baseline and rate unchanged
        assertEquals(100L, s.update(2000, 120, 80))
    }

    @Test fun packetRateHandlesUnsupportedResetAndLongGaps() {
        val s = PacketRateSampler()
        assertEquals(-1L, s.update(0, -1, -1))
        s.update(1000, 10, 10)
        assertEquals(30L, s.update(2000, 20, 30))
        assertEquals(-1L, s.update(3000, 5, 5)) // counters went backwards
        assertEquals(10L, s.update(4000, 10, 10))
        assertEquals(-1L, s.update(60000, 500, 500)) // long gap: not a rate
        assertEquals(-1L, s.update(61000, -1, 5)) // unsupported again
        assertEquals(-1L, s.update(500, 1, 1)) // clock went backwards
    }
}
