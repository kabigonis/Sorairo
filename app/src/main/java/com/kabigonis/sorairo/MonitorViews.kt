package com.kabigonis.sorairo

import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Shader
import android.content.Context
import android.graphics.Color
import android.os.SystemClock
import android.view.View
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

// Network graph views and bar helper (moved verbatim from MainActivity.kt).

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
    var downPeak = 1024f
        private set
    var upPeak = 1024f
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
        downPeak = max(downPeak * 0.97f, max(1024f, lastDown))
        upPeak = max(upPeak * 0.97f, max(1024f, lastUp))
    }
}

class NetGraphView(
    context: Context,
    private val history: NetGraphHistory
) : View(context) {
    private val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val wavePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private var downColor = Color.CYAN
    private var upColor = Color.MAGENTA
    private val density = resources.displayMetrics.density

    fun setColors(grid: Int, d: Int, u: Int) {
        downColor = d
        upColor = u
        invalidate()
    }

    private fun withAlpha(color: Int, alpha: Int): Int =
        (color and 0x00FFFFFF) or (alpha.coerceIn(0, 255) shl 24)

    /** Sample oldest-to-newest history; phase advances the trace left between real samples. */
    private fun sample(data: FloatArray, xFraction: Float, phase: Float): Float {
        if (history.count == 0) return 0f
        val n = history.count
        val start = (history.head - n + history.size) % history.size
        val position = (xFraction * (n - 1) + phase).coerceIn(0f, (n - 1).toFloat())
        val index = position.toInt()
        val next = min(n - 1, index + 1)
        val a = data[(start + index) % history.size]
        val b = data[(start + next) % history.size]
        val f = position - index
        return a + (b - a) * f
    }

    private fun drawBand(
        canvas: Canvas,
        top: Float,
        bandHeight: Float,
        data: FloatArray,
        peak: Float,
        color: Int,
        phase: Float,
        dotStep: Float
    ) {
        val left = paddingLeft.toFloat()
        val right = (width - paddingRight).toFloat()
        val availableWidth = right - left
        if (availableWidth <= 0f || bandHeight <= 0f) return
        val baseY = top + bandHeight - dotStep * 1.5f
        val amplitude = bandHeight * 0.78f
        val columns = (availableWidth / dotStep).toInt().coerceAtLeast(1)
        val rows = (bandHeight / dotStep).toInt().coerceAtLeast(1)

        // The panel background remains Sorairo's theme colour; only the graph is dotted.
        gridPaint.color = withAlpha(color, 48)
        for (row in 0..rows) {
            val y = top + row * dotStep
            for (col in 0..columns) {
                val x = left + col * dotStep
                canvas.drawCircle(x, y, max(0.65f, dotStep * 0.105f), gridPaint)
            }
        }

        if (history.count < 2) return
        val maxValue = peak.coerceAtLeast(1f)
        wavePaint.color = color
        for (col in 0..columns) {
            val xFraction = col.toFloat() / columns
            val value = sample(data, xFraction, phase)
            val normalized = (value / maxValue).coerceIn(0f, 1f)
            val curveY = baseY - normalized * amplitude
            for (row in 0..rows) {
                val y = top + row * dotStep
                val distance = abs(y - curveY)
                if (distance <= dotStep * 1.55f) {
                    val radius = if (distance <= dotStep * 0.52f) dotStep * 0.31f else dotStep * 0.22f
                    val alpha = if (distance <= dotStep * 0.52f) 245 else 155
                    wavePaint.alpha = alpha
                    canvas.drawCircle(left + col * dotStep, y, radius, wavePaint)
                }
            }
        }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width - paddingLeft - paddingRight
        val h = height - paddingTop - paddingBottom
        if (w <= 0 || h <= 0) return
        val gap = 7f * density
        val bandHeight = (h - gap) / 2f
        val dotStep = (5.2f * density).coerceAtLeast(3.2f)
        val phase = if (history.lastPushT == 0L) 0f
            else ((SystemClock.elapsedRealtime() - history.lastPushT) / 1000f).coerceIn(0f, 0.999f)
        drawBand(canvas, paddingTop.toFloat(), bandHeight, history.down,
            history.downPeak, downColor, phase, dotStep)
        drawBand(canvas, paddingTop + bandHeight + gap, bandHeight, history.up,
            history.upPeak, upColor, phase, dotStep)
        postInvalidateDelayed(66L)
    }
}
