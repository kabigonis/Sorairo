package com.kabigonis.sorairo.palette

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/**
 * Adapted from Aether's pixel_sampler_test.go. Aether's own tests decode WebP files and check
 * header limits; image decoding and scaling are out of scope here (the Android caller does them),
 * so these cover the part that is ported: the target size and the step / alpha sampling rule.
 */
class PixelSamplerTest {

    @Test
    fun scaledSizeKeepsAspectWithLongSide400() {
        assertEquals(400 to 225, PixelSampler.scaledSize(1920, 1080))
        assertEquals(225 to 400, PixelSampler.scaledSize(1080, 1920))
        assertEquals(400 to 400, PixelSampler.scaledSize(400, 400))
        assertEquals(400 to 267, PixelSampler.scaledSize(300, 200))
        assertEquals(400 to 300, PixelSampler.scaledSize(4000, 3000))
    }

    @Test
    fun scaledSizeNeverCollapsesToZero() {
        assertEquals(400 to 1, PixelSampler.scaledSize(1000, 1))
        assertEquals(1 to 400, PixelSampler.scaledSize(1, 1000))
    }

    @Test
    fun scaledSizeRejectsEmptyImages() {
        try {
            PixelSampler.scaledSize(0, 10)
            fail("zero width must be rejected")
        } catch (expected: IllegalArgumentException) {
        }
    }

    @Test
    fun smallImagesAreSampledFully() {
        val pixels = IntArray(100 * 100) { argb(it % 256, 10, 20) }
        assertEquals(10000, PixelSampler.sample(pixels, 100, 100).size)
    }

    @Test
    fun largeImagesAreSteppedDown() {
        // 400 x 400 = 160,000 pixels -> step 3 in x and y -> 134 x 134 samples, under the 50,000 cap.
        val pixels = IntArray(400 * 400) { argb(1, 2, 3) }
        val sampled = PixelSampler.sample(pixels, 400, 400)
        assertEquals(134 * 134, sampled.size)
        assertTrue(sampled.size <= PixelSampler.MAX_PIXELS_TO_SAMPLE)
    }

    @Test
    fun transparentPixelsAreSkipped() {
        val width = 10
        val pixels = IntArray(width * 10) { i -> if (i % 2 == 0) argb(200, 0, 0, 0xFF) else argb(0, 0, 200, 0x00) }
        val sampled = PixelSampler.sample(pixels, width, 10)
        assertEquals(50, sampled.size)
        assertTrue(sampled.all { (it ushr 24) == 0xFF })
        // Alpha 127 is skipped, alpha 128 is kept.
        val edge = intArrayOf(argb(1, 1, 1, 127), argb(2, 2, 2, 128))
        assertEquals(1, PixelSampler.sample(edge, 2, 1).size)
    }

    @Test
    fun rejectsTooSmallArray() {
        try {
            PixelSampler.sample(IntArray(5), 4, 4)
            fail("array smaller than width * height must be rejected")
        } catch (expected: IllegalArgumentException) {
        }
    }
}
