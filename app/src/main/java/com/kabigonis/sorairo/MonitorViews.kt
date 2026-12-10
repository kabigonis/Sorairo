package com.kabigonis.sorairo

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.net.ConnectivityManager
import android.net.TrafficStats
import android.content.Context
import android.graphics.Color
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
        totals = "boot ↓${size(TrafficStats.getTotalRxBytes())} ↑${size(TrafficStats.getTotalTxBytes())}"
        seenPush = history.lastPushT
    }

    private fun size(b: Long) = if (b >= 1L shl 30) "%.2fG".format(b / 1073741824.0)
        else "%.1fM".format(b.coerceAtLeast(0) / 1048576.0)

    private fun mbit(bytesPerSec: Float) = "%.1f".format(bytesPerSec * 8 / 1_000_000f)

    private fun label(c: Canvas, s: String, x: Float, y: Float, color: Int) {
        text.color = color
        c.drawText(s, x, y, text)
    }

    private fun graph(c: Canvas, data: FloatArray, top: Float, height: Float, color: Int) {
        var max = 12_500f // scale floor: 0.1 Mbit/s
        for (i in 0 until history.count) max = maxOf(max, data[i])
        val axis = text.measureText(" 000.0")
        val w = width - axis
        val col = w / history.size
        block.color = gridColor
        for (f in floatArrayOf(0f, 0.5f, 1f)) {
            val y = top + (height - 1) * f
            c.drawRect(0f, y, w, y + 1, block)
        }
        block.color = color
        val start = (history.head - history.count + history.size) % history.size
        for (i in 0 until history.count) {
            val x = w - (history.count - i) * col
            val h = data[(start + i) % history.size] / max * height
            c.drawRect(x, top + height - h, x + col * 0.8f, top + height, block)
        }
        label(c, mbit(max), w + text.measureText(" "), top + text.textSize, gridColor)
    }

    override fun onDraw(c: Canvas) {
        if (width == 0 || height == 0) return
        if (seenPush != history.lastPushT) refresh()
        val dm = resources.displayMetrics
        text.textSize = minOf(10f * dm.scaledDensity, height / 11f, width / 30f)
        val line = text.textSize * 1.35f

        label(c, "$iface  $ip", 0f, line, gridColor)
        label(c, "↓ ${mbit(history.lastDown)} Mbit/s  peak ${mbit(history.peakDown)}", 0f, line * 2, downColor)
        val free = (height - line * 5.2f).coerceAtLeast(0f)
        graph(c, history.down, line * 2.3f, free * 0.58f, downColor)
        val upY = line * 2.3f + free * 0.58f + line
        label(c, "↑ ${mbit(history.lastUp)} Mbit/s  peak ${mbit(history.peakUp)}", 0f, upY, upColor)
        graph(c, history.up, upY + line * 0.3f, free * 0.42f, upColor)
        label(c, "$totals  $packetRate pkt/s", 0f, height - text.descent(), gridColor)
    }
}
