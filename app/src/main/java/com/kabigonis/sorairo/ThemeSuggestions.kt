package com.kabigonis.sorairo

// Ranking for "suggested themes" in the match tab: which themes are closest to a generated palette.
// Pure Kotlin (no Android), so it is unit-tested on the JVM. Part 1 of Phase 2c.

/** Where a suggested theme comes from, which decides what its card button does. */
internal enum class SuggestionSource {
    /** Bundled with Sorairo. Apply by selecting it. */
    BUILT_IN,

    /** A community theme that is installed. Apply by selecting it. */
    INSTALLED,

    /** A community theme that is not installed: only its colors are known (from the palette cache). Install, then apply. */
    COMMUNITY
}

/** A theme's name and its 16 ANSI colors as ARGB ints, in the usual order (0 bg, 1..6 red..cyan, 7 fg, ...). */
internal class ThemeColors(val name: String, val colors: List<Int>) {
    companion object {
        fun of(palette: OmarchyThemes.Palette): ThemeColors =
            ThemeColors(palette.name, palette.ansiColors.map { Contrast.parse(it) })
    }
}

/** A theme in Sorairo's theme list (built-in or installed): [themeIndex] is its position there. */
internal class ListedTheme(val themeIndex: Int, val colors: ThemeColors)

/** An installed community theme. [catalog] is its catalog entry when it is known (it comes from `repo.txt`). */
internal class InstalledTheme(val themeIndex: Int, val catalog: CatalogTheme?, val colors: ThemeColors)

internal class SuggestionCandidate(
    val source: SuggestionSource,
    val name: String,
    val colors: List<Int>,
    /** Position in the theme list. Set for built-in and installed themes; null for community themes not installed. */
    val themeIndex: Int?,
    /** Catalog entry. Set for community themes (installed or not) when known. */
    val catalog: CatalogTheme?
) {
    /** Stable identity: the same community theme has the same key whether or not it is installed. */
    val key: String = when {
        catalog != null -> "community:" + catalog.key
        source == SuggestionSource.BUILT_IN -> "builtin:" + name.lowercase()
        else -> "installed:" + name.lowercase()
    }
}

internal class Suggestion(val candidate: SuggestionCandidate, val distance: Double)

internal object SuggestionCandidates {
    /**
     * Builds the list to rank from the three places themes live. Generated (match) themes are not an input at all,
     * so they can never be suggested. An installed theme hides the same theme's cached copy; a catalog entry listed
     * twice counts once.
     */
    fun build(
        builtIn: List<ListedTheme>,
        installed: List<InstalledTheme>,
        cachedCommunity: List<Pair<CatalogTheme, ThemeColors>>
    ): List<SuggestionCandidate> {
        val out = ArrayList<SuggestionCandidate>()
        for (t in builtIn) {
            out.add(SuggestionCandidate(SuggestionSource.BUILT_IN, t.colors.name, t.colors.colors, t.themeIndex, null))
        }
        val installedKeys = HashSet<String>()
        for (t in installed) {
            t.catalog?.let { installedKeys.add(it.key) }
            out.add(SuggestionCandidate(SuggestionSource.INSTALLED, t.colors.name, t.colors.colors, t.themeIndex, t.catalog))
        }
        val seen = HashSet<String>()
        for ((catalog, colors) in cachedCommunity) {
            if (installedKeys.contains(catalog.key)) continue
            if (!seen.add(catalog.key)) continue
            val name = catalog.title.ifBlank { colors.name }
            out.add(SuggestionCandidate(SuggestionSource.COMMUNITY, name, colors.colors, null, catalog))
        }
        return out
    }
}

internal object ThemeRanking {
    const val DEFAULT_TOP = 3

    /** About the smallest CIELAB difference a person notices. Only a yardstick for readers; nothing uses it. */
    const val NOTICEABLE_DELTA_E = 2.3

    /**
     * How far [colors] is from [target]: the mean CIELAB difference (Delta E 76) over the background, the six ANSI colors
     * and the foreground (slots 0..7), with the background counted three times (weights 3 + 7 x 1 = 10).
     * 0 means identical; larger is further; it is a distance, not a percentage. This is exactly the metric of
     * ThemeMatch.closest, called through it so the two can't drift apart. Null when either list has fewer than 8 colors.
     */
    fun distance(target: List<Int>, colors: List<Int>): Double? = ThemeMatch.closest(target, listOf(colors))?.second

    /**
     * The [top] closest candidates, closest first. Ties are broken by name then key, so the order is deterministic.
     * Candidates with fewer than 8 colors are skipped.
     */
    fun rank(target: List<Int>, candidates: List<SuggestionCandidate>, top: Int = DEFAULT_TOP): List<Suggestion> {
        if (top <= 0) return emptyList()
        val scored = ArrayList<Suggestion>(candidates.size)
        for (c in candidates) {
            val d = distance(target, c.colors) ?: continue
            scored.add(Suggestion(c, d))
        }
        return scored
            .sortedWith(compareBy<Suggestion>({ it.distance }, { it.candidate.name.lowercase() }, { it.candidate.key }))
            .take(top)
    }
}
