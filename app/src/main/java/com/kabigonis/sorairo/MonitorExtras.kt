package com.kabigonis.sorairo

import android.app.AppOpsManager
import android.app.usage.NetworkStats
import android.app.usage.NetworkStatsManager
import android.content.Context
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.TrafficStats
import android.net.wifi.WifiManager
import android.os.Build
import android.os.SystemClock
import java.net.Inet4Address
import java.util.Calendar

// Live network details for the monitor window. Anything Android hides shows as "--".

private val pings = ArrayList<Long>()
private var pingBusy = false
private var pingAt = 0L
private var packetCount = -1L
private var packetAt = 0L
private var packetRate: Long? = null
private var peakDown = 0f
private var peakUp = 0f
private var topApps: List<String> = emptyList()
private var topBusy = false
private var topAt = 0L

internal fun MainActivity.hasUsageAccess(): Boolean {
    val ops = getSystemService(Context.APP_OPS_SERVICE) as AppOpsManager
    @Suppress("DEPRECATION")
    val mode = ops.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, applicationInfo.uid, packageName)
    return mode == AppOpsManager.MODE_ALLOWED || (mode == AppOpsManager.MODE_DEFAULT &&
        checkSelfPermission("android.permission.PACKAGE_USAGE_STATS") == PackageManager.PERMISSION_GRANTED)
}

private fun packets(): Long {
    val rx = TrafficStats.getTotalRxPackets()
    val tx = TrafficStats.getTotalTxPackets()
    return if (rx < 0 || tx < 0) -1L else rx + tx
}

private fun bytes(b: Long): String = when {
    b < 0 -> "--"
    b >= 1L shl 30 -> "%.2f GB".format(b / 1073741824.0)
    else -> "%.1f MB".format(b / 1048576.0)
}

private data class WifiDetails(val ssid: String?, val freq: Int, val rssi: Int, val link: Int, val standard: Int)

@Suppress("DEPRECATION")
private fun MainActivity.wifiDetails(): WifiDetails? = try {
    val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
    val caps = cm.getNetworkCapabilities(cm.activeNetwork)
    if (caps?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) != true) null else {
        val i = (applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager).connectionInfo
        WifiDetails(
            i.ssid?.trim('"')?.takeIf { it.isNotBlank() && it != "<unknown ssid>" },
            i.frequency, i.rssi, i.linkSpeed,
            if (Build.VERSION.SDK_INT >= 30) i.wifiStandard else 0
        )
    }
} catch (_: Exception) {
    null
}

private fun MainActivity.linkLines(): List<String> = try {
    val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
    val lp = (underlyingNetwork(cm) ?: cm.activeNetwork)?.let { cm.getLinkProperties(it) }
    val ip = lp?.linkAddresses?.map { it.address }?.firstOrNull { it is Inet4Address }?.hostAddress
    val gw = lp?.routes?.firstOrNull { it.isDefaultRoute && it.gateway is Inet4Address }?.gateway?.hostAddress
    val dns = lp?.dnsServers?.mapNotNull { it.hostAddress }?.take(2)?.joinToString(" ")
    val mtu = if (Build.VERSION.SDK_INT >= 29) lp?.mtu?.takeIf { it > 0 } else null
    listOf(
        "if   ${lp?.interfaceName ?: "--"}  mtu ${mtu ?: "--"}",
        "ip   ${ip ?: "--"}  gw ${gw ?: "--"}",
        "dns  ${dns?.takeIf { it.isNotEmpty() } ?: "--"}"
    )
} catch (_: Exception) {
    listOf("if   --")
}

private fun MainActivity.probePing() {
    val now = SystemClock.elapsedRealtime()
    if (pingBusy || now - pingAt < 3000L) return
    pingBusy = true
    pingAt = now
    Thread {
        val ms = tcpPingMs("1.1.1.1", 443, 1500)
        handler.post {
            pings.add(ms)
            if (pings.size > 20) pings.removeAt(0)
            pingBusy = false
        }
    }.start()
}

private fun MainActivity.refreshTopApps() {
    val now = SystemClock.elapsedRealtime()
    if (topBusy || (topAt != 0L && now - topAt < 15000L)) return
    topBusy = true
    topAt = now
    Thread {
        val result = try {
            val stats = getSystemService(Context.NETWORK_STATS_SERVICE) as NetworkStatsManager
            val start = Calendar.getInstance().apply {
                set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0)
            }.timeInMillis
            val totals = HashMap<Int, Long>()
            @Suppress("DEPRECATION")
            for (type in intArrayOf(ConnectivityManager.TYPE_WIFI, ConnectivityManager.TYPE_MOBILE)) {
                try {
                    stats.querySummary(type, null, start, System.currentTimeMillis()).use { q ->
                        val b = NetworkStats.Bucket()
                        while (q.hasNextBucket()) {
                            q.getNextBucket(b)
                            totals[b.uid] = (totals[b.uid] ?: 0L) + b.rxBytes + b.txBytes
                        }
                    }
                } catch (_: Exception) {
                }
            }
            totals.entries.sortedByDescending { it.value }.take(5).map { (uid, total) ->
                val pkg = packageManager.getPackagesForUid(uid)?.firstOrNull()
                val name = pkg?.let {
                    try {
                        packageManager.getApplicationLabel(packageManager.getApplicationInfo(it, 0)).toString()
                    } catch (_: Exception) {
                        it.substringAfterLast('.')
                    }
                } ?: when (uid) {
                    NetworkStats.Bucket.UID_REMOVED -> "removed apps"
                    NetworkStats.Bucket.UID_TETHERING -> "tethering"
                    1000 -> "android system"
                    else -> "uid $uid"
                }
                "  ${name.take(18).padEnd(18)} ${bytes(total)}"
            }
        } catch (e: Exception) {
            listOf("  unavailable: ${e.javaClass.simpleName}")
        }
        handler.post {
            topApps = result
            topBusy = false
        }
    }.start()
}

/** Text for the monitor window, refreshed once a second while it is visible. */
internal fun MainActivity.monitorNetworkText(): String {
    probePing()
    val now = SystemClock.elapsedRealtime()
    val count = packets()
    if (now - packetAt >= 900L) {
        // Skip the rate after a long gap (window was hidden).
        packetRate = if (count >= 0 && packetCount >= 0 && now - packetAt < 3000L)
            (count - packetCount).coerceAtLeast(0L) * 1000L / (now - packetAt) else null
        packetCount = count
        packetAt = now
    }
    val down = sharedNetHistory.lastDown
    val up = sharedNetHistory.lastUp
    peakDown = maxOf(peakDown, down)
    peakUp = maxOf(peakUp, up)

    val out = ArrayList<String>()
    out.add("down ${fmtSpeed(down.toLong())}  up ${fmtSpeed(up.toLong())}")
    out.add("peak ${fmtSpeed(peakDown.toLong())}  ${fmtSpeed(peakUp.toLong())}")
    out.add("boot down ${bytes(TrafficStats.getTotalRxBytes())}  up ${bytes(TrafficStats.getTotalTxBytes())}")
    out.add("pkts ${packetRate?.let { "$it/s" } ?: "--"}")
    val ping = pingStats(pings)
    out.add("ping ${ping.lastMs ?: "--"} ms  loss ${ping.lossPct}%  jitter ${ping.jitterMs ?: "--"} ms")
    out.addAll(linkLines())
    val wifi = wifiDetails()
    if (wifi != null) {
        out.add("wifi ${wifi.ssid ?: "(name hidden)"}")
        out.add("     ${bandForFrequencyMhz(wifi.freq) ?: "--"}  ${wifiGeneration(wifi.standard) ?: "--"}")
        out.add("     ${if (wifi.rssi > -127) "${wifi.rssi} dBm" else "--"}  ${if (wifi.link > 0) "${wifi.link} Mbps link" else "--"}")
    }
    if (hasUsageAccess()) {
        refreshTopApps()
        out.add("top apps today")
        out.addAll(topApps)
    } else {
        out.add("top apps: needs usage access (run netdebug)")
    }
    return out.joinToString("\n")
}

/** Raw values for the `netdebug` terminal command. */
internal fun MainActivity.netDebugLines(): List<String> {
    val w = wifiDetails()
    return listOf(
        "rx/tx bytes    ${TrafficStats.getTotalRxBytes()} / ${TrafficStats.getTotalTxBytes()}",
        "rx/tx packets  ${TrafficStats.getTotalRxPackets()} / ${TrafficStats.getTotalTxPackets()}",
        "wifi freq/std  ${w?.freq ?: "--"} / ${w?.standard ?: "--"}",
        "wifi rssi/link ${w?.rssi ?: "--"} / ${w?.link ?: "--"}",
        "wifi name      ${if (w?.ssid != null) "visible" else "hidden"}",
        "usage access   ${hasUsageAccess()}",
        "grant: adb shell appops set $packageName GET_USAGE_STATS allow"
    ) + linkLines()
}
