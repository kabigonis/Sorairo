package com.kabigonis.sorairo

import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

// Background scan that fills the PaletteCache for every catalog theme, politely and resumably. Part 1 of Phase 2c.
// The network is behind PaletteFetcher, so everything here is tested with a fake fetcher and never touches the network.

/** The outcome of looking at one theme's repo. */
internal sealed class PaletteFetch {
    class Found(val toml: String) : PaletteFetch()

    /** Definitely nothing usable there (404, no readable colors, file too big). Cached as unusable. */
    object NoPalette : PaletteFetch()

    /** HTTP 403 or 429: stop the whole scan and resume later. */
    object RateLimited : PaletteFetch()

    /** Network trouble or a server error. Not cached; tried again on the next scan. */
    class Failed(val reason: String) : PaletteFetch()
}

internal fun interface PaletteFetcher {
    /** Must not throw (the scanner also guards against it). */
    fun fetch(theme: CatalogTheme): PaletteFetch
}

/**
 * Turns the message of the IOException that CommunityThemes.httpGet throws into an outcome. httpGet reports a bad
 * status as "HTTP <code>" and an oversized file as "file too large"; anything else is a network problem.
 */
internal fun classifyFetchError(message: String?): PaletteFetch {
    val text = message.orEmpty()
    return when {
        text.startsWith("HTTP 403") || text.startsWith("HTTP 429") -> PaletteFetch.RateLimited
        text.startsWith("file too large") -> PaletteFetch.NoPalette
        else -> PaletteFetch.Failed(if (text.isEmpty()) "network error" else text.take(80))
    }
}

internal enum class ScanState {
    IDLE,
    RUNNING,

    /** Every theme was tried. [ScanProgress.done] < total means some failed and will be retried next time. */
    DONE,

    /** Stopped after several failures in a row: no network, or GitHub unreachable. */
    OFFLINE,

    /** Stopped on HTTP 403/429. Start again later to resume. */
    RATE_LIMITED,

    CANCELLED
}

/**
 * [done] counts themes whose answer is known and cached (palette or unusable), including ones cached before this scan.
 * [usable] + [unusable] == [done]. [failed] counts fetches that failed in this scan (informational).
 */
internal class ScanProgress(
    val state: ScanState,
    val total: Int,
    val done: Int,
    val usable: Int,
    val unusable: Int,
    val failed: Int
)

internal class PaletteScanner(
    private val cache: PaletteCache,
    private val fetcher: PaletteFetcher,
    themes: List<CatalogTheme>,
    private val concurrency: Int = 3,
    /** Pause after each request in each worker. */
    private val delayMs: Long = 150L,
    /** This many failures in a row (no success between) means offline. */
    private val offlineAfter: Int = 5,
    /** The progress callback runs after this many finished themes, and at the start and the end. */
    private val progressEvery: Int = 5
) {
    private val themes: List<CatalogTheme> = themes.distinctBy { it.key }
    private val queue = ConcurrentLinkedQueue<CatalogTheme>()
    private val done = AtomicInteger()
    private val usable = AtomicInteger()
    private val unusable = AtomicInteger()
    private val failed = AtomicInteger()
    private val consecutiveFailures = AtomicInteger()
    private val activeWorkers = AtomicInteger()
    private val callbackLock = Any()

    @Volatile private var state = ScanState.IDLE
    @Volatile private var stop = false
    @Volatile private var cancelled = false
    @Volatile private var terminal: ScanState? = null
    @Volatile private var finished = CountDownLatch(1)
    @Volatile private var pool: java.util.concurrent.ExecutorService? = null

    val progress: ScanProgress
        get() = ScanProgress(state, themes.size, done.get(), usable.get(), unusable.get(), failed.get())

    /** Starts scanning in the background and returns at once. Does nothing if a scan is already running. */
    @Synchronized
    fun start(onProgress: (ScanProgress) -> Unit = {}) {
        if (state == ScanState.RUNNING) return
        done.set(0); usable.set(0); unusable.set(0); failed.set(0)
        consecutiveFailures.set(0)
        stop = false; cancelled = false; terminal = null
        finished = CountDownLatch(1)
        queue.clear()

        // What is already cached and fresh is done; the rest (missing or stale) is fetched.
        for (theme in themes) {
            val hit = cache.lookup(theme)
            if (hit != null && hit.fresh) {
                done.incrementAndGet()
                if (hit.entry is CacheEntry.Palette) usable.incrementAndGet() else unusable.incrementAndGet()
            } else {
                queue.add(theme)
            }
        }
        state = ScanState.RUNNING
        report(onProgress)
        if (queue.isEmpty()) {
            finish(onProgress)
            return
        }
        val workers = concurrency.coerceIn(1, queue.size)
        activeWorkers.set(workers)
        val executor = Executors.newFixedThreadPool(workers)
        pool = executor
        repeat(workers) { executor.execute { worker(onProgress) } }
    }

    /** Stops as soon as the requests in flight return. The finished state is CANCELLED. */
    fun cancel() {
        cancelled = true
        stop = true
        pool?.shutdownNow()
    }

    /** For tests and callers that want to wait: true when the scan finished within [timeoutMs]. */
    fun await(timeoutMs: Long): Boolean = finished.await(timeoutMs, TimeUnit.MILLISECONDS)

    private fun worker(onProgress: (ScanProgress) -> Unit) {
        try {
            while (!stop) {
                val theme = queue.poll() ?: break
                val result = try {
                    fetcher.fetch(theme)
                } catch (e: Exception) {
                    PaletteFetch.Failed(e.message ?: "error")
                }
                when (result) {
                    is PaletteFetch.Found -> {
                        if (cache.put(theme, result.toml)) usable.incrementAndGet() else unusable.incrementAndGet()
                        done.incrementAndGet()
                        consecutiveFailures.set(0)
                    }
                    PaletteFetch.NoPalette -> {
                        cache.putUnusable(theme)
                        unusable.incrementAndGet()
                        done.incrementAndGet()
                        consecutiveFailures.set(0)
                    }
                    PaletteFetch.RateLimited -> {
                        terminal = ScanState.RATE_LIMITED
                        stop = true
                    }
                    is PaletteFetch.Failed -> {
                        failed.incrementAndGet()
                        if (consecutiveFailures.incrementAndGet() >= offlineAfter) {
                            terminal = ScanState.OFFLINE
                            stop = true
                        }
                    }
                }
                val finishedCount = done.get() + failed.get()
                if (finishedCount % progressEvery.coerceAtLeast(1) == 0) report(onProgress)
                if (delayMs > 0 && !stop) {
                    try {
                        Thread.sleep(delayMs)
                    } catch (e: InterruptedException) {
                        break
                    }
                }
            }
        } finally {
            if (activeWorkers.decrementAndGet() == 0) finish(onProgress)
        }
    }

    private fun finish(onProgress: (ScanProgress) -> Unit) {
        state = when {
            cancelled -> ScanState.CANCELLED
            terminal != null -> terminal!!
            else -> ScanState.DONE
        }
        pool?.shutdown()
        report(onProgress)
        finished.countDown()
    }

    private fun report(onProgress: (ScanProgress) -> Unit) {
        synchronized(callbackLock) {
            try {
                onProgress(progress)
            } catch (e: Exception) {
                // a broken listener must not stop the scan
            }
        }
    }
}
