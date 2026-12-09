/*
 * Kotlin port of Aether's internal/color package: types.go, oklab.go, convert.go and
 * accessibility.go (sRGB, OKLab, OKLCH, HSL, hex, WCAG contrast ratio).
 *
 * Original: https://github.com/omacom/aether (MIT License, Copyright (c) 2026 omacom).
 * See THIRD_PARTY.md for the full licence text. Code only; no Aether assets are used.
 *
 * KNOWN UPSTREAM QUIRK, ported as is on purpose (needs a decision from the coordinator):
 *  The third row of Aether's forward matrix in rgbToOklab (0.0883024619, 0.2164557844,
 *  0.6952417517) is not the row in Bjorn Ottosson's published OKLab (0.0883024619, 0.2817188376,
 *  0.6299787005), while the inverse matrix in oklabToRgb IS Ottosson's. So RGB -> OKLab -> RGB does
 *  not round-trip: over 5,000 random colors the median per-channel error is 8/255 (90th percentile
 *  32, max 89), mostly in lightness and chroma of saturated colors; hue moves only about 2 degrees
 *  (max 6). Pure grays, #ff0000 and #00ff00 are unaffected. Aether's own TypeScript frontend
 *  (frontend/src/lib/utils/color.ts) uses Ottosson's row; only the Go backend does not.
 *  OKLCH_ANSI_HUES in PaletteConstants were calibrated through this matrix (green 139.1 here vs
 *  142.5 with Ottosson's row), so fixing the row also means recalibrating those hues. Until that is
 *  decided, this port matches Aether's Go output. ColorMathTest pins the matrix to the hue constants.
 *
 * Differences from the Go original (none change results beyond the last bit):
 *  - Go's math.Round rounds halves away from zero; kotlin.math.round rounds halves to even.
 *    [goRound] reproduces Go.
 *  - Go's math.Cbrt and java.lang.Math.cbrt can differ in the last ulp.
 *  - No Android classes in here, so everything runs in JVM unit tests.
 */
package com.kabigonis.sorairo.palette

import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.truncate

/** RGB with channels 0-255 (kept as Double like the Go original). */
internal data class Rgb(val r: Double, val g: Double, val b: Double)

/** H 0-360, S and L 0-100. */
internal data class Hsl(val h: Double, val s: Double, val l: Double)

/** L 0 (black) to 1 (white); a and b roughly -0.4 to 0.4. */
internal data class Oklab(val l: Double, val a: Double, val b: Double)

/** Polar OKLab: L 0-1, C chroma (0 gray to ~0.37), H hue in degrees 0-360. */
internal data class Oklch(val l: Double, val c: Double, val h: Double)

internal object AetherColor {

    /** Go's math.Round: halves round away from zero. */
    fun goRound(x: Double): Double {
        if (x.isNaN() || x.isInfinite()) return x
        val t = truncate(x)
        return if (abs(x - t) >= 0.5) t + (if (x < 0) -1.0 else 1.0) else t
    }

    // ------------------------------------------------------------------ sRGB / OKLab

    private fun srgbToLinear(c: Double): Double =
        if (c <= 0.04045) c / 12.92 else ((c + 0.055) / 1.055).pow(2.4)

    private fun linearToSrgb(c: Double): Double =
        if (c <= 0.0031308) 12.92 * c else 1.055 * c.pow(1.0 / 2.4) - 0.055

    fun rgbToOklab(rgb: Rgb): Oklab = rgbToOklab(rgb.r, rgb.g, rgb.b)

    fun rgbToOklab(red: Double, green: Double, blue: Double): Oklab {
        val r = srgbToLinear(red / 255.0)
        val g = srgbToLinear(green / 255.0)
        val b = srgbToLinear(blue / 255.0)

        val l = 0.4122214708 * r + 0.5363325363 * g + 0.0514459929 * b
        val m = 0.2119034982 * r + 0.6806995451 * g + 0.1073969566 * b
        // NOTE: not Ottosson's published row (0.2817188376, 0.6299787005); see the file header.
        val s = 0.0883024619 * r + 0.2164557844 * g + 0.6952417517 * b

        val l1 = Math.cbrt(l)
        val m1 = Math.cbrt(m)
        val s1 = Math.cbrt(s)

        return Oklab(
            l = 0.2104542553 * l1 + 0.7936177850 * m1 - 0.0040720468 * s1,
            a = 1.9779984951 * l1 - 2.4285922050 * m1 + 0.4505937099 * s1,
            b = 0.0259040371 * l1 + 0.7827717662 * m1 - 0.8086757660 * s1
        )
    }

    /** Out-of-gamut values are clamped to sRGB, as in Aether. */
    fun oklabToRgb(lab: Oklab): Rgb {
        val l1 = lab.l + 0.3963377774 * lab.a + 0.2158037573 * lab.b
        val m1 = lab.l - 0.1055613458 * lab.a - 0.0638541728 * lab.b
        val s1 = lab.l - 0.0894841775 * lab.a - 1.2914855480 * lab.b

        val l = l1 * l1 * l1
        val m = m1 * m1 * m1
        val s = s1 * s1 * s1

        var r = +4.0767416621 * l - 3.3077115913 * m + 0.2309699292 * s
        var g = -1.2684380046 * l + 2.6097574011 * m - 0.3413193965 * s
        var b = -0.0041960863 * l - 0.7034186147 * m + 1.7076147010 * s

        r = max(0.0, min(1.0, r))
        g = max(0.0, min(1.0, g))
        b = max(0.0, min(1.0, b))

        return Rgb(
            goRound(linearToSrgb(r) * 255),
            goRound(linearToSrgb(g) * 255),
            goRound(linearToSrgb(b) * 255)
        )
    }

    fun oklabToOklch(lab: Oklab): Oklch {
        val c = sqrt(lab.a * lab.a + lab.b * lab.b)
        var h = atan2(lab.b, lab.a) * 180.0 / Math.PI
        if (h < 0) h += 360.0
        return Oklch(lab.l, c, h)
    }

    fun oklchToOklab(lch: Oklch): Oklab {
        val rad = lch.h * Math.PI / 180.0
        return Oklab(lch.l, lch.c * cos(rad), lch.c * sin(rad))
    }

    fun rgbToOklch(rgb: Rgb): Oklch = oklabToOklch(rgbToOklab(rgb))
    fun oklchToRgb(lch: Oklch): Rgb = oklabToRgb(oklchToOklab(lch))

    fun hexToOklab(hex: String): Oklab = rgbToOklab(hexToRgb(hex))
    fun hexToOklch(hex: String): Oklch = rgbToOklch(hexToRgb(hex))

    fun oklabToHex(lab: Oklab): String {
        val rgb = oklabToRgb(lab)
        return rgbToHex(rgb.r, rgb.g, rgb.b)
    }

    fun oklchToHex(lch: Oklch): String {
        val rgb = oklchToRgb(lch)
        return rgbToHex(rgb.r, rgb.g, rgb.b)
    }

    /** Euclidean OKLab distance, which tracks perceived difference. */
    fun oklabDistance(a: Oklab, b: Oklab): Double {
        val dl = a.l - b.l
        val da = a.a - b.a
        val db = a.b - b.b
        return sqrt(dl * dl + da * da + db * db)
    }

    // ------------------------------------------------------------------ hex / HSL

    private val HEX_PATTERN = Regex("^#?([a-fA-F0-9]{2})([a-fA-F0-9]{2})([a-fA-F0-9]{2})$")

    private fun clampByte(v: Double): Int {
        if (v <= 0) return 0
        if (v >= 255) return 255
        return goRound(v).toInt()
    }

    /** "#rrggbb" (the # is optional) to RGB. Invalid input gives black, as in Aether. */
    fun hexToRgb(hex: String): Rgb {
        val m = HEX_PATTERN.matchEntire(hex) ?: return Rgb(0.0, 0.0, 0.0)
        return Rgb(
            m.groupValues[1].toInt(16).toDouble(),
            m.groupValues[2].toInt(16).toDouble(),
            m.groupValues[3].toInt(16).toDouble()
        )
    }

    fun rgbToHex(r: Double, g: Double, b: Double): String {
        fun part(v: Double) = clampByte(v).toString(16).padStart(2, '0')
        return "#" + part(r) + part(g) + part(b)
    }

    fun rgbToHsl(r0: Double, g0: Double, b0: Double): Hsl {
        val r = r0 / 255
        val g = g0 / 255
        val b = b0 / 255

        val mx = max(r, max(g, b))
        val mn = min(r, min(g, b))
        var h: Double
        val s: Double
        val l = (mx + mn) / 2

        if (mx == mn) {
            h = 0.0
            s = 0.0
        } else {
            val d = mx - mn
            s = if (l > 0.5) d / (2 - mx - mn) else d / (mx + mn)
            h = when {
                mx == r -> {
                    var x = (g - b) / d
                    if (g < b) x += 6
                    x / 6
                }
                mx == g -> ((b - r) / d + 2) / 6
                else -> ((r - g) / d + 4) / 6
            }
        }
        return Hsl(h * 360, s * 100, l * 100)
    }

    private fun hue2rgb(p: Double, q: Double, t0: Double): Double {
        var t = t0
        if (t < 0) t += 1
        if (t > 1) t -= 1
        if (t < 1.0 / 6.0) return p + (q - p) * 6 * t
        if (t < 1.0 / 2.0) return q
        if (t < 2.0 / 3.0) return p + (q - p) * (2.0 / 3.0 - t) * 6
        return p
    }

    fun hslToRgb(h0: Double, s0: Double, l0: Double): Rgb {
        val h = h0 / 360
        val s = s0 / 100
        val l = l0 / 100
        val r: Double
        val g: Double
        val b: Double
        if (s == 0.0) {
            r = l; g = l; b = l
        } else {
            val q = if (l < 0.5) l * (1 + s) else l + s - l * s
            val p = 2 * l - q
            r = hue2rgb(p, q, h + 1.0 / 3.0)
            g = hue2rgb(p, q, h)
            b = hue2rgb(p, q, h - 1.0 / 3.0)
        }
        return Rgb(r * 255, g * 255, b * 255)
    }

    fun hslToHex(h: Double, s: Double, l: Double): String {
        val rgb = hslToRgb(h, s, l)
        return rgbToHex(rgb.r, rgb.g, rgb.b)
    }

    fun hexToHsl(hex: String): Hsl {
        val rgb = hexToRgb(hex)
        return rgbToHsl(rgb.r, rgb.g, rgb.b)
    }

    // ------------------------------------------------------------------ contrast

    private fun relativeLuminance(hex: String): Double {
        val rgb = hexToRgb(hex)
        fun lin(c: Double): Double {
            val s = c / 255
            return if (s <= 0.04045) s / 12.92 else ((s + 0.055) / 1.055).pow(2.4)
        }
        return 0.2126 * lin(rgb.r) + 0.7152 * lin(rgb.g) + 0.0722 * lin(rgb.b)
    }

    /** WCAG 2.0 contrast ratio between two hex colors, 1 to 21. */
    fun contrastRatio(hex1: String, hex2: String): Double {
        val l1 = relativeLuminance(hex1)
        val l2 = relativeLuminance(hex2)
        return (max(l1, l2) + 0.05) / (min(l1, l2) + 0.05)
    }
}
