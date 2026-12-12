package com.kabigonis.sorairo

import android.content.Context
import android.content.ContextWrapper
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.os.SystemClock
import android.util.Log
import android.view.View
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner

// Network graph views and bar helper.
//
// NetGraphView draws the halftone-dot graph. The look (dot sizes, Bayer dithering, graph layout with a scale on
// the right) is ported from ASCII Magic, MIT, Copyright (c) 2026 ASCII Magic (ascii-magic.com):
//   runtime/canvas.js (paintTone) and pieces/network-traffic.js
//   https://github.com/kailashsr38/ascii-magic-art  (URL from the package.json of the reference zip)
// The maths lives in HalftoneGrid.kt; see THIRD_PARTY.md for the licence. All numbers come from NetGraphHistory.

fun bar(pct: Int, width: Int = 12): String {
    val f = (pct.coerceIn(0, 100) * width + 50) / 100
    return "█".repeat(f) + "░".repeat(width - f)
}

class NetGraphHistory {
    val size = 62
    val down = FloatArray(size)
    val up = FloatArray(size)
    var count = 0
        private set
    var head = 0
        private set
    var peak = 1024f
        private set
    var lastPushT = 0L
        private set
    var lastDown = 0f
        private set
    var lastUp = 0f
        private set

    fun push(downBps: Float, upBps: Float, now: Long) {
        lastDown += 0.4f * (downBps.coerceAtLeast(0f) - lastDown)
        lastUp += 0.4f * (upBps.coerceAtLeast(0f) - lastUp)
        down[head] = lastDown
        up[head] = lastUp
        head = (head + 1) % size
        if (count < size) count++
        lastPushT = now

        var m = 0f
        for (i in 0 until count) {
            if (down[i] > m) m = down[i]
            if (up[i] > m) m = up[i]
        }
        peak = maxOf(m, 1024f, peak * 0.97f)
    }
}

/**
 * The whole network page, drawn on one canvas in the proportions of the reference piece (23 rows, see
 * [MonitorLayout]): header, download graph, upload graph, footer. Graphs are halftone dots (big on the line, small
 * and dim below it); the graph takes 85% of the width and the axis (a line and three labels) the rest.
 *
 * Colours: [setColors] (dim text/grid, download, upload) and [setForeground] come from the theme.
 * Sizes: the row height follows the view height, text follows the row height; [setMetrics] only supplies the dp
 * size (UI scale included) used for the minimum row height and the text cap.
 * Text: [setInfo] (header and footer content, real data from MonitorPanel.kt).
 *
 * Animation: while the view is shown, its window is visible and the activity is resumed, it redraws about 15 times
 * a second (FRAME_MS) and scrolls 8 columns a second, interpolating between the 1 Hz history samples. It stops
 * otherwise. Sampling stays in MainActivity (1 Hz). Per frame the dot grid is rebuilt only when the scroll moved by
 * a column or a sample arrived; buffers are allocated on size change, strings only when a sample arrives or the
 * axis changes. [lastDotCount] is the number of dots drawn in the last frame.
 */
class NetGraphView(
    context: Context,
    private val history: NetGraphHistory
) : View(context) {
    private val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1f
    }
    private val dividerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1f
    }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Typeface.MONOSPACE }
    private val dotPaints = Array(2) {
        Array(LEVEL_COUNT) {
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeCap = Paint.Cap.ROUND
            }
        }
    }
    private val seriesColor = intArrayOf(Color.WHITE, Color.WHITE)
    private var dimColor = Color.GRAY
    private var fgColor = Color.WHITE

    // header and footer content
    private var headerName = ""
    private var headerIp = ""
    private var headerRight = ""
    private var footer1: List<TextSeg> = emptyList()
    private var footer2: List<TextSeg> = emptyList()

    private var dpPx = resources.displayMetrics.density

    // layout (pixels)
    private var layout: MonitorLayout? = null
    private var rowPx = 0f
    private var textPx = 0f
    private var charW = 0f
    private var step = 0f
    private var cols = 0
    private var samplesPerCol = 0f
    private var graphLineX = 0f
    private var showUnit = true
    private var showTicks = true
    private var panelCount = 0
    private val panelRows = IntArray(2)
    private val panelTop = FloatArray(2)

    // buffers, reallocated only when the grid gets bigger
    private var capacity = 0
    private var levels = arrayOf(ByteArray(0), ByteArray(0))
    private var points = Array(2) { Array(LEVEL_COUNT) { FloatArray(0) } }
    private val pointCount = Array(2) { IntArray(LEVEL_COUNT) }
    private val rateText = arrayOf("--", "--")
    private val ticks = Array(2) { arrayOf("", "", "") }
    private val tickScaleMax = floatArrayOf(-1f, -1f)

    private var dirty = true
    private var builtPushT = -1L
    private var builtNewest = Float.NaN

    var lastDotCount = 0
        private set

    // animation
    private var resumed = true
    private var animating = false
    private var lifecycle: Lifecycle? = null
    private val lifecycleObserver = object : LifecycleEventObserver {
        override fun onStateChanged(source: LifecycleOwner, event: Lifecycle.Event) {
            when (event) {
                Lifecycle.Event.ON_RESUME -> { resumed = true; updateAnimation() }
                Lifecycle.Event.ON_PAUSE -> { resumed = false; updateAnimation() }
                else -> Unit
            }
        }
    }
    private val frameTick = object : Runnable {
        override fun run() {
            if (!animating) return
            invalidate()
            postDelayed(this, FRAME_MS)
        }
    }

    // frame statistics, logged every STAT_MS (adb logcat -s NetGraph)
    private var statStart = 0L
    private var statFrames = 0
    private var statBuilds = 0
    private var statBuildNs = 0L
    private var statDrawNs = 0L

    fun setColors(grid: Int, d: Int, u: Int) {
        dimColor = grid
        seriesColor[0] = d
        seriesColor[1] = u
        gridPaint.color = grid
        dividerPaint.color = (grid and 0x00FFFFFF) or (0x80 shl 24)
        for (s in 0..1) for (l in 0 until LEVEL_COUNT) {
            dotPaints[s][l].color = (seriesColor[s] and 0x00FFFFFF) or (LEVEL_ALPHA[l] shl 24)
        }
        invalidate()
    }

    /** Bright colour for numbers (rates, totals, network name). */
    fun setForeground(fg: Int) {
        fgColor = fg
        invalidate()
    }

    /** [dpPx]: pixels per dp including the UI scale. Optional; without it the view uses plain density. */
    fun setMetrics(dpPx: Float) {
        this.dpPx = dpPx.coerceAtLeast(0.5f)
        dirty = true
        invalidate()
    }

    /** Header (left: network name and IP, right: link speed and band) and the two footer lines. */
    internal fun setInfo(name: String, ip: String, right: String, line1: List<TextSeg>, line2: List<TextSeg>) {
        headerName = name
        headerIp = ip
        headerRight = right
        footer1 = line1
        footer2 = line2
        invalidate()
    }

    // ---- animation control ----

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        var c: Context? = context
        while (c != null && c !is LifecycleOwner && c is ContextWrapper) c = c.baseContext
        lifecycle = (c as? LifecycleOwner)?.lifecycle
        lifecycle?.let {
            resumed = it.currentState.isAtLeast(Lifecycle.State.RESUMED)
            it.addObserver(lifecycleObserver)
        }
        updateAnimation()
    }

    override fun onDetachedFromWindow() {
        lifecycle?.removeObserver(lifecycleObserver)
        lifecycle = null
        stopAnimation()
        super.onDetachedFromWindow()
    }

    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        updateAnimation()
    }

    override fun onVisibilityChanged(changedView: View, visibility: Int) {
        super.onVisibilityChanged(changedView, visibility)
        updateAnimation()
    }

    private fun updateAnimation() {
        val should = resumed && isAttachedToWindow && isShown && windowVisibility == VISIBLE
        if (should == animating) return
        if (should) {
            animating = true
            invalidate()
            postDelayed(frameTick, FRAME_MS)
        } else {
            stopAnimation()
        }
    }

    private fun stopAnimation() {
        animating = false
        removeCallbacks(frameTick)
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        dirty = true
    }

    // ---- layout ----

    private fun layoutGrid(w: Float, h: Float) {
        panelCount = 0
        val lay = MonitorLayout.choose(h, MIN_ROW_DP * dpPx)
        layout = lay
        if (lay == null || w <= 0f) return
        rowPx = lay.rowPx
        textPx = minOf(rowPx * TEXT_ROW_FRACTION, MAX_TEXT_DP * dpPx)
        textPaint.textSize = textPx
        charW = textPaint.measureText("0")
        graphLineX = w * MonitorLayout.GRAPH_WIDTH_FRACTION
        // Dots are spaced from the cell WIDTH (graph width / 68 columns / density 1.31, about 89 dot columns), not
        // from the taller text row, so they stay fine; the number of dot rows follows the graph height.
        step = MonitorLayout.dotStep(graphLineX, MIN_STEP_DP * dpPx)
        cols = MonitorLayout.dotCols(graphLineX, step, MAX_COLS)
        if (cols < MIN_COLS) return
        samplesPerCol = HalftoneGraph.samplesPerCol(cols, history.size)
        for (s in 0..1) for (l in 0 until LEVEL_COUNT) {
            dotPaints[s][l].strokeWidth = (2f * Halftone.radius(l, step)).coerceAtLeast(1f)
        }
        val gutter = w - graphLineX - charW
        showUnit = textPaint.measureText("1000 KB/s") <= gutter
        showTicks = textPaint.measureText("1000") <= gutter
        panelCount = if (lay.showUpload) 2 else 1
        val downH = MonitorLayout.DOWN_GRAPH_ROWS * rowPx
        panelRows[0] = MonitorLayout.dotRows(downH, step)
        panelTop[0] = lay.downGraphRow * rowPx + (downH - panelRows[0] * step) / 2f
        if (lay.showUpload) {
            val upH = MonitorLayout.UP_GRAPH_ROWS * rowPx
            panelRows[1] = MonitorLayout.dotRows(upH, step)
            panelTop[1] = lay.upGraphRow * rowPx + (upH - panelRows[1] * step) / 2f
        }
        if (panelRows[0] < MIN_DOT_ROWS || (lay.showUpload && panelRows[1] < MIN_DOT_ROWS)) {
            panelCount = 0
            return
        }
        var need = 0
        for (s in 0 until panelCount) need = maxOf(need, cols * panelRows[s])
        if (need > capacity) {
            capacity = need
            levels = arrayOf(ByteArray(need), ByteArray(need))
            points = Array(2) { Array(LEVEL_COUNT) { FloatArray(need * 2) } }
        }
        tickScaleMax[0] = -1f
        tickScaleMax[1] = -1f
    }

    /** Recomputes the dot grid for the current scroll position. */
    private fun rebuild(newest: Float, sampleChanged: Boolean) {
        val n = history.count
        val src = arrayOf(history.down, history.up)
        val last = floatArrayOf(history.lastDown, history.lastUp)
        val visible = Math.ceil(((cols - 1) * samplesPerCol).toDouble()).toInt() + 2
        for (s in 0 until panelCount) {
            val peak = maxOf(recentMax(src[s], n, history.head, visible), MIN_PEAK)
            val scale = axisScaleFor(peak)
            HalftoneGraph.fill(src[s], n, history.head, newest, samplesPerCol, scale.maxBytes, cols, panelRows[s], levels[s])
            for (l in 0 until LEVEL_COUNT) {
                pointCount[s][l] = HalftoneGraph.collectPoints(
                    levels[s], cols, panelRows[s], l, 0f, panelTop[s], step, points[s][l]
                )
            }
            if (scale.maxBytes != tickScaleMax[s]) {
                tickScaleMax[s] = scale.maxBytes
                ticks[s][0] = scale.tickLabel(1f, showUnit)
                ticks[s][1] = scale.tickLabel(0.5f, showUnit)
                ticks[s][2] = scale.tickLabel(0f, showUnit)
            }
            if (sampleChanged) rateText[s] = if (n == 0) "--" else formatSpeed(last[s].toLong())
        }
        var total = 0
        for (s in 0 until panelCount) for (l in 0 until LEVEL_COUNT) total += pointCount[s][l]
        lastDotCount = total
    }

    // ---- drawing ----

    private fun baseline(row: Int) = row * rowPx + rowPx / 2f + textPx * 0.35f

    private fun roleColor(role: Int) = when (role) {
        TextRole.FG -> fgColor
        TextRole.DOWN -> seriesColor[0]
        TextRole.UP -> seriesColor[1]
        else -> dimColor
    }

    private fun drawSegs(c: Canvas, segs: List<TextSeg>, y: Float) {
        var x = 0f
        for (i in segs.indices) {
            val seg = segs[i]
            textPaint.color = roleColor(seg.role)
            c.drawText(seg.text, x, y, textPaint)
            x += textPaint.measureText(seg.text)
        }
    }

    private fun drawDivider(c: Canvas, row: Int, w: Float) {
        val y = row * rowPx + rowPx / 2f
        c.drawLine(0f, y, w, y, dividerPaint)
    }

    override fun onDraw(c: Canvas) {
        val t0 = System.nanoTime()
        val w = width.toFloat()
        val now = SystemClock.elapsedRealtime()
        if (dirty) {
            layoutGrid(w, height.toFloat())
            builtPushT = -1L
            builtNewest = Float.NaN
            dirty = false
        }
        val lay = layout
        if (lay == null || panelCount == 0) {
            statFrames++
            return
        }
        val pushT = history.lastPushT
        val elapsed = if (pushT > 0L) (now - pushT) / 1000f else 0f
        val newest = HalftoneGraph.newestPosition(history.count, elapsed)
        var built = false
        if (builtPushT != pushT || builtNewest != newest) {
            rebuild(newest, builtPushT != pushT)
            builtPushT = pushT
            builtNewest = newest
            built = true
        }
        val t1 = System.nanoTime()

        textPaint.textSize = textPx
        if (lay.showHeader) {
            val y = baseline(lay.headerRow)
            textPaint.color = fgColor
            c.drawText(headerName, 0f, y, textPaint)
            val nameEnd = textPaint.measureText(headerName)
            textPaint.color = dimColor
            val ipX = nameEnd + 2f * charW
            c.drawText(headerIp, ipX, y, textPaint)
            val rightX = w - textPaint.measureText(headerRight)
            if (rightX > ipX + textPaint.measureText(headerIp) + 2f * charW) c.drawText(headerRight, rightX, y, textPaint)
            drawDivider(c, lay.headerDividerRow, w)
        }
        for (s in 0 until panelCount) {
            val labelRow = if (s == 0) lay.downLabelRow else lay.upLabelRow
            val y = baseline(labelRow)
            textPaint.color = seriesColor[s]
            c.drawText(if (s == 0) "\u2193 download" else "\u2191 upload", 0f, y, textPaint)
            textPaint.color = fgColor
            c.drawText(rateText[s], RATE_COLUMN * charW, y, textPaint)

            val top = panelTop[s]
            val rows = panelRows[s]
            val bottom = top + rows * step
            c.drawLine(graphLineX, top, graphLineX, bottom, gridPaint)
            if (showTicks) {
                textPaint.color = dimColor
                val dy = textPx * 0.35f
                c.drawText(ticks[s][0], graphLineX + charW, top + step * 0.5f + dy, textPaint)
                c.drawText(ticks[s][1], graphLineX + charW, (top + bottom) / 2f + dy, textPaint)
                c.drawText(ticks[s][2], graphLineX + charW, bottom - step * 0.5f + dy, textPaint)
            }
            for (l in 0 until LEVEL_COUNT) {
                val k = pointCount[s][l]
                if (k > 0) c.drawPoints(points[s][l], 0, k * 2, dotPaints[s][l])
            }
        }
        if (lay.showFooter) {
            drawDivider(c, lay.footerDividerRow, w)
            drawSegs(c, footer1, baseline(lay.footerRow))
            drawSegs(c, footer2, baseline(lay.footerRow + 1))
        }

        val t2 = System.nanoTime()
        statFrames++
        if (built) statBuilds++
        statBuildNs += t1 - t0
        statDrawNs += t2 - t1
        if (statStart == 0L) statStart = now
        if (now - statStart >= STAT_MS) {
            val f = statFrames.coerceAtLeast(1)
            Log.d(
                TAG, String.format(
                    "%d dots, %d frames in %.1f s (%.1f fps), %d rebuilds; per frame: build %.3f ms (avg), draw calls %.3f ms",
                    lastDotCount, statFrames, (now - statStart) / 1000f, statFrames * 1000f / (now - statStart),
                    statBuilds, statBuildNs / 1e6 / f, statDrawNs / 1e6 / f
                )
            )
            statStart = now
            statFrames = 0
            statBuilds = 0
            statBuildNs = 0L
            statDrawNs = 0L
        }
    }

    private companion object {
        const val TAG = "NetGraph"
        const val LEVEL_COUNT = 4
        // Alpha per dot level: the smallest dots are dim, the biggest are the full theme colour.
        val LEVEL_ALPHA = intArrayOf(0x66, 0x99, 0xDD, 0xFF)
        /** About 15 frames a second, like the reference piece. */
        const val FRAME_MS = 66L
        const val STAT_MS = 5000L
        /** Rows shorter than this (dp) are not drawn: the layout drops the footer, header, upload graph in turn. */
        const val MIN_ROW_DP = 9f
        /** Text size as a share of the row height, and its cap in dp. */
        const val TEXT_ROW_FRACTION = 0.78f
        const val MAX_TEXT_DP = 15f
        /** Column (in characters) where the rate number starts after "download" / "upload". */
        const val RATE_COLUMN = 12f
        /** Normally 89 dot columns; the cap only matters if the minimum step is lowered a lot. */
        const val MAX_COLS = 1024
        const val MIN_COLS = 12
        const val MIN_DOT_ROWS = 4
        /** Smallest dot spacing in dp (very narrow windows). */
        const val MIN_STEP_DP = 2.2f
        const val MIN_PEAK = 1024f
    }
}
