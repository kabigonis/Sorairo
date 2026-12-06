package com.kabigonis.sorairo

import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.round
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Theme match: builds a Sorairo theme from a wallpaper's pixels.
 *
 * The pixels are clustered in CIELAB (where distance is close to how different two colors look),
 * the background comes from the dominant dark (or light) cluster, and the six ANSI hues are taken
 * from the image where it has them and synthesized at the same lightness and chroma where it
 * doesn't, so the set always reads as one palette. The result is a colors.toml that
 * [OmarchyThemes.fromColorsToml] reads like any other theme.
 *
 * No Android classes in here, so it runs in plain JVM unit tests.
 */
object ThemeMatch {

    /** Lightness and chroma the six role colors are drawn at. */
    enum class Style(val key: String, val lightness: Double, val chroma: Double) {
        PASTEL("pastel", 80.0, 36.0),
        MUTED("muted", 70.0, 24.0),
        BRIGHT("bright", 74.0, 62.0),
        COLORFUL("colorful", 68.0, 74.0),
        MATERIAL("material", 79.0, 34.0)
    }

    /** [toml] is the colors.toml text. [style] is the style actually used (resolved when auto). */
    class Generated(val style: Style, val light: Boolean, val toml: String)

    internal class Cluster(val l: Double, val a: Double, val b: Double, val weight: Double) {
        val chroma: Double = hypot(a, b)
        val hue: Double = (Math.toDegrees(atan2(b, a)) + 360.0) % 360.0
    }

    private val ROLES = listOf("red", "green", "yellow", "blue", "magenta", "cyan")
    private val ROLE_HUE = mapOf(
        "red" to 25.0, "yellow" to 95.0, "green" to 140.0,
        "cyan" to 200.0, "blue" to 265.0, "magenta" to 330.0
    )
    private val ROLE_LIGHTNESS = mapOf(
        "red" to 0.0, "yellow" to 8.0, "green" to 3.0,
        "cyan" to 4.0, "blue" to -4.0, "magenta" to -2.0
    )

    // ---------------------------------------------------------------- public API

    /**
     * [pixels] are ARGB ints, ideally a small downscaled copy (64 x 64 is plenty).
     * [style] null means auto: picked from how colorful the image is.
     * Null when the image has no usable pixels.
     */
    fun generate(pixels: IntArray, style: Style? = null, light: Boolean = false): Generated? {
        val clusters = clusterPixels(pixels)
        if (clusters.isEmpty()) return null

        val backgroundPool: List<Cluster> = if (light) {
            clusters.filter { it.l > 60.0 }.ifEmpty { listOf(clusters.maxByOrNull { it.l }!!) }
        } else {
            clusters.filter { it.l < 40.0 }.ifEmpty { listOf(clusters.minByOrNull { it.l }!!) }
        }
        val bgCluster = backgroundPool.maxByOrNull { it.weight }!!

        val used = style ?: autoStyle(clusters, bgCluster)
        val roleLightness = used.lightness - if (light) 28.0 else 0.0
        val roleChroma = used.chroma

        // The image's key color: vivid and well represented, not the background.
        val keyCluster = clusters
            .filter { it !== bgCluster && it.l >= 25.0 && it.l <= 92.0 && it.chroma >= 18.0 }
            .maxByOrNull { sqrt(it.weight) * it.chroma }
        val keyHue = keyCluster?.hue ?: ROLE_HUE.getValue("blue")

        val bgLightness = if (light) bgCluster.l.coerceIn(93.0, 97.0) else (bgCluster.l * 0.7).coerceIn(6.0, 16.0)
        var bgChroma = min(bgCluster.chroma, if (light) 8.0 else 14.0)
        var bgHue = bgCluster.hue
        if (bgCluster.chroma < (if (light) 3.0 else 8.0) && keyCluster != null) {
            // A near-neutral background takes a faint tint of the image's key color.
            // (Light backgrounds keep their own hue unless they are truly gray: cream stays cream.)
            bgHue = keyCluster.hue
            bgChroma = min(keyCluster.chroma * 0.3, if (light) 6.0 else 10.0)
        }
        val fgLightness = if (light) 24.0 else 87.0
        val dimLightness = bgLightness + (fgLightness - bgLightness) * 0.45

        val colors = LinkedHashMap<String, Int>()
        colors["background"] = lchToArgb(bgLightness, bgChroma, bgHue)
        colors["foreground"] = lchToArgb(fgLightness, min(bgChroma, 8.0), bgHue)
        colors["dark_foreground"] = lchToArgb(dimLightness, min(bgChroma, 10.0), bgHue)

        val brightStep = if (light) -8.0 else 8.0
        for (role in ROLES) {
            val target = ROLE_HUE.getValue(role)
            val near = clusters.filter {
                it !== bgCluster && it.chroma >= 14.0 && it.l >= 20.0 && hueDiff(it.hue, target) <= 35.0
            }
            var hue: Double
            val chroma: Double
            val found = near.maxByOrNull { sqrt(it.weight) * it.chroma }
            if (found != null) {
                hue = found.hue
                val off = hueDiff(hue, target)
                // Drift toward the image's flavor, but never so far the color stops reading as its role.
                if (off > 22.0) hue = hueToward(target, hue, 22.0 / off)
                chroma = roleChroma * (0.8 + 0.2 * min(1.0, found.chroma / 50.0))
            } else {
                hue = target
                chroma = roleChroma * 0.72
            }
            if (used == Style.MATERIAL) hue = hueToward(hue, keyHue, 0.3)
            val lightness = roleLightness + ROLE_LIGHTNESS.getValue(role)
            colors[role] = lchToArgb(lightness, chroma, hue)
            colors["bright_$role"] = lchToArgb(lightness + brightStep, chroma * 1.08, hue)
        }

        val accentHue: Double
        val accentChroma: Double
        val accent: Int
        if (keyCluster != null) {
            accentHue = keyCluster.hue
            accentChroma = keyCluster.chroma
            accent = lchToArgb(roleLightness, max(roleChroma, min(keyCluster.chroma, roleChroma * 1.2)), keyCluster.hue)
        } else {
            accentHue = ROLE_HUE.getValue("blue")
            accentChroma = roleChroma
            accent = colors.getValue("blue")
        }
        val selectionLightness = if (light) bgLightness - 9.0 else bgLightness + 10.0
        val selection = lchToArgb(selectionLightness, min(accentChroma * 0.45, 22.0), accentHue)

        val sb = StringBuilder()
        sb.append("mode = \"").append(if (light) "light" else "dark").append("\"\n")
        fun put(key: String, value: Int) {
            sb.append(key).append(" = \"").append(hex(value)).append("\"\n")
        }
        put("accent", accent)
        // Sorairo's own accent slot (the others only describe ANSI yellow/blue/green).
        put("sorairo_accent", accent)
        put("selection", selection)
        put("muted", colors.getValue("dark_foreground"))
        put("background", colors.getValue("background"))
        put("foreground", colors.getValue("foreground"))
        put("bright_foreground", colors.getValue("foreground"))
        put("dark_foreground", colors.getValue("dark_foreground"))
        for (role in ROLES) {
            put(role, colors.getValue(role))
            put("bright_$role", colors.getValue("bright_$role"))
        }
        return Generated(used, light, sb.toString())
    }

    /** "AAA", "AA", "A" (3:1, fine for large text) or "low", from a WCAG contrast ratio. */
    fun badge(ratio: Double): String = when {
        ratio >= 7.0 -> "AAA"
        ratio >= 4.5 -> "AA"
        ratio >= 3.0 -> "A"
        else -> "low"
    }

    /**
     * The candidate whose 16 ANSI colors are nearest to [target], as (index, mean CIELAB distance).
     * The background counts triple: it is most of what a theme looks like.
     */
    fun closest(target: List<Int>, candidates: List<List<Int>>): Pair<Int, Double>? {
        if (target.size < 8) return null
        val t = target.take(8).map { toLab(it) }
        var bestIndex = -1
        var best = Double.MAX_VALUE
        candidates.forEachIndexed { index, colors ->
            if (colors.size < 8) return@forEachIndexed
            var sum = 0.0
            var weights = 0.0
            for (i in 0 until 8) {
                val w = if (i == 0) 3.0 else 1.0
                val c = toLab(colors[i])
                val d = sqrt(
                    (t[i][0] - c[0]).pow(2) + (t[i][1] - c[1]).pow(2) + (t[i][2] - c[2]).pow(2)
                )
                sum += d * w
                weights += w
            }
            val mean = sum / weights
            if (mean < best) {
                best = mean
                bestIndex = index
            }
        }
        return if (bestIndex < 0) null else bestIndex to best
    }

    // ---------------------------------------------------------------- style

    /** More colorful images get a more colorful style; near-gray ones stay muted. */
    internal fun autoStyle(clusters: List<Cluster>, background: Cluster): Style {
        val pool = clusters.filter { it !== background && it.l > 20.0 }
        val total = pool.sumOf { it.weight }
        if (total <= 0.0) return Style.MUTED
        val average = pool.sumOf { it.chroma * it.weight } / total
        return when {
            average < 18.0 -> Style.MUTED
            average < 32.0 -> Style.PASTEL
            average < 50.0 -> Style.BRIGHT
            else -> Style.COLORFUL
        }
    }

    // ---------------------------------------------------------------- clustering

    /** k-means in CIELAB with a deterministic start, so the same image always gives the same theme. */
    internal fun clusterPixels(pixels: IntArray, k: Int = 16, iterations: Int = 12): List<Cluster> {
        var count = 0
        for (p in pixels) if ((p ushr 24) >= 128) count++
        if (count == 0) return emptyList()
        val l = DoubleArray(count)
        val a = DoubleArray(count)
        val b = DoubleArray(count)
        var n = 0
        for (p in pixels) {
            if ((p ushr 24) < 128) continue
            val lab = toLab(p)
            l[n] = lab[0]; a[n] = lab[1]; b[n] = lab[2]
            n++
        }

        fun sq(i: Int, cl: Double, ca: Double, cb: Double): Double {
            val dl = l[i] - cl
            val da = a[i] - ca
            val db = b[i] - cb
            return dl * dl + da * da + db * db
        }

        val cL = DoubleArray(k)
        val cA = DoubleArray(k)
        val cB = DoubleArray(k)
        val ml = l.average()
        val ma = a.average()
        val mb = b.average()
        var first = 0
        var firstDist = Double.MAX_VALUE
        for (i in 0 until n) {
            val d = sq(i, ml, ma, mb)
            if (d < firstDist) { firstDist = d; first = i }
        }
        cL[0] = l[first]; cA[0] = a[first]; cB[0] = b[first]
        var centers = 1
        val nearest = DoubleArray(n) { sq(it, cL[0], cA[0], cB[0]) }
        while (centers < k) {
            var far = 0
            var farDist = -1.0
            for (i in 0 until n) {
                if (nearest[i] > farDist) { farDist = nearest[i]; far = i }
            }
            if (farDist <= 1e-6) break
            cL[centers] = l[far]; cA[centers] = a[far]; cB[centers] = b[far]
            centers++
            for (i in 0 until n) {
                val d = sq(i, cL[centers - 1], cA[centers - 1], cB[centers - 1])
                if (d < nearest[i]) nearest[i] = d
            }
        }

        val assign = IntArray(n)
        fun assignAll() {
            for (i in 0 until n) {
                var bestJ = 0
                var bestD = Double.MAX_VALUE
                for (j in 0 until centers) {
                    val d = sq(i, cL[j], cA[j], cB[j])
                    if (d < bestD) { bestD = d; bestJ = j }
                }
                assign[i] = bestJ
            }
        }
        repeat(iterations) {
            assignAll()
            val sumL = DoubleArray(centers)
            val sumA = DoubleArray(centers)
            val sumB = DoubleArray(centers)
            val size = IntArray(centers)
            for (i in 0 until n) {
                val j = assign[i]
                sumL[j] += l[i]; sumA[j] += a[i]; sumB[j] += b[i]; size[j]++
            }
            for (j in 0 until centers) {
                if (size[j] > 0) {
                    cL[j] = sumL[j] / size[j]
                    cA[j] = sumA[j] / size[j]
                    cB[j] = sumB[j] / size[j]
                }
            }
        }
        assignAll()
        val size = IntArray(centers)
        for (i in 0 until n) size[assign[i]]++
        val out = ArrayList<Cluster>()
        for (j in 0 until centers) {
            if (size[j] > 0) out += Cluster(cL[j], cA[j], cB[j], size[j].toDouble() / n)
        }
        return out
    }

    // ---------------------------------------------------------------- color math

    private const val XN = 0.95047
    private const val YN = 1.0
    private const val ZN = 1.08883

    private fun toLinear(v: Int): Double {
        val c = v / 255.0
        return if (c <= 0.04045) c / 12.92 else ((c + 0.055) / 1.055).pow(2.4)
    }

    private fun fromLinear(value: Double): Double {
        val c = max(0.0, value)
        val v = if (c <= 0.0031308) 12.92 * c else 1.055 * c.pow(1.0 / 2.4) - 0.055
        return v * 255.0
    }

    /** [L, a, b] of an sRGB color (alpha ignored), D65. */
    internal fun toLab(argb: Int): DoubleArray {
        val rl = toLinear((argb shr 16) and 0xFF)
        val gl = toLinear((argb shr 8) and 0xFF)
        val bl = toLinear(argb and 0xFF)
        val x = 0.4124564 * rl + 0.3575761 * gl + 0.1804375 * bl
        val y = 0.2126729 * rl + 0.7151522 * gl + 0.0721750 * bl
        val z = 0.0193339 * rl + 0.1191920 * gl + 0.9503041 * bl
        fun f(t: Double): Double =
            if (t > 216.0 / 24389.0) Math.cbrt(t) else (24389.0 / 27.0 * t + 16.0) / 116.0
        val fx = f(x / XN)
        val fy = f(y / YN)
        val fz = f(z / ZN)
        return doubleArrayOf(116.0 * fy - 16.0, 500.0 * (fx - fy), 200.0 * (fy - fz))
    }

    private fun labToLinear(l: Double, a: Double, b: Double): DoubleArray {
        val fy = (l + 16.0) / 116.0
        val fx = fy + a / 500.0
        val fz = fy - b / 200.0
        fun inverse(t: Double): Double {
            val cube = t * t * t
            return if (cube > 216.0 / 24389.0) cube else (116.0 * t - 16.0) / (24389.0 / 27.0)
        }
        val x = XN * inverse(fx)
        val y = YN * inverse(fy)
        val z = ZN * inverse(fz)
        return doubleArrayOf(
            3.2404542 * x - 1.5371385 * y - 0.4985314 * z,
            -0.9692660 * x + 1.8760108 * y + 0.0415560 * z,
            0.0556434 * x - 0.2040259 * y + 1.0572252 * z
        )
    }

    private fun inGamut(l: Double, c: Double, h: Double): Boolean {
        val rad = Math.toRadians(h)
        val lin = labToLinear(l, c * cos(rad), c * sin(rad))
        return lin.all { it >= -1e-4 && it <= 1.0 + 1e-4 }
    }

    /** CIELAB lightness/chroma/hue to an opaque ARGB int; chroma is reduced until the color fits in sRGB. */
    internal fun lchToArgb(lightness: Double, chroma: Double, hue: Double): Int {
        val l = lightness.coerceIn(0.0, 100.0)
        var c = max(chroma, 0.0)
        if (!inGamut(l, c, hue)) {
            var lo = 0.0
            var hi = c
            repeat(18) {
                val mid = (lo + hi) / 2.0
                if (inGamut(l, mid, hue)) lo = mid else hi = mid
            }
            c = lo
        }
        val rad = Math.toRadians(hue)
        val lin = labToLinear(l, c * cos(rad), c * sin(rad))
        fun channel(v: Double): Int = round(fromLinear(v)).toInt().coerceIn(0, 255)
        return (0xFF shl 24) or (channel(lin[0]) shl 16) or (channel(lin[1]) shl 8) or channel(lin[2])
    }

    private fun hueDiff(a: Double, b: Double): Double {
        val d = abs(a - b) % 360.0
        return min(d, 360.0 - d)
    }

    /** Moves hue [a] the fraction [t] of the way to [b] along the shorter arc. */
    private fun hueToward(a: Double, b: Double, t: Double): Double {
        val d = ((b - a + 540.0) % 360.0) - 180.0
        return (((a + d * t) % 360.0) + 360.0) % 360.0
    }

    internal fun hex(argb: Int): String = "#%06x".format(argb and 0xFFFFFF)
}
