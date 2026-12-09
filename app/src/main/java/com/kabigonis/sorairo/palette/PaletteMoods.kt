/*
 * Kotlin port of Aether's internal/extraction/palette_moods.go: the mood modes fire, ocean,
 * forest, earthtone, neon, sunset, vaporwave, midnight and aurora.
 *
 * Original: https://github.com/omacom/aether (MIT License, Copyright (c) 2026 omacom).
 * See THIRD_PARTY.md for the full licence text.
 *
 * Each mood keeps the image's per-slot ANSI hue assignment (slot 1 stays red-ish, slot 4 blue-ish)
 * but pulls hues toward a mood anchor and clamps chroma and lightness to mood bands. Background and
 * foreground are mood-locked regardless of image content, because they carry the mood identity.
 * The mood numbers were generated from the Go source to avoid typing mistakes.
 *
 * Mood signatures (dark-mode targets):
 *                    bg L/C/H        ANSI L     C-band      tint    character
 * Fire (firelight)   0.09/0.045/28   0.62      0.07-0.12   0.28    warm but dim, not vivid
 * Ocean (deep)       0.10/0.050/240  0.60      0.09-0.14   0.28    deep, cool, immersive
 * Forest (woodland)  0.13/0.040/145  0.66      0.06-0.10   0.25    organic, muted, balanced
 * Earthtone (clay)   0.18/0.040/40   0.58      0.05-0.09   0.40    rustic, dim, low chroma
 * Neon (cyberpunk)   0.05/0.030/280  0.72      0.20-0.26   0.00    max chroma, high luminance
 * Sunset (golden)    0.12/0.060/350  0.70      0.12-0.18   0.32    rich, warm, saturated
 * Vaporwave (synth)  0.15/0.060/315  0.74      0.10-0.16   0.28    dreamy, glowing magenta
 * Midnight (peace)   0.07/0.035/250  0.62      0.07-0.12   0.20    deep indigo, subdued
 * Aurora (polar)     0.08/0.045/240  0.70      0.12-0.18   0.42    shimmery green-cyan glow
 */
package com.kabigonis.sorairo.palette

/** Everything that defines a mood. */
internal class MoodSpec(
    val bgDark: Oklch,
    val bgLight: Oklch,
    val fgDark: Oklch,
    val fgLight: Oklch,
    val ansiHueAnchor: Double,
    val ansiTintStrength: Double,
    val ansiChromaMin: Double,
    val ansiChromaMax: Double,
    val ansiLightnessDark: Double,
    val ansiLightnessLight: Double,
    val stagger: DoubleArray
)

internal object PaletteMoods {

    /**
     * Builds a palette from a [MoodSpec]. ANSI hues are pulled toward the mood anchor by the tint
     * strength (0 keeps the image hue, 1 replaces it), chroma is clamped into the mood's band, and
     * lightness sits at the mood's target plus the per-slot stagger.
     */
    fun moodPalette(dominantColors: List<String>, lightMode: Boolean, spec: MoodSpec): Array<String> {
        val bgRule = OklchRule(
            light = { _ -> spec.bgLight },
            dark = { _ -> spec.bgDark }
        )
        val fgRule = OklchRule(
            light = { _ -> spec.fgLight },
            dark = { _ -> spec.fgDark }
        )
        val ansiRule = OklchRule(
            light = { lch ->
                val h = PaletteModes.pullHueToward(lch.h, spec.ansiHueAnchor, spec.ansiTintStrength)
                Oklch(spec.ansiLightnessLight, PaletteModes.clampF(lch.c, spec.ansiChromaMin, spec.ansiChromaMax), h)
            },
            dark = { lch ->
                val h = PaletteModes.pullHueToward(lch.h, spec.ansiHueAnchor, spec.ansiTintStrength)
                Oklch(spec.ansiLightnessDark, PaletteModes.clampF(lch.c, spec.ansiChromaMin, spec.ansiChromaMax), h)
            }
        )
        return PaletteModes.transformChromaticPalette(dominantColors, lightMode, bgRule, fgRule, ansiRule, spec.stagger)
    }

    /**
     * GenerateFirePalette: bonfire warmth — deep dim ember bg, cream fg, warm-shifted dim ANSI.
     * Lightness sits below other warm moods so the palette feels like firelight, not daylight.
     */
    fun generateFirePalette(dominantColors: List<String>, lightMode: Boolean): Array<String> =
        moodPalette(
            dominantColors, lightMode,
            MoodSpec(
                bgDark = Oklch(0.09, 0.045, 28.0),
                bgLight = Oklch(0.95, 0.030, 45.0),
                fgDark = Oklch(0.90, 0.040, 55.0),
                fgLight = Oklch(0.22, 0.060, 20.0),
                ansiHueAnchor = 30.0,
                ansiTintStrength = 0.28,
                ansiChromaMin = 0.07,
                ansiChromaMax = 0.12,
                ansiLightnessDark = 0.62,
                ansiLightnessLight = 0.46,
                stagger = doubleArrayOf(-0.05, +0.01, +0.07, -0.04, -0.02, +0.03)
            )
        )

    /**
     * GenerateOceanPalette: deep-water immersion — blue-violet bg, cool sky fg, cool-shifted ANSI.
     * Lower lightness target than the surface-light moods (forest/sunset) for a "sunken" feel.
     */
    fun generateOceanPalette(dominantColors: List<String>, lightMode: Boolean): Array<String> =
        moodPalette(
            dominantColors, lightMode,
            MoodSpec(
                bgDark = Oklch(0.10, 0.050, 240.0),
                bgLight = Oklch(0.96, 0.030, 215.0),
                fgDark = Oklch(0.90, 0.035, 205.0),
                fgLight = Oklch(0.20, 0.055, 230.0),
                ansiHueAnchor = 220.0,
                ansiTintStrength = 0.28,
                ansiChromaMin = 0.09,
                ansiChromaMax = 0.14,
                ansiLightnessDark = 0.60,
                ansiLightnessLight = 0.44,
                stagger = doubleArrayOf(-0.05, +0.02, +0.06, -0.03, -0.01, +0.03)
            )
        )

    /**
     * GenerateForestPalette: balanced woodland — visible green-black bg, sage fg, lightly-tinted ANSI.
     * Lower chroma than fire/sunset because real forests read as muted, not vivid.
     */
    fun generateForestPalette(dominantColors: List<String>, lightMode: Boolean): Array<String> =
        moodPalette(
            dominantColors, lightMode,
            MoodSpec(
                bgDark = Oklch(0.13, 0.040, 145.0),
                bgLight = Oklch(0.95, 0.025, 130.0),
                fgDark = Oklch(0.88, 0.035, 125.0),
                fgLight = Oklch(0.24, 0.050, 140.0),
                ansiHueAnchor = 145.0,
                ansiTintStrength = 0.25,
                ansiChromaMin = 0.06,
                ansiChromaMax = 0.10,
                ansiLightnessDark = 0.66,
                ansiLightnessLight = 0.48,
                stagger = doubleArrayOf(-0.05, +0.02, +0.07, -0.03, -0.01, +0.04)
            )
        )

    /**
     * GenerateEarthtonePalette: rustic clay — visible warm brown bg, beige fg, strongly muted ANSI.
     * Strongest tint among the warm moods so all slots converge into the earth band.
     * Wide lightness stagger compensates for the low chroma so slots stay distinguishable.
     */
    fun generateEarthtonePalette(dominantColors: List<String>, lightMode: Boolean): Array<String> =
        moodPalette(
            dominantColors, lightMode,
            MoodSpec(
                bgDark = Oklch(0.18, 0.040, 40.0),
                bgLight = Oklch(0.93, 0.025, 60.0),
                fgDark = Oklch(0.84, 0.050, 50.0),
                fgLight = Oklch(0.26, 0.055, 35.0),
                ansiHueAnchor = 45.0,
                ansiTintStrength = 0.40,
                ansiChromaMin = 0.05,
                ansiChromaMax = 0.09,
                ansiLightnessDark = 0.58,
                ansiLightnessLight = 0.44,
                stagger = doubleArrayOf(-0.10, -0.04, +0.04, +0.10, -0.07, +0.07)
            )
        )

    /**
     * GenerateNeonPalette: cyberpunk neon — near-black purple bg, electric teal fg, max-chroma ANSI.
     * Tint is zero so image hues survive at maximum saturation; the mood is defined by chroma + bg.
     * Lightness target is high (0.72) so colors glow against the very dark background.
     */
    fun generateNeonPalette(dominantColors: List<String>, lightMode: Boolean): Array<String> =
        moodPalette(
            dominantColors, lightMode,
            MoodSpec(
                bgDark = Oklch(0.05, 0.030, 280.0),
                bgLight = Oklch(0.97, 0.015, 280.0),
                fgDark = Oklch(0.92, 0.045, 175.0),
                fgLight = Oklch(0.18, 0.060, 290.0),
                ansiHueAnchor = 0.0,
                ansiTintStrength = 0.0,
                ansiChromaMin = 0.20,
                ansiChromaMax = 0.26,
                ansiLightnessDark = 0.72,
                ansiLightnessLight = 0.50,
                stagger = doubleArrayOf(-0.03, +0.01, +0.04, -0.02, -0.01, +0.02)
            )
        )

    /**
     * GenerateSunsetPalette: golden hour — deep magenta-dusk bg, peach fg, rich saturated ANSI.
     * Higher chroma than fire (which is dim); higher lightness target so colors glow.
     */
    fun generateSunsetPalette(dominantColors: List<String>, lightMode: Boolean): Array<String> =
        moodPalette(
            dominantColors, lightMode,
            MoodSpec(
                bgDark = Oklch(0.12, 0.060, 350.0),
                bgLight = Oklch(0.96, 0.030, 30.0),
                fgDark = Oklch(0.90, 0.050, 30.0),
                fgLight = Oklch(0.24, 0.060, 350.0),
                ansiHueAnchor = 20.0,
                ansiTintStrength = 0.32,
                ansiChromaMin = 0.12,
                ansiChromaMax = 0.18,
                ansiLightnessDark = 0.70,
                ansiLightnessLight = 0.50,
                stagger = doubleArrayOf(-0.05, +0.02, +0.07, -0.04, -0.02, +0.04)
            )
        )

    /**
     * GenerateVaporwavePalette: synth dream — visible magenta-pink bg, electric cyan fg.
     * Highest lightness target of the moods (0.74) so the palette glows like backlit chrome.
     * The bg/fg deliberately split across the wheel (pink vs cyan) — iconic vaporwave two-tone.
     */
    fun generateVaporwavePalette(dominantColors: List<String>, lightMode: Boolean): Array<String> =
        moodPalette(
            dominantColors, lightMode,
            MoodSpec(
                bgDark = Oklch(0.15, 0.060, 315.0),
                bgLight = Oklch(0.96, 0.025, 320.0),
                fgDark = Oklch(0.90, 0.060, 190.0),
                fgLight = Oklch(0.26, 0.060, 310.0),
                ansiHueAnchor = 320.0,
                ansiTintStrength = 0.28,
                ansiChromaMin = 0.10,
                ansiChromaMax = 0.16,
                ansiLightnessDark = 0.74,
                ansiLightnessLight = 0.52,
                stagger = doubleArrayOf(-0.04, +0.02, +0.06, -0.03, -0.01, +0.04)
            )
        )

    /**
     * GenerateMidnightPalette: peaceful deep-night — indigo bg, silver fg, subdued ANSI.
     * Distinct from Neon (no glow) and Ocean (less blue, more violet). The dim L target and
     * low chroma create a "calm late-night" feel rather than vibrant or immersive.
     */
    fun generateMidnightPalette(dominantColors: List<String>, lightMode: Boolean): Array<String> =
        moodPalette(
            dominantColors, lightMode,
            MoodSpec(
                bgDark = Oklch(0.07, 0.035, 250.0),
                bgLight = Oklch(0.95, 0.020, 240.0),
                fgDark = Oklch(0.88, 0.020, 220.0),
                fgLight = Oklch(0.22, 0.045, 250.0),
                ansiHueAnchor = 250.0,
                ansiTintStrength = 0.20,
                ansiChromaMin = 0.07,
                ansiChromaMax = 0.12,
                ansiLightnessDark = 0.62,
                ansiLightnessLight = 0.42,
                stagger = doubleArrayOf(-0.04, +0.01, +0.05, -0.03, -0.02, +0.03)
            )
        )

    /**
     * GenerateAuroraPalette: northern-lights shimmer — deep blue-night bg, cool teal fg,
     * strongly tinted ANSI in the aurora hue band (green-cyan-violet). High tint pulls every
     * slot into the aurora palette so the mood character dominates over image identity.
     */
    fun generateAuroraPalette(dominantColors: List<String>, lightMode: Boolean): Array<String> =
        moodPalette(
            dominantColors, lightMode,
            MoodSpec(
                bgDark = Oklch(0.08, 0.045, 240.0),
                bgLight = Oklch(0.96, 0.025, 220.0),
                fgDark = Oklch(0.92, 0.040, 175.0),
                fgLight = Oklch(0.20, 0.055, 240.0),
                ansiHueAnchor = 160.0,
                ansiTintStrength = 0.42,
                ansiChromaMin = 0.12,
                ansiChromaMax = 0.18,
                ansiLightnessDark = 0.70,
                ansiLightnessLight = 0.50,
                stagger = doubleArrayOf(-0.05, +0.02, +0.06, -0.03, -0.01, +0.04)
            )
        )
}
