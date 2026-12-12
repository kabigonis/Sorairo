package com.kabigonis.sorairo

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.util.TypedValue
import android.view.View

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
 * Download and upload graphs drawn as halftone dots: big dots on the line, small dim dots below it, a scale on the
 * right. Colours: [setColors] (grid/text, download, upload) comes from the theme. Sizes: [setMetrics] (optional).
 *
 * Redraws only when a new history sample arrives (once a second), the size changes or the colours change. The
 * grid, dot coordinates and label strings are rebuilt then into buffers allocated on size change; steady-state
 * onDraw allocates nothing and issues at most 8 drawPoints calls plus a few drawText/drawLine calls.
 * [lastDotCount] is the number of dots drawn in the last frame.
 */
class NetGraphView(
    context: Context,
    private val history: NetGraphHistory
) : View(context) {
    private val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1f
    }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Typeface.MONOSPACE }
    private val tickPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Typeface.MONOSPACE }
    private val labelPaints = arrayOf(Paint(textPaint), Paint(textPaint))
    private val dotPaints = Array(2) {
        Array(LEVEL_COUNT) {
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeCap = Paint.Cap.ROUND
            }
        }
    }
    private val seriesColor = intArrayOf(Color.WHITE, Color.WHITE)
    private var gridColor = Color.GRAY

    // metrics
    private var dpPx = resources.displayMetrics.density
    private var textPx = TypedValue.applyDimension(
        TypedValue.COMPLEX_UNIT_SP, 10f, resources.displayMetrics
    )

    // layout (pixels)
    private var step = 0f
    private var cols = 0
    private val panelRows = IntArray(2)
    private val panelTop = FloatArray(2) // top of the dots area of each panel
    private val panelLabelBase = FloatArray(2) // text baseline of each panel's label
    private var plotRight = 0f
    private var gutterX = 0f
    private var showScale = false
    private var panelCount = 0

    // buffers, reallocated only when the grid gets bigger
    private var capacity = 0
    private var levels = arrayOf(ByteArray(0), ByteArray(0))
    private var points = Array(2) { Array(LEVEL_COUNT) { FloatArray(0) } }
    private val pointCount = Array(2) { IntArray(LEVEL_COUNT) }
    private val labels = arrayOf("", "")
    private val ticks = Array(2) { arrayOf("", "", "") }

    private var dirty = true
    private var builtPushT = -1L
    var lastDotCount = 0
        private set

    fun setColors(grid: Int, d: Int, u: Int) {
        gridColor = grid
        seriesColor[0] = d
        seriesColor[1] = u
        gridPaint.color = grid
        tickPaint.color = grid
        for (s in 0..1) {
            labelPaints[s].color = seriesColor[s]
            for (l in 0 until LEVEL_COUNT) {
                dotPaints[s][l].color = (seriesColor[s] and 0x00FFFFFF) or (LEVEL_ALPHA[l] shl 24)
            }
        }
        invalidate()
    }

    /**
     * [dpPx]: pixels per dp including the UI scale; [textSp]: label size in sp (already scaled like the other
     * monitor text). Optional; without it the view uses plain density and 10sp.
     */
    fun setMetrics(dpPx: Float, textSp: Float) {
        this.dpPx = dpPx.coerceAtLeast(0.5f)
        textPx = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, textSp, resources.displayMetrics)
        dirty = true
        requestLayout()
        invalidate()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        dirty = true
    }

    private fun layoutGrid(w: Float, h: Float) {
        step = CELL_DP * dpPx / Halftone.DENSITY
        textPaint.textSize = textPx
        tickPaint.textSize = textPx * 0.9f
        for (p in labelPaints) p.textSize = textPx
        for (s in 0..1) for (l in 0 until LEVEL_COUNT) {
            val p = dotPaints[s][l]
            p.strokeWidth = (2f * Halftone.radius(l, step)).coerceAtLeast(1f)
        }
        val gutterW = tickPaint.measureText("1000 KB/s") + 4f * dpPx
        showScale = w >= gutterW + 120f * dpPx
        val plotW = if (showScale) w - gutterW else w
        cols = (plotW / step).toInt().coerceIn(0, MAX_COLS)
        plotRight = cols * step
        gutterX = plotRight + 3f * dpPx
        panelCount = 0
        if (cols < MIN_COLS || h <= 0f) return
        val labelH = textPx * 1.3f
        val gap = 4f * dpPx
        val twoRows = ((h - 2f * labelH - gap) / step).toInt()
        if (twoRows >= 2 * MIN_ROWS) {
            val down = (twoRows * 0.58f).toInt().coerceAtLeast(MIN_ROWS)
            val up = twoRows - down
            if (up >= MIN_ROWS) {
                panelCount = 2
                panelRows[0] = down
                panelRows[1] = up
                panelLabelBase[0] = textPx
                panelTop[0] = labelH
                panelLabelBase[1] = labelH + down * step + gap + textPx
                panelTop[1] = labelH + down * step + gap + labelH
                return
            }
        }
        val oneRows = ((h - labelH) / step).toInt()
        if (oneRows >= MIN_ROWS) {
            panelCount = 1
            panelRows[0] = oneRows
            panelLabelBase[0] = textPx
            panelTop[0] = labelH
        }
    }

    private fun ensureCapacity() {
        var need = 0
        for (p in 0 until panelCount) need = maxOf(need, cols * panelRows[p])
        if (need <= capacity) return
        capacity = need
        levels = arrayOf(ByteArray(need), ByteArray(need))
        points = Array(2) { Array(LEVEL_COUNT) { FloatArray(need * 2) } }
    }

    /** Recomputes everything that depends on the history, size or metrics. Runs at most once per new sample. */
    private fun rebuild() {
        layoutGrid(width.toFloat(), height.toFloat())
        ensureCapacity()
        val n = history.count
        val src = arrayOf(history.down, history.up)
        val last = floatArrayOf(history.lastDown, history.lastUp)
        for (s in 0 until panelCount) {
            val scale = axisScaleFor(maxOf(windowMax(src[s], n), MIN_PEAK))
            HalftoneGraph.fill(src[s], n, history.head, history.size, scale.maxBytes, cols, panelRows[s], levels[s])
            for (l in 0 until LEVEL_COUNT) {
                pointCount[s][l] = HalftoneGraph.collectPoints(
                    levels[s], cols, panelRows[s], l, 0f, panelTop[s], step, points[s][l]
                )
            }
            labels[s] = (if (s == 0) "\u2193 down " else "\u2191 up ") +
                (if (n == 0) "--" else formatSpeed(last[s].toLong()))
            ticks[s][0] = scale.tickLabel(1f)
            ticks[s][1] = scale.tickLabel(0.5f)
            ticks[s][2] = scale.tickLabel(0f)
        }
        var total = 0
        for (s in 0 until panelCount) for (l in 0 until LEVEL_COUNT) total += pointCount[s][l]
        lastDotCount = total
        builtPushT = history.lastPushT
        dirty = false
    }

    override fun onDraw(c: Canvas) {
        if (dirty || builtPushT != history.lastPushT) rebuild()
        for (s in 0 until panelCount) {
            c.drawText(labels[s], 0f, panelLabelBase[s], labelPaints[s])
            val top = panelTop[s]
            val bottom = top + panelRows[s] * step
            if (showScale) {
                c.drawLine(plotRight, top, plotRight, bottom, gridPaint)
                c.drawText(ticks[s][0], gutterX, top + tickPaint.textSize * 0.8f, tickPaint)
                c.drawText(ticks[s][1], gutterX, (top + bottom) / 2f + tickPaint.textSize * 0.35f, tickPaint)
                c.drawText(ticks[s][2], gutterX, bottom - 1f, tickPaint)
            }
            for (l in 0 until LEVEL_COUNT) {
                val k = pointCount[s][l]
                if (k > 0) c.drawPoints(points[s][l], 0, k * 2, dotPaints[s][l])
            }
        }
    }

    private companion object {
        const val LEVEL_COUNT = 4
        // Alpha per dot level: the smallest dots are dim, the biggest are the full theme colour.
        val LEVEL_ALPHA = intArrayOf(0x66, 0x99, 0xDD, 0xFF)
        /** Nominal cell size (paintTone's cell) in dp; the dot spacing is this divided by the density. */
        const val CELL_DP = 6f
        const val MAX_COLS = 480
        const val MIN_COLS = 12
        const val MIN_ROWS = 3
        const val MIN_PEAK = 1024f
    }
}
