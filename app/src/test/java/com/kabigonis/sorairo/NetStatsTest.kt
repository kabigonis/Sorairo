package com.kabigonis.sorairo

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class NetStatsTest {
    @Test fun bands() {
        assertEquals("2.4 GHz", bandForFrequencyMhz(2437))
        assertEquals("5 GHz", bandForFrequencyMhz(5180))
        assertEquals("6 GHz", bandForFrequencyMhz(5955))
        assertNull(bandForFrequencyMhz(-1))
    }

    @Test fun ping() {
        assertEquals(PingStats(30L, 25, 15L), pingStats(listOf(20L, -1L, 40L, 30L)))
        assertEquals(PingStats(null, 0, null), pingStats(emptyList()))
    }
}
