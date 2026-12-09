package com.kabigonis.sorairo

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class WifiBandTest {
    @Test fun twoPointFour() {
        assertEquals("2.4 GHz", bandForFrequencyMhz(2412))
        assertEquals("2.4 GHz", bandForFrequencyMhz(2400))
        assertEquals("2.4 GHz", bandForFrequencyMhz(2500))
    }

    @Test fun five() {
        assertEquals("5 GHz", bandForFrequencyMhz(5180))
        assertEquals("5 GHz", bandForFrequencyMhz(4900))
        assertEquals("5 GHz", bandForFrequencyMhz(5900))
    }

    @Test fun six() {
        assertEquals("6 GHz", bandForFrequencyMhz(5955))
        assertEquals("6 GHz", bandForFrequencyMhz(5925))
        assertEquals("6 GHz", bandForFrequencyMhz(7125))
    }

    @Test fun unknownIsNull() {
        assertNull(bandForFrequencyMhz(-1))
        assertNull(bandForFrequencyMhz(0))
        assertNull(bandForFrequencyMhz(2399))
        assertNull(bandForFrequencyMhz(2501))
        assertNull(bandForFrequencyMhz(5901))
        assertNull(bandForFrequencyMhz(5924))
        assertNull(bandForFrequencyMhz(7126))
    }
}
