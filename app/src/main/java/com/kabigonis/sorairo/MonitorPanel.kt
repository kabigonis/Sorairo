package com.kabigonis.sorairo

import android.app.ActivityManager
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.ImageDecoder
import android.graphics.Typeface
import android.graphics.drawable.AnimatedImageDrawable
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.media.AudioManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.TrafficStats
import android.net.Uri
import android.net.wifi.WifiManager
import android.os.BatteryManager
import android.os.Build
import android.os.Environment
import android.os.StatFs
import android.os.SystemClock
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.text.style.ReplacementSpan
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import java.net.Inet4Address

// System monitor, fastfetch panel and device information helpers.
// Moved verbatim from MainActivity.kt as extension functions on MainActivity.

// ---- fastfetch block (runs by default on every workspace) ----
internal fun MainActivity.buildFetch(ws: Int): View {
    val p = pal
    val v = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    v.addView(
        txt(
            12.5f, p.cFg,
            SpannableStringBuilder().add("~ ", p.cBlue).add("❯ ", p.cGreen).add("fastfetch", termFg())
        )
    )
    val r = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        setPadding(0, dp(10), 0, dp(6))
    }
    logoView()?.let { r.addView(it) }
    val info = txt(11.5f, termFg()).apply {
        setLineSpacing(0f, 0.92f)
        includeFontPadding = false
    }
    setFetchText(info)
    fetchInfos[ws] = info
    r.addView(info, LinearLayout.LayoutParams(0, -2, 1f))
    v.addView(r, LinearLayout.LayoutParams(-1, -2))
    return v
}

internal fun MainActivity.logoDrawable(): Drawable? {
    migrateLogoUri()
    val file = logoFile()
    val s = prefs.getString("logo_uri", null)
    if (file == null && s == null) return null
    return try {
        if (Build.VERSION.SDK_INT >= 28) {
            val source = if (file != null) ImageDecoder.createSource(file)
                else ImageDecoder.createSource(contentResolver, Uri.parse(s))
            val d = ImageDecoder.decodeDrawable(source) { dec, info, _ ->
                val m = maxOf(info.size.width, info.size.height)
                if (m > 320) dec.setTargetSize(info.size.width * 320 / m, info.size.height * 320 / m)
            }
            if (d is AnimatedImageDrawable) {
                d.repeatCount = AnimatedImageDrawable.REPEAT_INFINITE
                d.start()
            }
            d
        } else {
            val o = BitmapFactory.Options().apply { inSampleSize = 2 }
            if (file != null) BitmapFactory.decodeFile(file.path, o)?.let { BitmapDrawable(resources, it) }
            else contentResolver.openInputStream(Uri.parse(s))?.use { BitmapFactory.decodeStream(it, null, o) }
                ?.let { BitmapDrawable(resources, it) }
        }
    } catch (_: Exception) {
        null
    }
}

/** Saved fetch logo index. With nothing saved, the default is the Omarchy mark. */
internal fun MainActivity.logoIndex(): Int =
    prefs.getInt("logo", logoNames.indexOf("omarchy")).coerceIn(0, logoNames.size - 1)

internal fun MainActivity.logoView(sizeDp: Int = 112): View? {
    val p = pal
    val name = logoNames[logoIndex()]
    if (name == "none") return null
    if (name == "image") {
        val d = logoDrawable()
        if (d != null) {
            return ImageView(this).apply {
                setImageDrawable(d)
                scaleType = ImageView.ScaleType.FIT_CENTER
                // Keep the original fastfetch custom-image size; only vector logos use the compact size.
                layoutParams = LinearLayout.LayoutParams(dp(150), dp(150)).apply { marginEnd = dp(18) }
            }
        }
    }
    // "image" only gets here when no custom image is stored: show the Omarchy mark, never a leftover logo.
    if (name == "omarchy" || name == "image") {
        return object : View(this) {
            private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = p.cAccent
                style = Paint.Style.FILL
            }
            // The real Omarchy mark, measured from fastfetch on an Omarchy install: two nested square rings on a
            // 40x40 grid joined by short stubs, with gaps in the bottom edge and the inner top edge.
            private val blocks = arrayOf(
                floatArrayOf(0f, 0f, 40f, 3f),     // outer top
                floatArrayOf(0f, 0f, 3f, 40f),     // outer left
                floatArrayOf(37f, 0f, 40f, 40f),   // outer right
                floatArrayOf(0f, 37f, 21f, 40f),   // outer bottom, left part
                floatArrayOf(26f, 37f, 40f, 40f),  // outer bottom, right part
                floatArrayOf(19f, 3f, 21f, 6f),    // stub: outer top to inner top
                floatArrayOf(19f, 34f, 21f, 37f),  // stub: inner bottom to outer bottom
                floatArrayOf(3f, 19f, 6f, 21f),    // stub: outer left to inner left
                floatArrayOf(6f, 6f, 21f, 9f),     // inner top, left part
                floatArrayOf(29f, 6f, 34f, 9f),    // inner top, right corner
                floatArrayOf(6f, 6f, 9f, 34f),     // inner left
                floatArrayOf(31f, 6f, 34f, 34f),   // inner right
                floatArrayOf(6f, 31f, 34f, 34f)    // inner bottom
            )
            override fun onDraw(canvas: Canvas) {
                super.onDraw(canvas)
                val side = minOf(width, height).toFloat()
                val inset = dp(3).toFloat()
                val scale = (side - inset * 2) / 40f
                canvas.save()
                canvas.translate((width - side) / 2f + inset, (height - side) / 2f + inset)
                canvas.scale(scale, scale)
                for (b in blocks) canvas.drawRect(b[0], b[1], b[2], b[3], paint)
                canvas.restore()
            }
        }.apply {
            // Omarchy mark is drawn a bit smaller than the text-art logos so it doesn't crowd the info column.
            layoutParams = LinearLayout.LayoutParams(dp(sizeDp * 5 / 6), dp(sizeDp * 5 / 6)).apply { marginEnd = dp(16) }
        }
    }
    val art = archArt
    val artCols = art.lines().maxOf { it.length }
    // The font size follows the width of the fetch window: the art gets ~30% of the row, clamped to 5-8sp, so a wide
    // window gets a bigger logo and a narrow one keeps the info column readable.
    return object : TextView(this) {
        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            val avail = MeasureSpec.getSize(widthMeasureSpec)
            if (avail > 0) {
                val dm = resources.displayMetrics
                val adv = paint.measureText("M") / paint.textSize
                val target = avail * 0.36f - dp(16)
                val lo = android.util.TypedValue.applyDimension(android.util.TypedValue.COMPLEX_UNIT_SP, 5f, dm)
                val hi = android.util.TypedValue.applyDimension(android.util.TypedValue.COMPLEX_UNIT_SP, 10f, dm)
                val px = (target / (artCols * adv)).coerceIn(lo, hi)
                if (kotlin.math.abs(px - textSize) > 0.5f) setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, px)
            }
            super.onMeasure(widthMeasureSpec, heightMeasureSpec)
        }
    }.apply {
        text = art
        typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
        textSize = 6f
        includeFontPadding = false
        setLineSpacing(0f, 0.92f)
        setHorizontallyScrolling(true)
        setTextColor(if (name == "arch") p.cBlue else p.cGreen)
        layoutParams = LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(16) }
    }
}

/**
 * Battery row of the monitor summary. Unlike storage, a LOW battery is the bad case, so the colour warns when it runs
 * down (not when it fills up), and a battery has no "used / total GB": it shows the percentage and the charge state.
 * Charging and full are green, low is amber then red, otherwise the theme colour.
 */
private fun batteryLine(pct: Int, charging: Boolean, p: MainActivity.Pal): SpannableStringBuilder {
    val color = when {
        charging || pct >= 100 -> SIGNAL_GOOD
        pct <= 15 -> SIGNAL_CRIT
        pct <= 30 -> SIGNAL_WARN
        else -> p.cGreen
    }
    return SpannableStringBuilder().apply {
        append("Batt".padEnd(5))
        val start = length
        append(bar(pct))
        setSpan(ForegroundColorSpan(color), start, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        append(" %3d%%".format(pct))
        append(if (pct >= 100) "  full" else if (charging) "  charging" else "  on battery")
    }
}

internal fun MainActivity.updateMonitorSummary(ws: Int) {
    val view = monitorSummaries[ws] ?: return
    val graph = monitorGraphs[ws]
    if (graph != null && graph.visibility == View.VISIBLE) {
        updateMonitorNetworkInfo(graph) // network page: the graph draws everything else itself
        return
    }
    val p = pal
    val mi = ActivityManager.MemoryInfo()
    (getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager).getMemoryInfo(mi)

    fun line(label: String, used: Long, total: Long): SpannableStringBuilder {
        val safeTotal = total.coerceAtLeast(1L)
        val pct = ((used.coerceAtLeast(0L) * 100L) / safeTotal).toInt().coerceIn(0, 100)
        val color = when {
            pct > 90 -> SIGNAL_CRIT
            pct > 75 -> SIGNAL_WARN
            else -> p.cGreen
        }
        val gb = 1024.0 * 1024 * 1024
        return SpannableStringBuilder().apply {
            append(label.padEnd(5))
            val start = length
            append(bar(pct))
            setSpan(ForegroundColorSpan(color), start, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            append(" %.1f/%.1fG %3d%%".format(used.coerceAtLeast(0L) / gb, safeTotal / gb, pct))
        }
    }

    val diskStats = StatFs(Environment.getDataDirectory().path)
    val diskTotal = diskStats.blockCountLong * diskStats.blockSizeLong
    val diskFree = diskStats.availableBlocksLong * diskStats.blockSizeLong
    val diskUsed = (diskTotal - diskFree).coerceAtLeast(0L)

    val sd = sdPath()
    val sdStats = try {
        sd?.let { StatFs(it) }
    } catch (_: Exception) {
        null
    }
    val sdTotal = sdStats?.let { it.blockCountLong * it.blockSizeLong } ?: 0L
    val sdFree = sdStats?.let { it.availableBlocksLong * it.blockSizeLong } ?: 0L

    val bm = getSystemService(Context.BATTERY_SERVICE) as BatteryManager
    val battery = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY).coerceIn(0, 100)

    val text = SpannableStringBuilder()
    text.append(line("RAM", mi.totalMem - mi.availMem, mi.totalMem)).append("\n")
    text.append(line("Disk", diskUsed, diskTotal)).append("\n")
    if (sdStats == null) {
        text.append("SD   not inserted").append("\n")
    } else {
        text.append(line("SD", sdTotal - sdFree, sdTotal)).append("\n")
    }
    text.append(batteryLine(battery, bm.isCharging, p))
    view.text = text
}

/** Packets/s from TrafficStats' device-wide counters. State lives here (no Context) so MainActivity is untouched. */
private val packetSampler = PacketRateSampler()

/** IPv4 address of the real network (under a VPN, not the tunnel), like the Network panel shows. */
private fun MainActivity.monitorIpv4(vpn: Boolean): String? = try {
    val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
    val net = (if (vpn) underlyingNetwork(cm) else null) ?: cm.activeNetwork
    net?.let { cm.getLinkProperties(it) }?.linkAddresses?.map { it.address }
        ?.firstOrNull { it is Inet4Address }?.hostAddress
} catch (_: Exception) {
    null
}

/**
 * Header and footer of the network page, real data only. Header: network name (or link type) and IPv4 on the left,
 * link speed and Wi-Fi band on the right. Footer: totals since boot; peak over the stored history and packets/s.
 * [netLabel] gives "wifi 866M" / "lte" / "eth" / "offline"; the link speed is read back from it so both always agree.
 */
private fun MainActivity.updateMonitorNetworkInfo(graph: NetGraphView) {
    val st = netState()
    val label = netLabel()
    val type = label.substringBefore(' ')
    val speed = label.substringAfter(' ', "").removeSuffix("M").toIntOrNull()
    val name = if (!st.connected) "offline" else st.ssid ?: type
    val ip = if (st.connected) monitorIpv4(st.vpn) ?: "" else ""
    val right = if (!st.connected) "" else listOfNotNull(
        speed?.let { "$it Mbit/s" }, wifiBandLabel(st.onWifi)
    ).joinToString(" \u00b7 ")

    val h = sharedNetHistory
    val pk = packetSampler.update(
        SystemClock.elapsedRealtime(), TrafficStats.getTotalRxPackets(), TrafficStats.getTotalTxPackets()
    )
    val line1 = listOf(
        TextSeg("total ", TextRole.DIM),
        TextSeg("\u2193 ", TextRole.DOWN), TextSeg(formatBytes(TrafficStats.getTotalRxBytes()), TextRole.FG),
        TextSeg("  \u2191 ", TextRole.UP), TextSeg(formatBytes(TrafficStats.getTotalTxBytes()), TextRole.FG),
        TextSeg("  since boot", TextRole.DIM)
    )
    val line2 = listOf(
        TextSeg("peak ", TextRole.DIM),
        TextSeg("\u2193 ", TextRole.DOWN), TextSeg(formatSpeed(windowMax(h.down, h.count).toLong()), TextRole.FG),
        TextSeg("  \u2191 ", TextRole.UP), TextSeg(formatSpeed(windowMax(h.up, h.count).toLong()), TextRole.FG),
        TextSeg("  pkts ", TextRole.DIM), TextSeg(if (pk < 0L) "--" else "$pk/s", TextRole.FG)
    )
    graph.setInfo(name, ip, right, line1, line2)
}

internal fun MainActivity.fetchText(): SpannableStringBuilder {
    val sb = SpannableStringBuilder()
    fetchInto(sb)
    return sb
}

internal fun MainActivity.refreshFetch(ws: Int) {
    fetchInfos[ws]?.let { setFetchText(it) }
}

// ---- live uptime in the fetch panels ----
// The fetch text is built once, so the "Up" line used to freeze at the moment it was drawn. Each panel now keeps
// the text before and after the uptime value, and a once-a-minute tick swaps in a fresh value without rebuilding
// the rest (no storage or memory reads on each tick). The tick holds no reference to the activity, only weak ones
// to the text views, and only redraws panels that are on screen.

private class FetchParts(val before: CharSequence, val after: CharSequence, val color: Int)

private val fetchParts = java.util.WeakHashMap<TextView, FetchParts>()
private val uptimeHandler = android.os.Handler(android.os.Looper.getMainLooper())
private var uptimeTicking = false
/** Where fetchInto() put the uptime value in the text it just built, and its colour. */
private var lastUptimeStart = -1
private var lastUptimeEnd = -1
private var lastUptimeColor = 0

/** Time since boot, deep sleep included (the same clock Android's own "Up time" uses). */
internal fun uptimeText(): String {
    val mins = SystemClock.elapsedRealtime() / 60000
    val d = mins / 1440
    val h = mins / 60 % 24
    val m = mins % 60
    return (if (d > 0) "${d}d " else "") + "${h}h ${m}m"
}

internal fun MainActivity.setFetchText(info: TextView) {
    lastUptimeStart = -1
    val sb = fetchText()
    info.text = sb
    if (lastUptimeStart in 0..lastUptimeEnd && lastUptimeEnd <= sb.length) {
        fetchParts[info] = FetchParts(
            sb.subSequence(0, lastUptimeStart), sb.subSequence(lastUptimeEnd, sb.length), lastUptimeColor
        )
        startUptimeTicker()
    }
}

private fun startUptimeTicker() {
    if (uptimeTicking) return
    uptimeTicking = true
    uptimeHandler.postDelayed(uptimeTick, 60000L - SystemClock.elapsedRealtime() % 60000L)
}

private val uptimeTick: Runnable = object : Runnable {
    override fun run() {
        // The map only holds weak references: once every fetch panel is gone (the activity was destroyed and
        // its views collected), there's nothing left to update and the tick stops.
        if (fetchParts.isEmpty()) {
            uptimeTicking = false
            return
        }
        val up = uptimeText()
        for ((tv, parts) in fetchParts.entries.toList()) {
            if (tv == null || !tv.isShown) continue
            val sb = SpannableStringBuilder(parts.before)
            val start = sb.length
            sb.append(up)
            sb.setSpan(ForegroundColorSpan(parts.color), start, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            sb.append(parts.after)
            tv.text = sb
        }
        // Lined up with the uptime's minute boundary, so the minute changes right when it rolls over.
        uptimeHandler.postDelayed(this, 60000L - SystemClock.elapsedRealtime() % 60000L)
    }
}

/**
 * Swaps only the logo in every fetch panel, so changing it doesn't rebuild the whole launcher (no flash). The old logo
 * fades out and the new one fades in. The new logo is always built from the current setting, so quick repeated taps
 * end on the right one.
 */
internal fun MainActivity.refreshFetchLogos() {
    for (info in fetchInfos) {
        val row = info?.parent as? LinearLayout ?: continue
        val swap = {
            for (i in row.childCount - 1 downTo 0) {
                if (row.getChildAt(i) !== info) row.removeViewAt(i)
            }
            logoView()?.let { v ->
                v.alpha = 0f
                row.addView(v, 0)
                v.animate().alpha(1f).setDuration(200L).start()
            }
        }
        val old = (0 until row.childCount).map { row.getChildAt(it) }.firstOrNull { it !== info }
        if (old == null) swap() else old.animate().alpha(0f).setDuration(130L).withEndAction { swap() }.start()
    }
}

internal fun MainActivity.disk(path: String): String = try {
    val s = StatFs(path)
    val total = s.blockCountLong * s.blockSizeLong
    val free = s.availableBlocksLong * s.blockSizeLong
    val gb = 1024.0 * 1024 * 1024
    "%.1f / %.1f GiB (%d%%)".format((total - free) / gb, total / gb, ((total - free) * 100 / total).toInt())
} catch (_: Exception) {
    "n/a"
}

internal fun MainActivity.sdPath(): String? {
    val dirs = getExternalFilesDirs(null)
    for (i in 1 until dirs.size) {
        val d = dirs[i] ?: continue
        try {
            if (Environment.isExternalStorageRemovable(d)) return d.path
        } catch (_: Exception) {
        }
    }
    return null
}

internal fun MainActivity.battTemp(): Float? {
    val i = registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED)) ?: return null
    val t = i.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, -1)
    return if (t > 0) t / 10f else null
}

internal fun MainActivity.appendPaletteRow(sb: SpannableStringBuilder, colors: List<Int>) {
    colors.forEach { color ->
        val start = sb.length
        sb.append(" ")
        sb.setSpan(object : ReplacementSpan() {
            private val swatchPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.FILL
                this.color = color
            }
            override fun getSize(
                paint: Paint, text: CharSequence, start: Int, end: Int,
                fm: android.graphics.Paint.FontMetricsInt?
            ): Int = dp(12)
            override fun draw(
                canvas: Canvas, text: CharSequence, start: Int, end: Int,
                x: Float, top: Int, y: Int, bottom: Int, paint: Paint
            ) {
                val left = x + dp(1).toFloat()
                val topY = y.toFloat() - dp(9).toFloat()
                canvas.drawRect(left, topY, left + dp(10).toFloat(),
                    topY + dp(5).toFloat(), swatchPaint)
            }
        }, start, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
    }
}

internal fun MainActivity.fetchInto(sb: SpannableStringBuilder) {
    val p = pal
    val fg = termFg()
    fun kv(k: String, v: String) {
        sb.add(k.padEnd(8), p.cBlue).add(v + "\n", fg)
    }

    val mi = ActivityManager.MemoryInfo()
    (getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager).getMemoryInfo(mi)
    val gb = 1024.0 * 1024 * 1024
    val dm = resources.displayMetrics
    val bt = battTemp()
    val sd = sdPath()

    sb.add("▣ Hardware ───────────\n", p.cDim)
    kv("PC", "${Build.MANUFACTURER} ${Build.MODEL}")
    kv("SoC", Build.HARDWARE)
    kv("RAM", "%.1f / %.1f GiB".format((mi.totalMem - mi.availMem) / gb, mi.totalMem / gb))
    kv("Screen", "${dm.widthPixels}x${dm.heightPixels}")
    // Battery only: the CPU thermal zones aren't readable on most devices, so that half always showed n/a.
    kv("Temp", if (bt != null) "battery %.1f°C".format(bt) else "n/a")
    sb.add("\n▤ Storage ────────────\n", p.cDim)
    kv("Disk", disk(Environment.getDataDirectory().path))
    kv("SD", if (sd != null) disk(sd) else "not inserted")
    sb.add("\n⚙ Software ───────────\n", p.cDim)
    kv("OS", "Android ${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT})")
    kv("Kernel", (System.getProperty("os.version") ?: "?").replace(Regex("-g[0-9a-f]{7,}.*$"), ""))
    kv("Shell", "Sorairo")
    kv("Apps", "${apps.size} (${allApps.size - apps.size} hidden)")
    kv("Theme", pal.name)
    sb.append("        ")
    appendPaletteRow(sb, listOf(
        p.cAnsi[1], p.cAnsi[2], p.cAnsi[3],
        p.cAnsi[4], p.cAnsi[5], p.cAnsi[6]
    ))
    sb.append("\n")
    sb.add("Up".padEnd(8), p.cBlue)
    lastUptimeStart = sb.length
    sb.add(uptimeText(), fg)
    lastUptimeEnd = sb.length
    lastUptimeColor = fg
    sb.append("\n")
    sb.add("\ntype help for commands\n", p.cDim)
}

/** Rates are shown in bytes per second (B/s, KB/s, MB/s, 1024-based), here and in the monitor graph. */
internal fun MainActivity.fmtSpeed(b: Long): String = formatSpeed(b)

internal fun MainActivity.headphones(): String? {
    return try {
        val am = getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val types = setOf(3, 4, 7, 8, 22, 26)
        val d = am.getDevices(AudioManager.GET_DEVICES_OUTPUTS).firstOrNull { it.type in types }
            ?: return null
        val n = d.productName?.toString().orEmpty()
        if (n.isEmpty() || n == Build.MODEL) "headphones" else n.take(16)
    } catch (_: Exception) {
        null
    }
}

@Suppress("DEPRECATION")
internal fun MainActivity.netLabel(): String {
    return try {
        val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val caps = cm.getNetworkCapabilities(cm.activeNetwork)
        when {
            caps == null -> "offline"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> {
                var s = "wifi"
                try {
                    val wm = applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
                    val ls = wm.connectionInfo.linkSpeed
                    if (ls > 0) s += " ${ls}M"
                } catch (_: Exception) {
                }
                s
            }
            caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "lte"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "eth"
            else -> "net"
        }
    } catch (_: Exception) {
        "net"
    }
}

internal fun MainActivity.sampleMonitorNetwork(): Pair<Float, Float>? {
    val now = SystemClock.elapsedRealtime()
    val rx = TrafficStats.getTotalRxBytes()
    val tx = TrafficStats.getTotalTxBytes()

    if (rx < 0L || tx < 0L) {
        monitorLastT = 0L
        return null
    }

    if (monitorLastT == 0L || rx < monitorLastRx || tx < monitorLastTx) {
        monitorLastT = now
        monitorLastRx = rx
        monitorLastTx = tx
        return null
    }

    val elapsed = now - monitorLastT
    if (elapsed <= 0L) return null

    val down = ((rx - monitorLastRx) * 1000f / elapsed).coerceAtLeast(0f)
    val up = ((tx - monitorLastTx) * 1000f / elapsed).coerceAtLeast(0f)
    monitorLastT = now
    monitorLastRx = rx
    monitorLastTx = tx
    return down to up
}
