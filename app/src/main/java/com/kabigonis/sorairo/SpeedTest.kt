package com.kabigonis.sorairo

import android.os.SystemClock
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
    const val UP_CHUNK_BYTES = 8_000_000
    const val STREAMS = 4
    const val PHASE_MS = 10_000L
    const val WARMUP_MS = 1_000L
    const val DOWN_CAP_BYTES = 100_000_000L
    const val UP_CAP_BYTES = 50_000_000L
    const val PING_HOST = "1.1.1.1"
    const val PING_PORT = 443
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
        val threads = (0 until SpeedTestConfig.STREAMS).map {
            Thread {
                try {
                    worker(counter, stop)
                } catch (_: Exception) {
                    failures.incrementAndGet()
                }
            }.also { t -> t.start() }
        }
        val t0 = SystemClock.elapsedRealtime()
        var lastT = t0
        var lastBytes = 0L
        var live = 0.0
        var warmT = -1L
        var warmBytes = 0L
        while (!cancelled.get()) {
            Thread.sleep(200)
            val now = SystemClock.elapsedRealtime()
            val bytes = counter.get()
            live = smoothSpeed(live, speedMbps(bytes - lastBytes, (now - lastT) / 1000.0))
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
            if (!cancelled.get()) listener.onError("No data received")
            cancelled.set(true)
            return 0.0
        }
        // skip the TCP ramp-up second when there is enough data after it
        return if (warmT >= 0 && endT - warmT >= 2000) speedMbps(endBytes - warmBytes, (endT - warmT) / 1000.0)
        else speedMbps(endBytes, (endT - t0) / 1000.0)
    }

    private fun open(url: String): HttpURLConnection {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 5000
        c.readTimeout = 8000
        c.useCaches = false
        synchronized(connections) { connections.add(c) }
        return c
    }

    private fun downloadStream(counter: AtomicLong, stop: AtomicBoolean) {
        val buf = ByteArray(64 * 1024)
        while (!stop.get() && !cancelled.get()) {
            val c = open(SpeedTestConfig.DOWN_URL + SpeedTestConfig.DOWN_CHUNK_BYTES)
            try {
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
        while (!stop.get() && !cancelled.get()) {
            val c = open(SpeedTestConfig.UP_URL)
            try {
                c.requestMethod = "POST"
                c.doOutput = true
                c.setFixedLengthStreamingMode(SpeedTestConfig.UP_CHUNK_BYTES)
                c.outputStream.use { out ->
                    var sent = 0
                    while (sent < SpeedTestConfig.UP_CHUNK_BYTES && !stop.get() && !cancelled.get()) {
                        val n = minOf(chunk.size, SpeedTestConfig.UP_CHUNK_BYTES - sent)
                        out.write(chunk, 0, n)
                        sent += n
                        counter.addAndGet(n.toLong())
                    }
                }
                // only finish the exchange when the body was sent in full
                if (!stop.get() && !cancelled.get()) c.responseCode
            } finally {
                synchronized(connections) { connections.remove(c) }
                c.disconnect()
            }
        }
    }
}
