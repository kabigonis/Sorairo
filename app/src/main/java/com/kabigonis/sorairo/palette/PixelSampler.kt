/*
 * Kotlin port of the sampling rule in Aether's internal/extraction/pixel_sampler.go.
 *
 * Original: https://github.com/omacom/aether (MIT License, Copyright (c) 2026 omacom).
 * See THIRD_PARTY.md for the full licence text.
 *
 * Aether's rule, which the UI integration must follow before calling [PaletteEngine]:
 *  1. Scale the image to fit 400 x 400, keeping the aspect ratio (the long side becomes 400, the
 *     short side is rounded and at least 1). Aether uses Catmull-Rom interpolation, a 4x4 cubic
 *     kernel that keeps small vivid features. On Android, scale with a high-quality filter
 *     (Bitmap.createScaledBitmap with filter = true is bilinear, a little softer).
 *  2. Walk the scaled image with a step of max(1, floor(width * height / 50000)) in both x and y,
 *     so at most about 50,000 pixels are taken.
 *  3. Skip pixels with alpha < 128.
 *
 * This file does steps 2 and 3 and computes the size for step 1. It does not decode or scale
 * images (out of scope for the engine: no Android classes here).
 */
package com.kabigonis.sorairo.palette

import kotlin.math.floor
import kotlin.math.max

object PixelSampler {
    const val IMAGE_SCALE_SIZE = PaletteConstants.IMAGE_SCALE_SIZE
    const val MAX_PIXELS_TO_SAMPLE = PaletteConstants.MAX_PIXELS_TO_SAMPLE
    const val MIN_ALPHA = 128

    /** Width and height to scale a [srcWidth] x [srcHeight] image to before sampling. */
    fun scaledSize(srcWidth: Int, srcHeight: Int): Pair<Int, Int> {
        require(srcWidth > 0 && srcHeight > 0) { "image size must be positive" }
        return if (srcWidth >= srcHeight) {
            val h = AetherColor.goRound(srcHeight.toDouble() * IMAGE_SCALE_SIZE / srcWidth.toDouble()).toInt()
            IMAGE_SCALE_SIZE to max(h, 1)
        } else {
            val w = AetherColor.goRound(srcWidth.toDouble() * IMAGE_SCALE_SIZE / srcHeight.toDouble()).toInt()
            max(w, 1) to IMAGE_SCALE_SIZE
        }
    }

    /**
     * Samples an already scaled image: [argb] holds [width] x [height] ARGB pixels row by row.
     * Returns the sampled pixels (ARGB), without the transparent ones.
     */
    fun sample(argb: IntArray, width: Int, height: Int): IntArray {
        require(width > 0 && height > 0) { "image size must be positive" }
        require(argb.size >= width * height) { "pixel array is smaller than width * height" }
        val total = width * height
        val step = max(1.0, floor(total.toDouble() / MAX_PIXELS_TO_SAMPLE)).toInt()

        val out = ArrayList<Int>()
        var y = 0
        while (y < height) {
            var x = 0
            while (x < width) {
                val px = argb[y * width + x]
                if ((px ushr 24) >= MIN_ALPHA) out.add(px)
                x += step
            }
            y += step
        }
        return out.toIntArray()
    }
}
