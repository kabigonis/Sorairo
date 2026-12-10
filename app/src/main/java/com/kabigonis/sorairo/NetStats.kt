package com.kabigonis.sorairo

internal fun bandForFrequencyMhz(mhz: Int): String? = when (mhz) {
    in 2400..2500 -> "2.4 GHz"
    in 4900..5900 -> "5 GHz"
    in 5925..7125 -> "6 GHz"
    else -> null
}

/** Values of ScanResult.WIFI_STANDARD_*. */
internal fun wifiGeneration(standard: Int): String? = when (standard) {
    4 -> "Wi-Fi 4"
    5 -> "Wi-Fi 5"
    6 -> "Wi-Fi 6"
    8 -> "Wi-Fi 7"
    else -> null
}

internal data class PingStats(val lastMs: Long?, val lossPct: Int, val jitterMs: Long?)

/** A negative sample means the probe failed. */
internal fun pingStats(samples: List<Long>): PingStats {
    val ok = samples.filter { it >= 0 }
    val loss = if (samples.isEmpty()) 0 else (samples.size - ok.size) * 100 / samples.size
    val steps = ok.zipWithNext { a, b -> kotlin.math.abs(b - a) }
    return PingStats(
        samples.lastOrNull()?.takeIf { it >= 0 },
        loss,
        if (steps.isEmpty()) null else steps.sum() / steps.size
    )
}
