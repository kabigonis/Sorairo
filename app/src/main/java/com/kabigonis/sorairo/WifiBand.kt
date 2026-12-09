package com.kabigonis.sorairo

/** Wi-Fi band label for a channel frequency in MHz, or null when it isn't a known Wi-Fi band (e.g. -1 = unknown). */
internal fun bandForFrequencyMhz(mhz: Int): String? = when (mhz) {
    in 2400..2500 -> "2.4 GHz"
    in 4900..5900 -> "5 GHz"
    in 5925..7125 -> "6 GHz"
    else -> null
}
