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

    /** Whole history spread over the width, newest on the right (what the first version of the graph did). */
    private fun grid(values: FloatArray, count: Int, head: Int, max: Float, cols: Int, rows: Int): ByteArray {
        val out = ByteArray(maxOf(cols * rows, 1))
        val spc = if (cols > 1) (values.size - 1f) / (cols - 1) else 0f
        HalftoneGraph.fill(values, count, head, count - 1f, spc, max, cols, rows, out)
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
        HalftoneGraph.fill(v, 62, 0, 61f, 1f, 100f, 0, 5, ByteArray(0))
        HalftoneGraph.fill(v, 62, 0, 61f, 1f, 100f, 5, 0, ByteArray(0))
        HalftoneGraph.fill(v, 62, 0, 61f, 1f, 100f, 10, 10, ByteArray(3)) // output too small: ignored
        HalftoneGraph.fill(v, 999, 7, 61f, 1f, 100f, 10, 10, ByteArray(100)) // count > ring
        HalftoneGraph.fill(v, 62, 0, Float.NaN, Float.NaN, 100f, 10, 10, ByteArray(100))
        HalftoneGraph.fill(v, 62, 0, 500f, -3f, 100f, 10, 10, ByteArray(100)) // position past the newest sample
    }

    // ---- scrolling ----

    @Test fun samplesPerColumnIsAnEighthOfASecondUnlessHistoryIsTooShort() {
        assertEquals(0.125f, HalftoneGraph.samplesPerCol(70, 62), 1e-6f)
        assertEquals(0.125f, HalftoneGraph.samplesPerCol(489, 62), 1e-6f)
        assertEquals(61f / 599f, HalftoneGraph.samplesPerCol(600, 62), 1e-6f) // 600 columns need slower scroll
        assertEquals(0f, HalftoneGraph.samplesPerCol(1, 62), 0f)
        assertEquals(0f, HalftoneGraph.samplesPerCol(0, 62), 0f)
    }

    @Test fun newestPositionMovesInWholeColumnsAndLagsOneSample() {
        assertEquals(-1f, HalftoneGraph.newestPosition(0, 0.5f), 0f)
        assertEquals(0f, HalftoneGraph.newestPosition(1, 0.9f), 0f)
        assertEquals(8f, HalftoneGraph.newestPosition(10, 0f), 0f) // one sample behind the newest (index 9)
        assertEquals(8.125f, HalftoneGraph.newestPosition(10, 0.13f), 1e-6f)
        assertEquals(8.125f, HalftoneGraph.newestPosition(10, 0.24f), 1e-6f) // same column until 0.25 s
        assertEquals(8.25f, HalftoneGraph.newestPosition(10, 0.25f), 1e-6f)
        assertEquals(8.875f, HalftoneGraph.newestPosition(10, 0.99f), 1e-6f)
        assertEquals(9f, HalftoneGraph.newestPosition(10, 1f), 0f)
        assertEquals(9f, HalftoneGraph.newestPosition(10, 7f), 0f) // never extrapolates
        assertEquals(8f, HalftoneGraph.newestPosition(10, -1f), 0f)
    }

    @Test fun scrollIsContinuousAcrossANewSample() {
        // just before the next sample the right edge is at index 9; right after it (count 11) it is still at 9
        assertEquals(HalftoneGraph.newestPosition(10, 1f), HalftoneGraph.newestPosition(11, 0f), 0f)
    }

    @Test fun contentMovesOneColumnPerStep() {
        val v = FloatArray(62) { (it * 16).toFloat() } // rising ramp
        val cols = 40
        val rows = 12
        val spc = HalftoneGraph.samplesPerCol(cols, 62)
        val a = ByteArray(cols * rows)
        val b = ByteArray(cols * rows)
        HalftoneGraph.fill(v, 62, 0, 40f, spc, 1000f, cols, rows, a)
        HalftoneGraph.fill(v, 62, 0, 40f + spc, spc, 1000f, cols, rows, b)
        // The column at x in the later frame shows the sample position column x+1 showed before, so the line sits on
        // the same row (the dither pattern is tied to the grid cell, so allow one row of difference at the fringe).
        fun lineRow(g: ByteArray, c: Int) = (0 until rows).first { g[it * cols + c].toInt() >= 2 }
        for (c in 2 until cols - 2) assertTrue(Math.abs(lineRow(a, c + 1) - lineRow(b, c)) <= 1)
        // and over a full second (8 steps) the same content has moved 8 columns to the left
        val e = ByteArray(cols * rows)
        HalftoneGraph.fill(v, 62, 0, 41f, spc, 1000f, cols, rows, e)
        for (c in 2 until cols - 10) assertTrue(Math.abs(lineRow(a, c + 8) - lineRow(e, c)) <= 1)
    }

    @Test fun recentMaxLooksOnlyAtTheNewestSamples() {
        val (v, n, h) = ring(8, 1f, 9f, 2f, 3f, 4f)
        assertEquals(4f, recentMax(v, n, h, 1), 0f)
        assertEquals(4f, recentMax(v, n, h, 3), 0f)
        assertEquals(9f, recentMax(v, n, h, 4), 0f)
        assertEquals(9f, recentMax(v, n, h, 99), 0f)
        assertEquals(0f, recentMax(v, n, h, 0), 0f)
        assertEquals(0f, recentMax(v, 0, 0, 5), 0f)
        assertEquals(0f, recentMax(FloatArray(0), 0, 0, 5), 0f)
        // wrapped ring: newest is just before head
        val w = floatArrayOf(50f, 60f, 7f, 8f)
        assertEquals(60f, recentMax(w, 4, 2, 4), 0f)
        assertEquals(8f, recentMax(w, 4, 0, 1), 0f) // head 0: newest is the last slot
    }

    // ---- row layout ----

    @Test fun fullLayoutHasTheReferenceRows() {
        val l = MonitorLayout.choose(276f, 12f)!!
        assertEquals(23, l.rows)
        assertEquals(12f, l.rowPx, 1e-4f)
        assertEquals(0, l.headerRow)
        assertEquals(1, l.headerDividerRow)
        assertEquals(2, l.downLabelRow)
        assertEquals(3, l.downGraphRow)
        assertEquals(12, l.upLabelRow)
        assertEquals(13, l.upGraphRow)
        assertEquals(20, l.footerDividerRow)
        assertEquals(21, l.footerRow)
        assertEquals(8, MonitorLayout.DOWN_GRAPH_ROWS)
        assertEquals(6, MonitorLayout.UP_GRAPH_ROWS)
        assertEquals(0.85f, MonitorLayout.GRAPH_WIDTH_FRACTION, 0f)
        // graphs do not overlap the labels or the footer
        assertTrue(l.downGraphRow + 8 < l.upLabelRow)
        assertTrue(l.upGraphRow + 6 < l.footerDividerRow)
    }

    @Test fun shortWindowDropsFooterThenHeaderThenUpload() {
        val min = 12f
        val noFooter = MonitorLayout.choose(275f, min)!!
        assertEquals(19, noFooter.rows)
        assertTrue(noFooter.showHeader && !noFooter.showFooter && noFooter.showUpload)
        assertEquals(-1, noFooter.footerRow)
        assertEquals(12, noFooter.upLabelRow)

        val noHeader = MonitorLayout.choose(204f, min)!!
        assertEquals(17, noHeader.rows)
        assertTrue(!noHeader.showHeader && !noHeader.showFooter && noHeader.showUpload)
        assertEquals(-1, noHeader.headerRow)
        assertEquals(0, noHeader.downLabelRow)
        assertEquals(1, noHeader.downGraphRow)
        assertEquals(10, noHeader.upLabelRow)

        val downOnly = MonitorLayout.choose(203f, min)!!
        assertEquals(9, downOnly.rows)
        assertTrue(!downOnly.showUpload)
        assertEquals(-1, downOnly.upLabelRow)
        assertTrue(downOnly.rowPx >= min)

        assertEquals(null, MonitorLayout.choose(107f, min))
    }

    @Test fun rowsGrowWithTheWindowAndLayoutNeverUsesRowsBelowTheMinimum() {
        var h = 1f
        while (h < 2000f) {
            val l = MonitorLayout.choose(h, 12f)
            if (l != null) {
                assertTrue(l.rowPx >= 12f)
                assertEquals(h, l.rowPx * l.rows, 1e-2f)
            }
            h += 7f
        }
        assertEquals(null, MonitorLayout.choose(0f, 12f))
        assertEquals(null, MonitorLayout.choose(-5f, 12f))
        assertEquals(null, MonitorLayout.choose(Float.NaN, 12f))
    }

    // ---- dot geometry (spacing from the cell width, like the reference) ----

    @Test fun dotSpacingComesFromTheCellWidthNotTheRowHeight() {
        val graphW = 765f // 85% of a 900 px wide view
        val step = MonitorLayout.dotStep(graphW, 2f)
        assertEquals(graphW / 68f / 1.31f, step, 1e-4f)
        // the row height does not enter at all: the same width gives the same step in any window height
        assertEquals(step, MonitorLayout.dotStep(graphW, 2f), 0f)
    }

    @Test fun aboutEightyNineDotColumnsAtAnyWidth() {
        var w = 300f
        while (w < 4000f) {
            val step = MonitorLayout.dotStep(w, 1f)
            assertEquals("width $w", 89, MonitorLayout.dotCols(w, step, 1024))
            w += 137f
        }
    }

    @Test fun referenceProportionsGiveTwentyOneAndSixteenDotRows() {
        // reference text cell: height is twice the width, so the 8-row and 6-row graphs are 16 and 12 cell widths high
        val graphW = 680f
        val cellW = graphW / 68f
        val rowPx = 2f * cellW
        val step = MonitorLayout.dotStep(graphW, 1f)
        assertEquals(21, MonitorLayout.dotRows(MonitorLayout.DOWN_GRAPH_ROWS * rowPx, step))
        assertEquals(16, MonitorLayout.dotRows(MonitorLayout.UP_GRAPH_ROWS * rowPx, step))
    }

    @Test fun tabletSizedWindowGetsFineDots() {
        // 900 x 400 px: 23 rows of 17.4 px. The old spacing (row height / 1.31) was 13.3 px, now about 8.6 px.
        val rowPx = 400f / 23f
        val step = MonitorLayout.dotStep(900f * 0.85f, 2f)
        assertTrue(step < rowPx / 1.31f * 0.7f)
        assertEquals(89, MonitorLayout.dotCols(765f, step, 1024))
        val down = MonitorLayout.dotRows(8 * rowPx, step)
        val up = MonitorLayout.dotRows(6 * rowPx, step)
        assertTrue("download rows $down", down in 15..17)
        assertTrue("upload rows $up", up in 11..13)
    }

    @Test fun minimumStepKeepsNarrowWindowsFromGettingSubPixelDots() {
        val step = MonitorLayout.dotStep(100f, 2.9f) // 100/68/1.31 = 1.1 px would be too small
        assertEquals(2.9f, step, 0f)
        assertEquals(34, MonitorLayout.dotCols(100f, step, 1024))
    }

    @Test fun dotGeometryIsSafeForBadInput() {
        assertEquals(0, MonitorLayout.dotCols(100f, 0f, 1024))
        assertEquals(0, MonitorLayout.dotCols(100f, -1f, 1024))
        assertEquals(0, MonitorLayout.dotCols(Float.NaN, 5f, 1024))
        assertEquals(0, MonitorLayout.dotRows(100f, 0f))
        assertEquals(0, MonitorLayout.dotRows(-50f, 5f))
        assertEquals(0, MonitorLayout.dotRows(Float.NaN, 5f))
        assertEquals(2.5f, MonitorLayout.dotStep(Float.NaN, 2.5f), 0f)
        assertEquals(10, MonitorLayout.dotCols(10000f, 10f, 10)) // capped
    }

    @Test fun columnCountStaysAboveTheOldCapWhenTheStepIsSmall() {
        // a huge window with a tiny minimum step would have hit the old cap of 480 columns
        assertEquals(700, MonitorLayout.dotCols(7000f, 10f, 1024))
    }

    // ---- footer ----

    private fun text(l: List<TextSeg>) = l.joinToString("") { it.text }

    @Test fun footerColumnsLineUp() {
        val (a, b) = footerLines("1.82 GB", "211.4 MB", "2.3 MB/s", "233 KB/s", "812")
        val t1 = text(a)
        val t2 = text(b)
        assertEquals(t1.indexOf('\u2193'), t2.indexOf('\u2193'))
        assertEquals(t1.indexOf('\u2191'), t2.indexOf('\u2191'))
        assertEquals("total \u2193 1.82 GB   \u2191 211.4 MB  since boot", t1)
        assertEquals("peak  \u2193 2.3 MB/s  \u2191 233 KB/s  812 pkt/s", t2)
    }

    @Test fun footerLeavesOutPacketsWhenUnsupported() {
        val (_, b) = footerLines("1 GB", "2 MB", "3 MB/s", "4 KB/s", null)
        assertTrue(!text(b).contains("pkt"))
        assertTrue(!text(b).contains("--"))
        assertTrue(text(b).trimEnd().endsWith("4 KB/s"))
    }

    @Test fun footerRolesAreAssignedToTheRightParts() {
        val (a, _) = footerLines("1 GB", "2 MB", "3 MB/s", "4 KB/s", "5")
        assertEquals(TextRole.DIM, a.first().role)
        assertEquals(TextRole.DOWN, a.first { it.text.startsWith("\u2193") }.role)
        assertEquals(TextRole.UP, a.first { it.text.contains("\u2191") }.role)
        assertEquals(TextRole.FG, a.first { it.text.startsWith("1 GB") }.role)
    }

    @Test fun tickLabelWithoutUnitIsJustTheNumber() {
        val old = Locale.getDefault()
        Locale.setDefault(Locale.US)
        try {
            val a = axisScaleFor(1500000f)
            assertEquals("2", a.tickLabel(1f, false))
            assertEquals("1", a.tickLabel(0.5f, false))
            assertEquals("0", a.tickLabel(0f, false))
            assertEquals("2 MB/s", a.tickLabel(1f))
        } finally {
            Locale.setDefault(old)
        }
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

    @Test fun packetSamplerReportsUnsupportedOnlyForUnsupportedCounters() {
        val s = PacketRateSampler()
        assertTrue(!s.unsupported)
        s.update(0, -1, -1)
        assertTrue(s.unsupported)
        s.update(1000, -1, -1)
        assertTrue(s.unsupported)
        s.update(2000, 10, 10) // counters appear: first sample, rate still unknown but not "unsupported"
        assertTrue(!s.unsupported)
        assertEquals(-1L, s.update(2000, 10, 10))
        s.update(3000, 5, 5) // counters went backwards: reset, still supported
        assertTrue(!s.unsupported)
        s.update(4000, 5, -1)
        assertTrue(s.unsupported)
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
