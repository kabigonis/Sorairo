package com.kabigonis.sorairo

import android.os.SystemClock
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.Random
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/** Everything the speed test talks to, in one place. */
internal object SpeedTestConfig {
    const val DOWN_URL = "https://speed.cloudflare.com/__down?bytes="
    const val UP_URL = "https://speed.cloudflare.com/__up"
    const val DOWN_CHUNK_BYTES = 25_000_000L
    // Upload is sent in small requests and only counted once the server has answered, so data
    // sitting in the phone's socket buffers can never inflate the result.
    const val UP_CHUNK_BYTES = 512_000
    const val STREAMS = 4
    const val PHASE_MS = 10_000L
    const val WARMUP_MS = 1_000L
    const val DOWN_CAP_BYTES = 100_000_000L
    const val UP_CAP_BYTES = 50_000_000L
    const val PING_HOST = "1.1.1.1"
    const val PING_PORT = 443
    const val USER_AGENT = "Mozilla/5.0 (Linux; Android) Sorairo-SpeedTest"
    const val RETRIES_PER_STREAM = 3
}

internal enum class SpeedPhase { PING, DOWNLOAD, UPLOAD }

internal interface SpeedTestListener {
    fun onPing(ms: Long)
    fun onPhase(phase: SpeedPhase)
    fun onLive(phase: SpeedPhase, mbps: Double)
    fun onPhaseDone(phase: SpeedPhase, mbps: Double)
    fun onFinished()
    fun onError(message: String)
}

/**
 * Plain HttpURLConnection speed test: ping, then download, then upload. Callbacks come from a
 * background thread; the caller posts to the UI thread. cancel() stops everything.
 */
internal class SpeedTest(private val listener: SpeedTestListener) {
    private val cancelled = AtomicBoolean(false)
    private val connections = ArrayList<HttpURLConnection>()
    @Volatile private var runner: Thread? = null
    @Volatile private var lastError: String = ""

    fun start() {
        cancelled.set(false)
        runner = Thread { runAll() }.also { it.start() }
    }

    fun cancel() {
        cancelled.set(true)
        synchronized(connections) { connections.forEach { try { it.disconnect() } catch (_: Exception) {} } }
        runner?.interrupt()
    }

    private fun runAll() {
        try {
            val pings = (0 until 5).map { tcpPingMs(SpeedTestConfig.PING_HOST, SpeedTestConfig.PING_PORT, 1500) }
                .filter { it >= 0 }.sorted()
            if (cancelled.get()) return
            if (pings.isEmpty()) {
                listener.onError("No connection")
                return
            }
            listener.onPing(pings[pings.size / 2])

            listener.onPhase(SpeedPhase.DOWNLOAD)
            val down = runPhase(SpeedPhase.DOWNLOAD, SpeedTestConfig.DOWN_CAP_BYTES) { counter, stop -> downloadStream(counter, stop) }
            if (cancelled.get()) return
            listener.onPhaseDone(SpeedPhase.DOWNLOAD, down)

            listener.onPhase(SpeedPhase.UPLOAD)
            val up = runPhase(SpeedPhase.UPLOAD, SpeedTestConfig.UP_CAP_BYTES) { counter, stop -> uploadStream(counter, stop) }
            if (cancelled.get()) return
            listener.onPhaseDone(SpeedPhase.UPLOAD, up)
            listener.onFinished()
        } catch (_: InterruptedException) {
            // cancelled
        } catch (e: Exception) {
            if (!cancelled.get()) listener.onError("Test failed")
        }
    }

    /** Runs [STREAMS] workers and samples the shared byte counter. Returns the final Mbps. */
    private fun runPhase(
        phase: SpeedPhase,
        capBytes: Long,
        worker: (AtomicLong, AtomicBoolean) -> Unit
    ): Double {
        val counter = AtomicLong(0)
        val stop = AtomicBoolean(false)
        val failures = AtomicLong(0)
        lastError = ""
        val threads = (0 until SpeedTestConfig.STREAMS).map {
            Thread {
                var fails = 0
                while (!stop.get() && !cancelled.get()) {
                    try {
                        worker(counter, stop)
                    } catch (e: Exception) {
                        if (stop.get() || cancelled.get()) break
                        lastError = e.message ?: e.javaClass.simpleName
                        fails++
                        if (fails >= SpeedTestConfig.RETRIES_PER_STREAM) {
                            failures.incrementAndGet()
                            break
                        }
                        try { Thread.sleep(300) } catch (_: InterruptedException) { break }
                    }
                }
            }.also { t -> t.start() }
        }
        val t0 = SystemClock.elapsedRealtime()
        var lastT = t0
        var lastBytes = 0L
        var live = 0.0
        var warmT = -1L
        var warmBytes = 0L
        // time and byte count of the last sample where the counter had moved (upload end point)
        var moveT = t0
        var moveBytes = 0L
        while (!cancelled.get()) {
            Thread.sleep(200)
            val now = SystemClock.elapsedRealtime()
            val bytes = counter.get()
            live = smoothSpeed(live, speedMbps(bytes - lastBytes, (now - lastT) / 1000.0))
            if (bytes > lastBytes) {
                moveT = now
                moveBytes = bytes
            }
            lastT = now
            lastBytes = bytes
            if (warmT < 0 && now - t0 >= SpeedTestConfig.WARMUP_MS) {
                warmT = now
                warmBytes = bytes
            }
            listener.onLive(phase, live)
            if (now - t0 >= SpeedTestConfig.PHASE_MS || bytes >= capBytes) break
            if (failures.get() >= SpeedTestConfig.STREAMS) break
        }
        stop.set(true)
        synchronized(connections) { connections.forEach { try { it.disconnect() } catch (_: Exception) {} } }
        threads.forEach { try { it.join(1500) } catch (_: InterruptedException) {} }
        val endT = SystemClock.elapsedRealtime()
        val endBytes = counter.get()
        if (endBytes <= 0L) {
            if (!cancelled.get()) {
                val why = lastError
                listener.onError(if (why.isNotEmpty()) "No data received ($why)" else "No data received")
            }
            cancelled.set(true)
            return 0.0
        }
        // Download counts bytes as they arrive, so the window ends now. Upload counts bytes the
        // server has confirmed, so the window ends at the last confirmation instead, which keeps
        // the unfinished request at the end from dragging the number down.
        val fT = if (phase == SpeedPhase.UPLOAD) moveT else endT
        val fB = if (phase == SpeedPhase.UPLOAD) moveBytes else endBytes
        // skip the TCP ramp-up second when there is enough data after it
        return if (warmT >= 0 && fT - warmT >= 2000) speedMbps(fB - warmBytes, (fT - warmT) / 1000.0)
        else speedMbps(fB, (fT - t0).coerceAtLeast(1L) / 1000.0)
    }

    private fun open(url: String): HttpURLConnection {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 5000
        c.readTimeout = 8000
        c.useCaches = false
        c.setRequestProperty("User-Agent", SpeedTestConfig.USER_AGENT)
        // no transparent gzip: it would count unpacked bytes and inflate the result
        c.setRequestProperty("Accept-Encoding", "identity")
        synchronized(connections) { connections.add(c) }
        return c
    }

    private fun downloadStream(counter: AtomicLong, stop: AtomicBoolean) {
        val buf = ByteArray(64 * 1024)
        while (!stop.get() && !cancelled.get()) {
            val c = open(SpeedTestConfig.DOWN_URL + SpeedTestConfig.DOWN_CHUNK_BYTES)
            try {
                val code = c.responseCode
                if (code !in 200..299) throw IOException("HTTP $code")
                c.inputStream.use { input ->
                    while (!stop.get() && !cancelled.get()) {
                        val n = input.read(buf)
                        if (n < 0) break
                        counter.addAndGet(n.toLong())
                    }
                }
            } finally {
                synchronized(connections) { connections.remove(c) }
                c.disconnect()
            }
        }
    }

    private fun uploadStream(counter: AtomicLong, stop: AtomicBoolean) {
        val chunk = ByteArray(64 * 1024).also { Random().nextBytes(it) }
        val drain = ByteArray(1024)
        val total = SpeedTestConfig.UP_CHUNK_BYTES
        while (!stop.get() && !cancelled.get()) {
            val c = open(SpeedTestConfig.UP_URL)
            var finished = false
            try {
                c.requestMethod = "POST"
                c.doOutput = true
                c.setRequestProperty("Content-Type", "application/octet-stream")
                c.setFixedLengthStreamingMode(total)
                c.outputStream.use { out ->
                    var sent = 0
                    while (sent < total && !stop.get() && !cancelled.get()) {
                        val n = minOf(chunk.size, total - sent)
                        out.write(chunk, 0, n)
                        sent += n
                    }
                    if (sent < total) return
                }
                val code = c.responseCode
                if (code !in 200..299) throw IOException("HTTP $code")
                c.inputStream.use { input -> while (input.read(drain) >= 0) { /* drain */ } }
                // the server has answered, so these bytes really arrived
                counter.addAndGet(total.toLong())
                finished = true
            } finally {
                synchronized(connections) { connections.remove(c) }
                // a clean finish leaves the socket open for the next request; anything else closes it
                if (!finished) c.disconnect()
            }
        }
    }
}
