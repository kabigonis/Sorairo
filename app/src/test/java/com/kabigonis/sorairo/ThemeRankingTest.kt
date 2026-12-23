package com.kabigonis.sorairo

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import kotlin.math.sqrt

class ThemeRankingTest {

    private val baseHex = listOf(
        "#101010", "#d05050", "#50d050", "#d0d050", "#5050d0", "#d050d0", "#50d0d0", "#e0e0e0",
        "#303030", "#e06060", "#60e060", "#e0e060", "#6060e0", "#e060e0", "#60e0e0", "#f0f0f0"
    )
    private val base: List<Int> = baseHex.map { Contrast.parse(it) }

    private fun withSlot(slot: Int, hex: String): List<Int> =
        base.toMutableList().also { it[slot] = Contrast.parse(hex) }

    private fun deltaE(a: Int, b: Int): Double {
        val x = ThemeMatch.toLab(a)
        val y = ThemeMatch.toLab(b)
        return sqrt((x[0] - y[0]) * (x[0] - y[0]) + (x[1] - y[1]) * (x[1] - y[1]) + (x[2] - y[2]) * (x[2] - y[2]))
    }

    private fun candidate(name: String, colors: List<Int>, source: SuggestionSource = SuggestionSource.BUILT_IN) =
        SuggestionCandidate(source, name, colors, if (source == SuggestionSource.COMMUNITY) null else 0, null)

    private fun catalog(owner: String, repo: String, title: String = "$owner $repo") = CatalogTheme(title, owner, repo, "")

    // ---------------------------------------------------------------- the metric

    @Test
    fun anIdenticalPaletteIsAtDistanceZero() {
        assertEquals(0.0, ThemeRanking.distance(base, base)!!, 1e-9)
    }

    @Test
    fun theBackgroundCountsThreeTimesAndTheDistanceIsAMeanOverTen() {
        val bgOnly = withSlot(0, "#202020")
        val slotOnly = withSlot(3, "#2020d0")
        assertEquals(3.0 * deltaE(base[0], bgOnly[0]) / 10.0, ThemeRanking.distance(base, bgOnly)!!, 1e-9)
        assertEquals(deltaE(base[3], slotOnly[3]) / 10.0, ThemeRanking.distance(base, slotOnly)!!, 1e-9)
    }

    @Test
    fun onlyTheFirstEightColorsMatter() {
        assertEquals(0.0, ThemeRanking.distance(base, withSlot(12, "#ff00ff"))!!, 1e-9)
        assertEquals(0.0, ThemeRanking.distance(base, withSlot(15, "#000000"))!!, 1e-9)
    }

    @Test
    fun itIsTheSameMetricAsThemeMatchClosest() {
        val other = withSlot(4, "#8080ff")
        val viaClosest = ThemeMatch.closest(base, listOf(other))!!.second
        assertEquals(viaClosest, ThemeRanking.distance(base, other)!!, 0.0)
    }

    @Test
    fun tooFewColorsGiveNoDistanceAndAreSkipped() {
        assertNull(ThemeRanking.distance(base, base.take(7)))
        assertNull(ThemeRanking.distance(base.take(7), base))
        val ranked = ThemeRanking.rank(base, listOf(candidate("short", base.take(5)), candidate("ok", base)))
        assertEquals(listOf("ok"), ranked.map { it.candidate.name })
    }

    // ---------------------------------------------------------------- ranking

    @Test
    fun closestFirstAndLimitedToTheTopN() {
        val shades = listOf("#5050d0", "#5050c0", "#5050a0", "#505080", "#505060")
        val candidates = shades.mapIndexed { i, hex -> candidate("c$i", withSlot(4, hex)) }.reversed()
        val ranked = ThemeRanking.rank(base, candidates)
        assertEquals(listOf("c0", "c1", "c2"), ranked.map { it.candidate.name })
        assertTrue(ranked[0].distance <= ranked[1].distance && ranked[1].distance <= ranked[2].distance)
        assertEquals(listOf("c0"), ThemeRanking.rank(base, candidates, top = 1).map { it.candidate.name })
        assertEquals(5, ThemeRanking.rank(base, candidates, top = 50).size)
        assertTrue(ThemeRanking.rank(base, candidates, top = 0).isEmpty())
        assertTrue(ThemeRanking.rank(base, emptyList()).isEmpty())
    }

    @Test
    fun tiesAreBrokenByNameThenKeySoTheOrderNeverFlickers() {
        val a = candidate("b theme", base)
        val b = candidate("A theme", base)
        assertEquals(listOf("A theme", "b theme"), ThemeRanking.rank(base, listOf(a, b)).map { it.candidate.name })
        assertEquals(listOf("A theme", "b theme"), ThemeRanking.rank(base, listOf(b, a)).map { it.candidate.name })
    }

    /** With real palettes: a slightly shifted copy of any bundled theme must rank that theme first among all of them. */
    @Test
    fun aSlightlyShiftedBundledThemeStillRanksItselfFirst() {
        val file = listOf("src/main/assets/omarchy-themes.txt", "app/src/main/assets/omarchy-themes.txt")
            .map { File(it) }.firstOrNull { it.isFile }
        assumeTrue("bundled themes file not found from the test's working directory", file != null)
        val themes = OmarchyThemes.splitBundle(file!!.readText())
            .mapNotNull { (id, toml) -> OmarchyThemes.fromColorsToml(id, toml) }
            .map { ThemeColors.of(it) }
        assertTrue("expected the bundled themes", themes.size >= 10)
        val all = themes.mapIndexed { i, t -> SuggestionCandidate(SuggestionSource.BUILT_IN, t.name, t.colors, i, null) }
        fun shift(argb: Int): Int {
            fun ch(v: Int) = (v + 6).coerceIn(0, 255)
            return (0xFF shl 24) or (ch((argb shr 16) and 0xFF) shl 16) or (ch((argb shr 8) and 0xFF) shl 8) or ch(argb and 0xFF)
        }
        for (t in themes) {
            val ranked = ThemeRanking.rank(t.colors.map { shift(it) }, all, top = 1)
            assertEquals("shifted ${t.name}", t.name, ranked[0].candidate.name)
        }
    }

    // ---------------------------------------------------------------- candidates

    @Test
    fun anInstalledThemeHidesItsCachedCopyAndDuplicatesCountOnce() {
        val tokyo = catalog("acme", "tokyo", "Tokyo")
        val nord = catalog("acme", "nord", "Nord")
        val builtIn = listOf(ListedTheme(0, ThemeColors("Gruvbox", base)))
        val installed = listOf(InstalledTheme(5, tokyo, ThemeColors("Tokyo", base)))
        val cached = listOf(
            tokyo to ThemeColors("tokyo", base),
            nord to ThemeColors("nord", base),
            nord to ThemeColors("nord again", base)
        )
        val built = SuggestionCandidates.build(builtIn, installed, cached)
        assertEquals(
            listOf(
                SuggestionSource.BUILT_IN to "Gruvbox",
                SuggestionSource.INSTALLED to "Tokyo",
                SuggestionSource.COMMUNITY to "Nord"
            ),
            built.map { it.source to it.name }
        )
        assertEquals(0, built[0].themeIndex)
        assertEquals(5, built[1].themeIndex)
        assertNull(built[2].themeIndex)
        assertEquals("acme/nord", built[2].catalog!!.label)
    }

    @Test
    fun keysAreStableAndOnlyThreeSourcesExist() {
        val tokyo = catalog("Acme", "Tokyo")
        val installed = SuggestionCandidate(SuggestionSource.INSTALLED, "Tokyo", base, 3, tokyo)
        val notInstalled = SuggestionCandidate(SuggestionSource.COMMUNITY, "Tokyo", base, null, tokyo)
        assertEquals("the same marketplace theme has one key whether or not it is installed", installed.key, notInstalled.key)
        assertEquals("community:acme/tokyo", notInstalled.key)
        assertEquals("builtin:gruvbox", SuggestionCandidate(SuggestionSource.BUILT_IN, "Gruvbox", base, 0, null).key)
        assertEquals("installed:old one", SuggestionCandidate(SuggestionSource.INSTALLED, "Old One", base, 4, null).key)
        // Generated match themes are not an input of build() at all, so they cannot be suggested.
        assertEquals(3, SuggestionSource.values().size)
        assertFalse(SuggestionSource.values().any { it.name.contains("MATCH") || it.name.contains("GENERATED") })
    }

    @Test
    fun aCommunityCandidateUsesTheCatalogTitleAsItsName() {
        val t = catalog("acme", "x", "Shown Title")
        val built = SuggestionCandidates.build(emptyList(), emptyList(), listOf(t to ThemeColors("x_theme", base)))
        assertEquals("Shown Title", built.single().name)
        val blank = catalog("acme", "y", " ")
        val fallback = SuggestionCandidates.build(emptyList(), emptyList(), listOf(blank to ThemeColors("Fallback Name", base)))
        assertEquals("Fallback Name", fallback.single().name)
        assertNotNull(fallback.single().catalog)
    }
}
