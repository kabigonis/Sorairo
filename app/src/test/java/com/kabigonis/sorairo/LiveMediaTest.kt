package com.kabigonis.sorairo

import java.io.ByteArrayOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LiveMediaTest {
    private fun bytes(text: String) = text.toByteArray(Charsets.ISO_8859_1)
    private fun ftyp(brand: String) = bytes("\u0000\u0000\u0000\u0018ftyp$brand")

    /** A 2x1 GIF with one frame per delay (hundredths of a second). */
    private fun gif(delays: List<Int>, loops: Int? = null): ByteArray {
        val out = ByteArrayOutputStream()
        fun put(vararg v: Int) = v.forEach { out.write(it) }
        out.write(bytes("GIF89a"))
        put(2, 0, 1, 0, 0x80, 0, 0, 0, 0, 0, 255, 255, 255)
        if (loops != null) {
            put(0x21, 0xFF, 11)
            out.write(bytes("NETSCAPE2.0"))
            put(3, 1, loops and 0xFF, loops shr 8, 0)
        }
        delays.forEach {
            put(0x21, 0xF9, 4, 0, it and 0xFF, it shr 8, 0, 0)
            put(0x2C, 0, 0, 0, 0, 2, 0, 1, 0, 0, 2, 2, 0x44, 0x0A, 0)
        }
        put(0x3B)
        return out.toByteArray()
    }

    private fun info(data: ByteArray) = readGifInfo(data.inputStream())

    @Test fun anyGifIsDetectedByContent() {
        assertEquals(LiveKind.GIF, classifyMedia("", "picture.bin", gif(listOf(5))))
        assertEquals(LiveKind.BAD_GIF, classifyMedia("image/gif", "a.gif", bytes("not a gif")))
    }

    @Test fun videosAndStillsAreSeparated() {
        assertEquals(LiveKind.VIDEO, classifyMedia("video/x-unknown", "a", ByteArray(0)))
        assertEquals(LiveKind.VIDEO, classifyMedia("", "a.MKV", ByteArray(0)))
        assertEquals(LiveKind.VIDEO, classifyMedia("application/octet-stream", "a", ftyp("isom")))
        assertEquals(LiveKind.IMAGE, classifyMedia("", "a", ftyp("heic")))
        assertEquals(LiveKind.IMAGE, classifyMedia("image/jpeg", "a.jpg", ByteArray(0)))
    }

    @Test fun extensionPrefersMimeThenNameThenContent() {
        assertEquals("mov", videoExtension("video/quicktime", "a.mp4", ByteArray(0)))
        assertEquals("m4v", videoExtension("video/unknown", "a.m4v", ByteArray(0)))
        assertEquals("3gp", videoExtension("", "a", ftyp("3gp5")))
        assertEquals("video", videoExtension("video/unknown", "a", ByteArray(0)))
    }

    @Test fun limits() {
        assertNull(sizeProblem(LiveKind.VIDEO, MAX_VIDEO_BYTES, 36))
        assertNotNull(sizeProblem(LiveKind.VIDEO, MAX_VIDEO_BYTES + 1, 36))
        assertNull(sizeProblem(LiveKind.GIF, MAX_GIF_BYTES, 28))
        assertNotNull(sizeProblem(LiveKind.GIF, MAX_LEGACY_GIF_BYTES + 1, 27))
        assertNotNull(sizeProblem(LiveKind.GIF, 0, 36))
    }

    @Test fun frameDelaysAndLoops() {
        val once = info(gif(listOf(0, 1, 2, 50)))!!
        assertEquals(4, once.frames)
        assertEquals(720L, once.durationMs)
        assertEquals(1, once.plays)
        assertEquals(0, info(gif(listOf(10), 0))!!.plays)
        assertEquals(4, info(gif(listOf(10), 3))!!.plays)
    }

    @Test fun longAndTruncatedGifs() {
        assertEquals(50_000L, info(gif(List(5000) { 1 } , 0))!!.durationMs / 10)
        val cut = gif(listOf(10, 10, 10))
        assertTrue(info(cut.copyOf(cut.size - 8))!!.frames == 2)
        assertNull(info(bytes("GIF89a")))
    }

    @Test fun movieTime() {
        assertEquals(50L, movieTimeMs(1050, 1000, 0))
        assertEquals(999L, movieTimeMs(2500, 1000, 2))
        assertEquals(500L, movieTimeMs(1500, 1000, 2))
    }

    @Test fun centreCropCoversWithoutStretching() {
        val fit = coverFit(100, 200, 400, 400)
        assertEquals(4f, fit.scale, 0f)
        assertEquals(0f, fit.dx, 0f)
        assertEquals(-200f, fit.dy, 0f)
    }

    @Test fun playStateAndLabel() {
        assertTrue(shouldPlay(true, true, false))
        assertEquals(false, shouldPlay(true, false, false))
        assertEquals(false, shouldPlay(true, true, true))
        assertEquals("GIF · 0:03", liveLabel("gif", 2100))
        assertEquals("video · 1:05", liveLabel("video", 65_000))
    }
}
