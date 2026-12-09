package com.kabigonis.sorairo

/** Pure maths for the built-in speed test and its gauge. */

/** Megabits per second for [bytes] moved in [seconds]. 0 for non-positive time. */
internal fun speedMbps(bytes: Long, seconds: Double): Double =
    if (seconds <= 0.0 || bytes <= 0L) 0.0 else bytes * 8.0 / seconds / 1e6

/** Exponential smoothing for the live reading. alpha 1 = no smoothing. */
internal fun smoothSpeed(previous: Double, sample: Double, alpha: Double = 0.3): Double =
    if (previous <= 0.0) sample else previous + (sample - previous) * alpha.coerceIn(0.0, 1.0)

/** Gauge marks in Mbps. Each gap takes the same share of the arc, so slow speeds stay readable. */
internal val GAUGE_MARKS = doubleArrayOf(0.0, 1.0, 5.0, 10.0, 50.0, 100.0, 250.0, 500.0, 1000.0)

/** 0..1 position on the arc for a speed, piecewise-linear between [GAUGE_MARKS]. Capped at 1000 Mbps. */
internal fun gaugeFraction(mbps: Double): Double {
    if (mbps.isNaN() || mbps <= 0.0) return 0.0
    if (mbps >= GAUGE_MARKS.last()) return 1.0
    val segments = GAUGE_MARKS.size - 1
    for (i in 0 until segments) {
        val lo = GAUGE_MARKS[i]
        val hi = GAUGE_MARKS[i + 1]
        if (mbps <= hi) return (i + (mbps - lo) / (hi - lo)) / segments
    }
    return 1.0
}

/** Arc start angle in degrees (Canvas convention, 0 = 3 o'clock, clockwise): lower left. */
internal const val GAUGE_START_DEG = 135f

/** Arc sweep for a full gauge. */
internal const val GAUGE_SWEEP_DEG = 270f

/** Sweep angle in degrees for a speed. */
internal fun gaugeSweepDeg(mbps: Double): Float = (gaugeFraction(mbps) * GAUGE_SWEEP_DEG).toFloat()

/** "0.0", "12.3", "123", "1000": one decimal below 100, whole numbers above. */
internal fun formatMbps(mbps: Double): String = when {
    mbps.isNaN() || mbps < 0.0 -> "0.0"
    mbps < 100.0 -> String.format(java.util.Locale.US, "%.1f", mbps)
    else -> String.format(java.util.Locale.US, "%.0f", mbps)
}
