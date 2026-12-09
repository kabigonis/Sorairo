/*
 * Kotlin port of Aether's internal/extraction/constants.go.
 *
 * Original: https://github.com/omacom/aether (MIT License, Copyright (c) 2026 omacom).
 * See THIRD_PARTY.md for the full licence text.
 *
 * Every value and threshold is kept exactly as in Aether (CacheVersion is dropped: there is no cache
 * here). The comments are shortened; the originals explain each value in more detail.
 */
package com.kabigonis.sorairo.palette

internal object PaletteConstants {
    const val ANSI_PALETTE_SIZE = 16

    // Sampling (see PixelSampler for how the caller applies these).
    const val IMAGE_SCALE_SIZE = 400
    const val MIN_PIXELS_TO_SAMPLE = 1000
    const val MAX_PIXELS_TO_SAMPLE = 50000

    // Dominant color extraction.
    const val DOMINANT_COLORS_TO_EXTRACT = 48

    // Chromatic weighting: pixels above the chroma threshold are duplicated in the median-cut pool,
    // graded by chroma, so a small vivid accent isn't drowned out by a large muted background.
    const val CHROMA_BOOST_THRESHOLD = 0.04
    const val CHROMA_BOOST_MAX_EXTRA = 3
    const val CHROMA_BOOST_RAMP_CHROMA = 0.16

    // How much a color's coverage nudges background/foreground choice, on top of lightness.
    const val BACKGROUND_DOMINANCE_WEIGHT = 0.6

    // Monochrome detection (OKLCH chroma based).
    const val MONOCHROME_CHROMA_THRESHOLD = 0.04
    const val MONOCHROME_IMAGE_THRESHOLD = 0.6
    const val HUE_CLUSTER_MAGNITUDE_THRESHOLD = 0.85

    // Colored pixels covering less than this share of the frame count as monochrome.
    const val MONO_CHROMATIC_COVERAGE_FLOOR = 0.06

    // Monochrome fold arcs (degrees of half-width) around the image's dominant hue.
    const val AUTO_MONO_ARC_DEG = 46.0
    const val EXPLICIT_MONO_ARC_DEG = 28.0

    const val MONO_CHROMA_FACTOR_FLOOR = 0.4
    const val MONO_ACCENT_MIN_L_STEP = 0.072

    // Chromatic accent normalization (the default path's "no invented hues" pass).
    const val ACCENT_CHROMA_FLOOR = 0.05
    const val ACCENT_CHROMA_CEIL = 0.16
    const val NEAR_ACHROMATIC_CHROMA = 0.03
    const val ACCENT_MIN_DELTA_E = 0.05
    const val ACCENT_SUPPORT_CHROMA = 0.04
    const val HUE_SUPPORT_TOL = 30.0
    const val MIN_ACCENT_HUE_SUPPORT = 0.025

    // Minimum average chroma for detectMonochromeTint to call an image tinted (JPEG noise floor).
    const val MIN_MEANINGFUL_TINT_CHROMA = 0.008

    // OKLCH scoring thresholds for matching a color to an ANSI slot.
    const val MIN_CHROMA_FOR_ANSI_MATCH = 0.035
    const val LOW_CHROMA_THRESHOLD = 0.05
    const val IDEAL_CHROMA_MIN = 0.06
    const val IDEAL_CHROMA_MAX = 0.20
    const val TOO_DARK_LIGHTNESS = 0.25
    const val TOO_BRIGHT_LIGHTNESS = 0.87

    // Contrast thresholds.
    const val MIN_CONTRAST_RATIO = 4.5
    const val MIN_HIGH_CONTRAST_RATIO = 7.0
    const val MIN_COMMENT_CONTRAST = 3.0
    const val MIN_FG_BG_CONTRAST = 7.0

    // Bright variants.
    const val BRIGHT_COLOR_LIGHTNESS_BOOST = 0.12
    const val BRIGHT_COLOR_SATURATION_BOOST = 1.1

    const val DARK_COLOR_THRESHOLD = 0.50

    /**
     * OKLCH hue targets for the six ANSI slots (red, green, yellow, blue, magenta, cyan), from the
     * pure sRGB primaries through the OKLab transform.
     */
    val OKLCH_ANSI_HUES = doubleArrayOf(29.2, 139.1, 111.3, 266.7, 326.4, 194.8)
}
