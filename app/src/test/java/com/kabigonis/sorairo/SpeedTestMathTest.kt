package com.kabigonis.sorairo

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SpeedTestMathTest {
    @Test fun mbpsFromBytes() {
        assertEquals(80.0, speedMbps(10_000_000L, 1.0), 0.0001)
        assertEquals(8.0, speedMbps(10_000_000L, 10.0), 0.0001)
    }

    @Test fun mbpsGuardsBadInput() {
        assertEquals(0.0, speedMbps(1000L, 0.0), 0.0)
        assertEquals(0.0, speedMbps(1000L, -1.0), 0.0)
        assertEquals(0.0, speedMbps(0L, 1.0), 0.0)
        assertEquals(0.0, speedMbps(-5L, 1.0), 0.0)
    }

    @Test fun smoothingMovesTowardSample() {
        assertEquals(50.0, smoothSpeed(0.0, 50.0), 0.0001)
        assertEquals(13.0, smoothSpeed(10.0, 20.0, 0.3), 0.0001)
        assertEquals(20.0, smoothSpeed(10.0, 20.0, 1.0), 0.0001)
        assertEquals(10.0, smoothSpeed(10.0, 20.0, 0.0), 0.0001)
    }

    @Test fun gaugeEndsAndMarks() {
        assertEquals(0.0, gaugeFraction(0.0), 0.0)
        assertEquals(0.0, gaugeFraction(-3.0), 0.0)
        assertEquals(1.0, gaugeFraction(1000.0), 0.0)
        assertEquals(1.0, gaugeFraction(5000.0), 0.0)
        assertEquals(0.5, gaugeFraction(50.0), 0.0001)
        assertEquals(0.125, gaugeFraction(1.0), 0.0001)
    }

    @Test fun gaugeIsMonotonic() {
        var last = -1.0
        for (v in listOf(0.0, 0.5, 1.0, 3.0, 7.0, 20.0, 80.0, 200.0, 400.0, 900.0, 1000.0)) {
            val f = gaugeFraction(v)
            assertTrue(f > last || (f == 0.0 && last == -1.0))
            last = f
        }
    }

    @Test fun gaugeNaN() {
        assertEquals(0.0, gaugeFraction(Double.NaN), 0.0)
    }

    @Test fun sweepAngle() {
        assertEquals(0f, gaugeSweepDeg(0.0), 0f)
        assertEquals(135f, gaugeSweepDeg(50.0), 0.001f)
        assertEquals(270f, gaugeSweepDeg(1000.0), 0f)
    }

    @Test fun formatting() {
        assertEquals("0.0", formatMbps(0.0))
        assertEquals("12.3", formatMbps(12.34))
        assertEquals("123", formatMbps(123.4))
        assertEquals("0.0", formatMbps(-1.0))
    }
}
