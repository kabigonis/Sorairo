package com.kabigonis.sorairo

import android.graphics.Canvas
import android.graphics.Paint
import android.content.Context
import android.view.View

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

class NetGraphView(
    context: Context,
    private val history: NetGraphHistory
) : View(context) {
    private val gridPaint = Paint()
    private val downPaint = Paint()
    private val upPaint = Paint()

    fun setColors(grid: Int, d: Int, u: Int) {
        gridPaint.color = grid
        downPaint.color = d
        upPaint.color = u
        invalidate()
    }

    /** Download bars in the top half, upload in the bottom; newest on the right. */
    override fun onDraw(c: Canvas) {
        val w = width.toFloat()
        val half = height / 2f
        val step = w / history.size
        val start = (history.head - history.count + history.size) % history.size
        c.drawLine(0f, half - 1f, w, half - 1f, gridPaint)
        c.drawLine(0f, height - 1f, w, height - 1f, gridPaint)
        for (k in 0 until history.count) {
            val i = (start + k) % history.size
            val left = w - step * (history.count - k)
            val dh = (history.down[i] / history.peak).coerceIn(0f, 1f) * (half - 4f)
            val uh = (history.up[i] / history.peak).coerceIn(0f, 1f) * (half - 4f)
            c.drawRect(left, half - 1f - dh, left + step * 0.8f, half - 1f, downPaint)
            c.drawRect(left, height - 1f - uh, left + step * 0.8f, height - 1f, upPaint)
        }
    }
}


