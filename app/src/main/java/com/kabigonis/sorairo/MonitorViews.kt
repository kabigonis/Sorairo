package com.kabigonis.sorairo

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.net.ConnectivityManager
import android.net.TrafficStats
import android.os.SystemClock
import android.content.Context
import android.graphics.Color
import android.view.View
import kotlin.math.abs
import kotlin.math.sqrt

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

    var peakDown = 0f
        private set
    var peakUp = 0f
        private set

    fun push(downBps: Float, upBps: Float, now: Long) {
        lastDown = downBps.coerceAtLeast(0f)
        lastUp = upBps.coerceAtLeast(0f)
        peakDown = maxOf(peakDown, lastDown)
        peakUp = maxOf(peakUp, lastUp)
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

/** Terminal-style traffic monitor. Every number shown is read from the device. */
class NetGraphView(
    context: Context,
    private val history: NetGraphHistory
) : View(context) {
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Typeface.MONOSPACE }
    private val block = Paint()
    private var gridColor = Color.GRAY
    private var downColor = Color.WHITE
    private var upColor = Color.WHITE

    private var seenPush = -1L
    private var iface = "offline"
    private var ip = ""
    private var totals = ""
    private var packets = 0L
    private var packetRate = 0L

    fun setColors(grid: Int, d: Int, u: Int) {
        gridColor = grid
        downColor = d
        upColor = u
        invalidate()
    }

    /** Runs once per new sample, not once per frame. */
    private fun refresh() {
        val elapsed = history.lastPushT - seenPush
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val link = cm.getLinkProperties(cm.activeNetwork)
        iface = link?.interfaceName ?: "offline"
        val addresses = link?.linkAddresses?.map { it.address }.orEmpty()
        ip = (addresses.firstOrNull { it is java.net.Inet4Address } ?: addresses.firstOrNull())
            ?.hostAddress.orEmpty()
        val now = TrafficStats.getTotalRxPackets() + TrafficStats.getTotalTxPackets()
        // A long gap means the panel was away, so there is no honest rate yet.
        packetRate = if (seenPush > 0 && elapsed in 1..3000)
            ((now - packets).coerceAtLeast(0) * 1000 / elapsed) else 0
        packets = now
        totals = "total ↓${size(TrafficStats.getTotalRxBytes())} ↑${size(TrafficStats.getTotalTxBytes())}"
        seenPush = history.lastPushT
    }

    private fun size(b: Long) = if (b >= 1L shl 30) "%.2fG".format(b / 1073741824.0)
        else "%.1fM".format(b.coerceAtLeast(0) / 1048576.0)

    private fun mbit(bytesPerSec: Float) = "%.1f".format(bytesPerSec * 8 / 1_000_000f)

    private fun label(c: Canvas, s: String, x: Float, y: Float, color: Int) {
        text.color = color
        c.drawText(s, x, y, text)
    }

    /** Halftone dot graph: big dots on the curve, shrinking around it, faint specks underneath. */
    private fun graph(c: Canvas, data: FloatArray, top: Float, height: Float, color: Int) {
        var max = 125_000f // scale floor: 1 Mbit/s
        for (i in 0 until history.count) max = maxOf(max, data[i])
        val w = width - text.measureText(" 000.0 Mb")
        val pitch = maxOf(4f * resources.displayMetrics.density, w / 110f)
        val cols = (w / pitch).toInt()
        val rows = (height / pitch).toInt()
        if (cols < 2 || rows < 4) return
        val bottom = top + rows * pitch

        // Square-root scale, so idle traffic still moves next to a big spike. The labels follow it.
        for (f in floatArrayOf(1f, 0.5f, 0f)) {
            val y = bottom - pitch / 2 - f * (rows - 1) * pitch
            block.color = gridColor
            for (i in 0 until cols step 4) c.drawCircle((i + 0.5f) * pitch, y, pitch * 0.12f, block)
            label(c, mbit(max * f * f) + " Mb", w + text.measureText(" "), y + text.textSize / 3, gridColor)
        }

        val n = history.count
        if (n < 2) return
        val frac = ((SystemClock.elapsedRealtime() - history.lastPushT) / 1000f).coerceIn(0f, 1f)
        val start = (history.head - n + history.size) % history.size
        block.color = color
        for (i in 0 until cols) {
            val pos = n - 2 + frac - (cols - 1 - i) * (history.size - 2f) / (cols - 1)
            if (pos < 0f) continue
            val k = pos.toInt().coerceAtMost(n - 2)
            val t = (pos - k).coerceIn(0f, 1f)
            val a = data[(start + k) % history.size]
            val b = data[(start + k + 1) % history.size]
            val v = a + (b - a) * t * t * (3 - 2 * t)
            val level = sqrt(v / max) * (rows - 1) // in dot rows from the bottom
            for (r in 0 until rows) {
                val d = r - level
                val dist = abs(d)
                val radius = when {
                    dist < 1.6f -> 0.58f - dist * 0.25f
                    d < 0 -> 0.09f
                    dist < 2.6f -> 0.07f
                    else -> continue
                }
                block.alpha = if (dist < 1.6f) 255 else 130
                c.drawCircle((i + 0.5f) * pitch, bottom - (r + 0.5f) * pitch, radius * pitch, block)
            }
        }
    }

    override fun onDraw(c: Canvas) {
        if (width == 0 || height == 0) return
        if (seenPush != history.lastPushT) refresh()
        val dm = resources.displayMetrics
        text.textSize = minOf(10f * dm.scaledDensity, height / 14f, width / 36f)
        val line = text.textSize * 1.35f
        fun right(s: String, y: Float, color: Int) = label(c, s, width - text.measureText(s), y, color)
        fun rule(y: Float) {
            block.color = gridColor
            c.drawRect(0f, y, width.toFloat(), y + 1, block)
        }

        label(c, "$iface  $ip", 0f, line, gridColor)
        right("interval 1s  ● capture", line, gridColor)
        rule(line * 1.35f)

        val free = (height - line * 7f).coerceAtLeast(0f)
        label(c, "↓ download", 0f, line * 2.4f, downColor)
        label(c, "${mbit(history.lastDown)} Mbit/s", text.measureText("↓ download   "), line * 2.4f, downColor)
        graph(c, history.down, line * 2.7f, free * 0.57f, downColor)
        val upY = line * 3.7f + free * 0.57f
        label(c, "↑ upload", 0f, upY, upColor)
        label(c, "${mbit(history.lastUp)} Mbit/s", text.measureText("↑ download   "), upY, upColor)
        graph(c, history.up, upY + line * 0.3f, free * 0.43f, upColor)

        rule(height - line * 2.4f)
        label(c, totals, 0f, height - line - text.descent(), gridColor)
        right("$packetRate pkt/s", height - line - text.descent(), gridColor)
        label(c, "peak ↓ ${mbit(history.peakDown)}  ↑ ${mbit(history.peakUp)} Mbit/s", 0f, height - text.descent(), gridColor)

        postInvalidateDelayed(66) // about 15 fps, same as the reference
    }
}
