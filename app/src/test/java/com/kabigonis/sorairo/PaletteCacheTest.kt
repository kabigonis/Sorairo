package com.kabigonis.sorairo

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class PaletteCacheTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val good = """
        mode = "dark"
        accent = "#86d7ae"
        selection = "#172c21"
        muted = "#606564"
        background = "#101413"
        foreground = "#d6dbda"
        bright_foreground = "#d6dbda"
        dark_foreground = "#606564"
        red = "#f8b6b3"
        bright_red = "#ffcfcc"
        green = "#95deb9"
        bright_green = "#aef5d0"
        yellow = "#ebdcac"
        bright_yellow = "#fff1c4"
        blue = "#99bfeb"
        bright_blue = "#b3d6ff"
        magenta = "#e0b3d9"
        bright_magenta = "#f5ccf0"
        cyan = "#8ddfe1"
        bright_cyan = "#a6f6f8"
    """.trimIndent() + "\n"

    private var now = 1_800_000_000_000L
    private val maxAge = 1000L
    private fun newCache(): PaletteCache = PaletteCache(File(tmp.root, "palettes"), maxAge) { now }
    private val a = CatalogTheme("A", "owner", "a", "")
    private val b = CatalogTheme("B", "owner", "b", "")
    private val c = CatalogTheme("C", "owner", "c", "")

    private fun filesIn(cache: PaletteCache): List<String> =
        File(tmp.root, "palettes").listFiles()?.map { it.name }?.sorted() ?: emptyList()

    @Test
    fun aStoredPaletteIsFoundFreshAndParses() {
        val cache = newCache()
        assertNull(cache.lookup(a))
        assertTrue(cache.put(a, good))
        val hit = cache.lookup(a)!!
        assertTrue(hit.fresh)
        assertEquals(good, (hit.entry as CacheEntry.Palette).toml)
        assertNotNull(cache.palette(a))
        assertEquals(1, cache.count())
    }

    @Test
    fun anOldEntryIsStaleButStillReadableForOfflineUse() {
        val cache = newCache()
        cache.put(a, good)
        now += maxAge // exactly the max age is still fresh
        assertTrue(cache.lookup(a)!!.fresh)
        now += 1
        val hit = cache.lookup(a)!!
        assertFalse(hit.fresh)
        assertNotNull("stale palettes are still used for ranking", cache.palette(a))
    }

    @Test
    fun anUnusableMarkerIsRememberedAndReplacedByALaterPalette() {
        val cache = newCache()
        cache.putUnusable(a)
        assertTrue(cache.lookup(a)!!.entry === CacheEntry.Unusable)
        assertNull(cache.palette(a))
        cache.put(a, good)
        assertNotNull(cache.palette(a))
        assertEquals(listOf("owner_a.toml"), filesIn(cache))
        cache.putUnusable(a)
        assertEquals(listOf("owner_a.none"), filesIn(cache))
    }

    @Test
    fun aHugeFileIsStoredAsUnusableInsteadOfFillingTheDisk() {
        val cache = newCache()
        assertFalse(cache.put(a, "x".repeat(PaletteCache.MAX_TOML_CHARS + 1)))
        assertTrue(cache.lookup(a)!!.entry === CacheEntry.Unusable)
        assertTrue(cache.put(b, "x".repeat(PaletteCache.MAX_TOML_CHARS)))
    }

    @Test
    fun textThatIsNotAThemeIsStoredButDoesNotParse() {
        val cache = newCache()
        cache.put(a, "this is not a theme")
        assertNull(cache.palette(a))
    }

    @Test
    fun noTempFilesAreLeftBehind() {
        val cache = newCache()
        repeat(3) { cache.put(a, good); cache.putUnusable(b); cache.put(c, good) }
        assertTrue(filesIn(cache).none { it.endsWith(".tmp") })
        assertEquals(3, filesIn(cache).size)
    }

    @Test
    fun pruneKeepsOnlyThemesStillInTheCatalogAndRemovesJunk() {
        val cache = newCache()
        cache.put(a, good); cache.put(b, good); cache.putUnusable(c)
        File(tmp.root, "palettes/leftover.tmp").writeText("x")
        cache.prune(listOf(a, c))
        assertEquals(listOf("owner_a.toml", "owner_c.none"), filesIn(cache))
    }

    @Test
    fun oddCatalogNamesCannotEscapeTheCacheFolder() {
        val cache = newCache()
        val evil = CatalogTheme("Evil", "../evil", "x/y\\z", "")
        assertTrue(cache.put(evil, good))
        val names = filesIn(cache)
        assertEquals(1, names.size)
        assertFalse(names[0].contains("/") || names[0].contains("\\"))
        assertEquals(listOf("palettes"), tmp.root.list()!!.toList())
    }

    @Test
    fun clearEmptiesTheCache() {
        val cache = newCache()
        cache.put(a, good); cache.putUnusable(b)
        cache.clear()
        assertEquals(0, cache.count())
        assertNull(cache.lookup(a))
    }
}
