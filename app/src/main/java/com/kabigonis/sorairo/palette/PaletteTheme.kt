/*
 * Sorairo's own code (not ported from Aether): turns the 16 colors of [PaletteEngine] into the
 * colors.toml text that OmarchyThemes.fromColorsToml reads. Phase 2a of the palette engine.
 *
 * It writes the same keys, in the same order, as ThemeMatch.generate does, so the match tab can
 * switch from one to the other without touching anything downstream.
 *
 * Slot mapping (Aether's order -> colors.toml key):
 *    0 -> background            7 -> foreground          8 -> dark_foreground and muted
 *    1..6 -> red, green, yellow, blue, magenta, cyan     9..14 -> bright_red .. bright_cyan
 *   15 -> bright_foreground
 * Aether's own colors.toml export uses the same keys for the same slots.
 *
 * Worth knowing: OmarchyThemes builds Palette.fg from bright_foreground first and only then from
 * foreground, so the launcher's text color is engine slot 15, not slot 7. That is how every
 * Omarchy theme that defines bright_foreground already behaves in Sorairo; the toml itself keeps
 * both slots exactly.
 *
 * Two values Aether does not provide are decided here:
 *  - accent (written as accent and sorairo_accent): never invented, always one of slots 1..6.
 *    The most vivid (highest OKLCH chroma) of them that keeps a contrast of at least 3.5 against
 *    the background. Because it is one of the engine's own accents it can never be a hue the
 *    image doesn't have (in NORMAL mode the engine already folds accents into the image's hues).
 *    If none reaches 3.5 (cannot happen for engine output, whose accents are at least 4.5), the
 *    one with the best contrast is used. Ties go to the higher contrast, then the lower slot.
 *  - selection: the background nudged lighter (dark theme) or darker (light theme) in OKLab and
 *    tinted a quarter of the way toward the accent. The nudge is 0.09 of lightness, reduced in
 *    steps down to 0.015 until both text colors (slots 7 and 15) keep a contrast of at least 4.5
 *    on it. If even the smallest nudge breaks that, the plain background is used.
 *
 * No Android classes, so this runs in plain JVM unit tests.
 */
package com.kabigonis.sorairo.palette

import kotlin.math.hypot
import kotlin.math.max

object PaletteTheme {

    private val HEX = Regex("^#[0-9a-fA-F]{6}$")
    private val ROLES = listOf("red", "green", "yellow", "blue", "magenta", "cyan")

    private const val MIN_ACCENT_CONTRAST = 3.5
    private const val MIN_SELECTION_TEXT_CONTRAST = 4.5
    private const val SELECTION_TINT = 0.25
    private const val SELECTION_MIN_CHROMA_CAP = 0.07
    private val SELECTION_STEPS = doubleArrayOf(0.09, 0.07, 0.05, 0.03, 0.015)

    /**
     * Converts [colors] (exactly the 16 hex strings [PaletteEngine] returns, in Aether's slot
     * order) into colors.toml text. [light] must be the flag the engine was run with; it sets
     * `mode` and the direction of the selection nudge.
     *
     * Each color must be written as `#rrggbb` (either case; the output is lowercase).
     * Throws [PaletteException] when the list is not exactly 16 long or a color is malformed;
     * the message names the offending index. Nothing else is thrown for bad input. Callers that
     * prefer a null can use [toColorsTomlOrNull].
     */
    fun toColorsToml(colors: List<String>, light: Boolean): String {
        val c = validated(colors)
        val accent = pickAccent(c)
        val selection = pickSelection(c, accent, light)

        val sb = StringBuilder()
        sb.append("mode = \"").append(if (light) "light" else "dark").append("\"\n")
        fun put(key: String, value: String) {
            sb.append(key).append(" = \"").append(value).append("\"\n")
        }
        put("accent", accent)
        put("sorairo_accent", accent)
        put("selection", selection)
        put("muted", c[8])
        put("background", c[0])
        put("foreground", c[7])
        put("bright_foreground", c[15])
        put("dark_foreground", c[8])
        for ((i, role) in ROLES.withIndex()) {
            put(role, c[i + 1])
            put("bright_$role", c[i + 9])
        }
        return sb.toString()
    }

    /** Like [toColorsToml], but null instead of a [PaletteException]. */
    fun toColorsTomlOrNull(colors: List<String>, light: Boolean): String? =
        try {
            toColorsToml(colors, light)
        } catch (e: PaletteException) {
            null
        }

    /** The 16 colors, lowercased, or a [PaletteException] naming what is wrong. */
    private fun validated(colors: List<String>): List<String> {
        if (colors.size != PaletteConstants.ANSI_PALETTE_SIZE) {
            throw PaletteException("expected 16 colors, got ${colors.size}")
        }
        return colors.mapIndexed { i, hex ->
            if (!HEX.matches(hex)) {
                throw PaletteException("color $i is not a #rrggbb hex: '${hex.take(20)}'")
            }
            hex.lowercase()
        }
    }

    /** The accent: one of slots 1..6, as described in the file header. [c] is the validated list. */
    internal fun pickAccent(c: List<String>): String {
        val bg = c[0]
        fun contrast(i: Int) = AetherColor.contrastRatio(bg, c[i])
        fun chroma(i: Int) = AetherColor.goRound(AetherColor.hexToOklch(c[i]).c * 1000)

        val eligible = (1..6).filter { contrast(it) >= MIN_ACCENT_CONTRAST }
        val best = if (eligible.isNotEmpty()) {
            eligible.maxWithOrNull(
                compareBy<Int>({ chroma(it) }, { contrast(it) }, { -it })
            )!!
        } else {
            (1..6).maxWithOrNull(compareBy<Int>({ contrast(it) }, { -it }))!!
        }
        return c[best]
    }

    /** The selection color, as described in the file header. [c] is the validated list. */
    internal fun pickSelection(c: List<String>, accent: String, light: Boolean): String {
        val bg = AetherColor.hexToOklab(c[0])
        val acc = AetherColor.hexToOklab(accent)

        var a = bg.a + (acc.a - bg.a) * SELECTION_TINT
        var b = bg.b + (acc.b - bg.b) * SELECTION_TINT
        // Stay in the background's neighborhood: never more colorful than max(bg, 0.07).
        val cap = max(hypot(bg.a, bg.b), SELECTION_MIN_CHROMA_CAP)
        val chroma = hypot(a, b)
        if (chroma > cap && chroma > 0.0) {
            a = a * cap / chroma
            b = b * cap / chroma
        }

        for (step in SELECTION_STEPS) {
            val l = (if (light) bg.l - step else bg.l + step).coerceIn(0.0, 1.0)
            val candidate = AetherColor.oklabToHex(Oklab(l, a, b))
            if (AetherColor.contrastRatio(c[7], candidate) >= MIN_SELECTION_TEXT_CONTRAST &&
                AetherColor.contrastRatio(c[15], candidate) >= MIN_SELECTION_TEXT_CONTRAST
            ) {
                return candidate
            }
        }
        return c[0]
    }
}
