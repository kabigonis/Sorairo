package com.kabigonis.sorairo.palette

/**
 * Deterministic synthetic images for the palette tests. No java.util.Random: a plain integer LCG
 * with fixed constants and a plain HSV formula, so the pixels are identical on every JVM. The
 * generators below are line-for-line twins of the ones used to check these scenarios while writing
 * the tests.
 */
internal class Lcg(private var state: Long) {
    fun next(): Double {
        state = (state * 1103515245L + 12345L) and 0x7fffffffL
        return state / 2147483648.0
    }

    fun uniform(a: Double, b: Double): Double = a + (b - a) * next()
}

private fun halfUp(x: Double): Int = Math.floor(x + 0.5).toInt()

/** Opaque ARGB from hue (degrees), saturation and value (0-1). */
internal fun hsv(hue: Double, s: Double, v: Double): Int {
    val h = ((hue % 360.0) + 360.0) % 360.0
    val c = v * s
    val x = c * (1 - Math.abs((h / 60.0) % 2 - 1))
    val m = v - c
    val rgb = when ((h / 60.0).toInt()) {
        0 -> doubleArrayOf(c, x, 0.0)
        1 -> doubleArrayOf(x, c, 0.0)
        2 -> doubleArrayOf(0.0, c, x)
        3 -> doubleArrayOf(0.0, x, c)
        4 -> doubleArrayOf(x, 0.0, c)
        else -> doubleArrayOf(c, 0.0, x)
    }
    return argb(halfUp((rgb[0] + m) * 255), halfUp((rgb[1] + m) * 255), halfUp((rgb[2] + m) * 255))
}

internal fun argb(r: Int, g: Int, b: Int, a: Int = 0xFF): Int = (a shl 24) or (r shl 16) or (g shl 8) or b

internal object SyntheticImages {

    /** Only reds and oranges (hue 0-40 degrees) with a dark warm background. */
    fun redOrange(n: Int = 4096, seed: Long = 1): IntArray {
        val rnd = Lcg(seed)
        return IntArray(n) { i ->
            if (i % 3 == 0) {
                hsv(rnd.uniform(0.0, 20.0), rnd.uniform(0.5, 0.9), rnd.uniform(0.06, 0.16))
            } else {
                hsv(rnd.uniform(0.0, 40.0), rnd.uniform(0.55, 1.0), rnd.uniform(0.35, 1.0))
            }
        }
    }

    /** Eight distinct hue families (red .. magenta) over a dark blue-gray background. */
    fun multiHue(n: Int = 4096, seed: Long = 2): IntArray {
        val rnd = Lcg(seed)
        val cores = doubleArrayOf(0.0, 30.0, 60.0, 120.0, 180.0, 240.0, 285.0, 320.0)
        return IntArray(n) { i ->
            if (i % 4 == 0) {
                hsv(rnd.uniform(200.0, 260.0), rnd.uniform(0.2, 0.5), rnd.uniform(0.05, 0.14))
            } else {
                val h = cores[i % 8] + rnd.uniform(-8.0, 8.0)
                hsv(h, rnd.uniform(0.6, 1.0), rnd.uniform(0.5, 1.0))
            }
        }
    }

    /** Neutral grays only, from near black to near white. */
    fun gray(n: Int = 4096, seed: Long = 3): IntArray {
        val rnd = Lcg(seed)
        return IntArray(n) {
            val g = halfUp(rnd.uniform(0.04, 0.95) * 255)
            argb(g, g, g)
        }
    }

    /**
     * A warm scene (red .. yellow-green) with about 1.2% blue speckle: a cool hue that covers less
     * than MIN_ACCENT_HUE_SUPPORT of the frame. Wide enough that the image is not classified as
     * monochrome, so it goes down the chromatic path.
     */
    fun warmWithCoolSpeck(n: Int = 4096, seed: Long = 5, speck: Double = 0.012): IntArray {
        val rnd = Lcg(seed)
        val hs = doubleArrayOf(5.0, 25.0, 50.0, 80.0, 110.0)
        return IntArray(n) { i ->
            val r = rnd.next()
            if (r < speck) {
                hsv(rnd.uniform(215.0, 245.0), rnd.uniform(0.7, 1.0), rnd.uniform(0.6, 1.0))
            } else if (i % 4 == 0) {
                hsv(rnd.uniform(0.0, 30.0), rnd.uniform(0.4, 0.8), rnd.uniform(0.05, 0.14))
            } else {
                val idx = (rnd.next() * 5).toInt()
                hsv(hs[idx] + rnd.uniform(-6.0, 6.0), rnd.uniform(0.6, 1.0), rnd.uniform(0.45, 1.0))
            }
        }
    }

    fun toRgb(pixels: IntArray): List<Rgb> =
        pixels.map { Rgb(((it shr 16) and 0xFF).toDouble(), ((it shr 8) and 0xFF).toDouble(), (it and 0xFF).toDouble()) }
}

internal fun hueOf(hex: String): Double = AetherColor.hexToOklch(hex).h

internal fun hueDistance(a: Double, b: Double): Double = PaletteAnalysis.calculateHueDistance(a, b)
