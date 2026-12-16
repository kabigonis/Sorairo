package com.kabigonis.sorairo

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/** The scanner and cache against a fake fetcher: nothing here touches the network. */
class PaletteScannerTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val toml = "mode = \"dark\"\nbackground = \"#101413\"\nforeground = \"#d6dbda\"\nred = \"#f8b6b3\"\n" +
        "green = \"#95deb9\"\nyellow = \"#ebdcac\"\nblue = \"#99bfeb\"\nmagenta = \"#e0b3d9\"\ncyan = \"#8ddfe1\"\n"

    private var now = 1_800_000_000_000L
    private val maxAge = 1000L
    private fun newCache() = PaletteCache(File(tmp.root, "palettes"), maxAge) { now }

    private fun themes(n: Int): List<CatalogTheme> = (1..n).map { CatalogTheme("Theme $it", "owner$it", "repo$it", "") }
    private fun number(t: CatalogTheme): Int = t.owner.removePrefix("owner").toInt()

    private class Fake(private val sleepMs: Long = 0, private val answer: (CatalogTheme) -> PaletteFetch) : PaletteFetcher {
        val calls = AtomicInteger()
        private val current = AtomicInteger()
        val maxConcurrent = AtomicInteger()
        val seen = ConcurrentLinkedQueue<String>()

        override fun fetch(theme: CatalogTheme): PaletteFetch {
            calls.incrementAndGet()
            seen.add(theme.key)
            val now = current.incrementAndGet()
            maxConcurrent.updateAndGet { if (now > it) now else it }
            try {
                if (sleepMs > 0) Thread.sleep(sleepMs)
                return answer(theme)
            } finally {
                current.decrementAndGet()
            }
        }
    }

    private fun scanner(
        cache: PaletteCache,
        fetcher: PaletteFetcher,
        list: List<CatalogTheme>,
        concurrency: Int = 1,
        offlineAfter: Int = 3
    ) = PaletteScanner(cache, fetcher, list, concurrency, delayMs = 0, offlineAfter = offlineAfter, progressEvery = 1)

    private fun run(s: PaletteScanner, updates: MutableList<ScanProgress> = CopyOnWriteArrayList()): ScanProgress {
        s.start { updates.add(it) }
        assertTrue("scan did not finish in time", s.await(15_000))
        return s.progress
    }

    @Test
    fun onlyWhatIsMissingIsFetchedAndEverythingEndsUpCached() {
        val cache = newCache()
        val list = themes(5)
        cache.put(list[0], toml)
        cache.putUnusable(list[1])
        val fake = Fake { PaletteFetch.Found(toml) }
        val p = run(scanner(cache, fake, list))
        assertEquals(3, fake.calls.get())
        assertEquals(ScanState.DONE, p.state)
        assertEquals(5, p.total); assertEquals(5, p.done); assertEquals(4, p.usable); assertEquals(1, p.unusable)
        assertEquals(5, cache.count())
    }

    @Test
    fun staleEntriesAreFetchedAgain() {
        val cache = newCache()
        val list = themes(3)
        cache.put(list[0], toml)
        now += maxAge + 1
        val fake = Fake { PaletteFetch.Found(toml) }
        run(scanner(cache, fake, list))
        assertEquals("the stale one and the two missing ones", 3, fake.calls.get())
    }

    @Test
    fun aThemeWithNoPaletteIsRememberedAndNotAskedAgain() {
        val cache = newCache()
        val list = themes(4)
        val fake = Fake { if (number(it) == 2) PaletteFetch.NoPalette else PaletteFetch.Found(toml) }
        val first = run(scanner(cache, fake, list))
        assertEquals(1, first.unusable); assertEquals(3, first.usable)
        val again = Fake { PaletteFetch.Found(toml) }
        val second = run(scanner(cache, again, list))
        assertEquals(0, again.calls.get())
        assertEquals(ScanState.DONE, second.state)
        assertEquals(4, second.done)
    }

    @Test
    fun aFailedFetchIsNotCachedAndIsRetriedNextTime() {
        val cache = newCache()
        val list = themes(5)
        val failOnce = AtomicBoolean(true)
        val fake = Fake { if (number(it) == 2 && failOnce.getAndSet(false)) PaletteFetch.Failed("timeout") else PaletteFetch.Found(toml) }
        val first = run(scanner(cache, fake, list))
        assertEquals(ScanState.DONE, first.state)
        assertEquals(4, first.done); assertEquals(1, first.failed)
        val retry = Fake { PaletteFetch.Found(toml) }
        val second = run(scanner(cache, retry, list))
        assertEquals("only the one that failed", 1, retry.calls.get())
        assertEquals(5, second.done)
    }

    @Test
    fun rateLimitingStopsTheScanAndALaterRunResumes() {
        val cache = newCache()
        val list = themes(5)
        val limited = AtomicBoolean(true)
        val fake = Fake { if (number(it) == 3 && limited.get()) PaletteFetch.RateLimited else PaletteFetch.Found(toml) }
        val first = run(scanner(cache, fake, list))
        assertEquals(ScanState.RATE_LIMITED, first.state)
        assertEquals("stopped at the third request", 3, fake.calls.get())
        assertEquals(2, first.done)

        limited.set(false)
        val resume = Fake { PaletteFetch.Found(toml) }
        val second = run(scanner(cache, resume, list))
        assertEquals("themes 3, 4 and 5 only", 3, resume.calls.get())
        assertEquals(ScanState.DONE, second.state)
        assertEquals(5, second.done)
    }

    @Test
    fun severalFailuresInARowMeanOfflineAndTheScanStops() {
        val cache = newCache()
        val fake = Fake { PaletteFetch.Failed("Unable to resolve host") }
        val p = run(scanner(cache, fake, themes(10), offlineAfter = 3))
        assertEquals(ScanState.OFFLINE, p.state)
        assertEquals(3, fake.calls.get())
        assertEquals(0, p.done); assertEquals(3, p.failed)
        assertEquals(0, cache.count())
    }

    @Test
    fun aSuccessResetsTheFailureStreak() {
        val cache = newCache()
        // Themes 1,2 fail, 3 works, 4,5 fail, 6 works: the streak never reaches 3.
        val fake = Fake { if (number(it) % 3 == 0) PaletteFetch.Found(toml) else PaletteFetch.Failed("HTTP 500") }
        val p = run(scanner(cache, fake, themes(6), offlineAfter = 3))
        assertEquals(ScanState.DONE, p.state)
        assertEquals(2, p.done); assertEquals(4, p.failed)
    }

    @Test
    fun cancellingStopsTheScan() {
        val cache = newCache()
        lateinit var s: PaletteScanner
        val fake = Fake { t -> if (number(t) == 3) s.cancel(); PaletteFetch.Found(toml) }
        s = scanner(cache, fake, themes(20))
        val p = run(s)
        assertEquals(ScanState.CANCELLED, p.state)
        assertEquals(3, fake.calls.get())
        assertTrue(p.done < p.total)
    }

    @Test
    fun neverMoreRequestsInFlightThanTheConcurrencyLimit() {
        val cache = newCache()
        val fake = Fake(sleepMs = 15) { PaletteFetch.Found(toml) }
        val p = run(scanner(cache, fake, themes(12), concurrency = 3))
        assertEquals(12, fake.calls.get())
        assertEquals(12, p.done)
        assertTrue("max in flight was ${fake.maxConcurrent.get()}", fake.maxConcurrent.get() in 1..3)
    }

    @Test
    fun progressStartsAtWhatIsCachedAndEndsDone() {
        val cache = newCache()
        val list = themes(6)
        cache.put(list[0], toml); cache.put(list[1], toml)
        val updates = CopyOnWriteArrayList<ScanProgress>()
        run(scanner(cache, Fake { PaletteFetch.Found(toml) }, list), updates)
        val snapshot = updates.toList()
        assertEquals(ScanState.RUNNING, snapshot.first().state)
        assertEquals(2, snapshot.first().done)
        assertEquals(ScanState.DONE, snapshot.last().state)
        assertEquals(6, snapshot.last().done)
        val doneCounts = snapshot.map { it.done }
        assertEquals("progress never goes backwards", doneCounts.sorted(), doneCounts)
    }

    @Test
    fun anEmptyCatalogFinishesAtOnce() {
        val p = run(scanner(newCache(), Fake { PaletteFetch.Found(toml) }, emptyList()))
        assertEquals(ScanState.DONE, p.state)
        assertEquals(0, p.total)
    }

    @Test
    fun aThemeListedTwiceIsScannedOnce() {
        val list = themes(3)
        val fake = Fake { PaletteFetch.Found(toml) }
        val p = run(scanner(newCache(), fake, list + list))
        assertEquals(3, p.total)
        assertEquals(3, fake.calls.get())
    }

    @Test
    fun aFetcherThatThrowsAndAListenerThatThrowsDoNotBreakTheScan() {
        val cache = newCache()
        val fake = Fake { if (number(it) == 2) throw IllegalStateException("boom") else PaletteFetch.Found(toml) }
        val s = scanner(cache, fake, themes(4))
        s.start { throw RuntimeException("listener bug") }
        assertTrue(s.await(15_000))
        assertEquals(ScanState.DONE, s.progress.state)
        assertEquals(3, s.progress.done)
        assertEquals(1, s.progress.failed)
    }

    @Test
    fun scannedPalettesParseAsThemes() {
        val cache = newCache()
        val list = themes(2)
        run(scanner(cache, Fake { PaletteFetch.Found(toml) }, list))
        assertNotNull(cache.palette(list[0]))
    }

    @Test
    fun errorMessagesFromHttpGetAreClassified() {
        assertTrue(classifyFetchError("HTTP 429") === PaletteFetch.RateLimited)
        assertTrue(classifyFetchError("HTTP 403") === PaletteFetch.RateLimited)
        assertTrue(classifyFetchError("file too large") === PaletteFetch.NoPalette)
        assertTrue(classifyFetchError("HTTP 500") is PaletteFetch.Failed)
        assertTrue(classifyFetchError("HTTP 404") is PaletteFetch.Failed)
        assertTrue(classifyFetchError(null) is PaletteFetch.Failed)
        assertEquals("Unable to resolve host", (classifyFetchError("Unable to resolve host") as PaletteFetch.Failed).reason)
    }
}
