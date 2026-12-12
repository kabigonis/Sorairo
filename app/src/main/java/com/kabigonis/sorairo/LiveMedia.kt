package com.kabigonis.sorairo

import java.io.EOFException
import java.io.InputStream

// Pure logic for animated wallpapers (no Android classes), covered by LiveMediaTest.

internal enum class LiveKind { GIF, VIDEO, BAD_GIF, IMAGE }

/** Provisional limits: NOT measured on the tablet yet. */
internal const val MAX_VIDEO_BYTES = 300L * 1024 * 1024
internal const val MAX_GIF_BYTES = 100L * 1024 * 1024
/** API 26-27 plays GIFs with Movie, which holds the whole file on the Java heap. */
internal const val MAX_LEGACY_GIF_BYTES = 32L * 1024 * 1024

private val VIDEO_EXT_BY_MIME = mapOf(
    "video/mp4" to "mp4", "video/x-m4v" to "m4v", "video/quicktime" to "mov",
    "video/webm" to "webm", "video/x-matroska" to "mkv", "video/matroska" to "mkv",
    "video/3gpp" to "3gp", "video/3gpp2" to "3g2", "video/mp2t" to "ts", "video/mp2ts" to "ts",
    "video/avi" to "avi", "video/x-msvideo" to "avi"
)
private val VIDEO_EXTS = VIDEO_EXT_BY_MIME.values.toSet()
private val STILL_BRANDS = setOf("heic", "heix", "heif", "mif1", "msf1", "avif", "avis")

internal fun extensionOf(name: String): String = name.substringAfterLast('.', "").lowercase()

internal fun isGifHeader(header: ByteArray): Boolean =
    header.size >= 6 && String(header, 0, 6, Charsets.ISO_8859_1).let { it == "GIF87a" || it == "GIF89a" }

/** Container guessed from the first bytes, or null when they don't look like a video. */
internal fun sniffVideoExtension(header: ByteArray): String? {
    val text = String(header, Charsets.ISO_8859_1)
    if (text.length >= 12 && text.substring(4, 8) == "ftyp") {
        val brand = text.substring(8, 12)
        return when {
            brand in STILL_BRANDS -> null
            brand == "qt  " -> "mov"
            brand.startsWith("3g2") -> "3g2"
            brand.startsWith("3g") -> "3gp"
            else -> "mp4"
        }
    }
    val ebml = header.size >= 4 && header[0] == 0x1A.toByte() && header[1] == 0x45.toByte() &&
        header[2] == 0xDF.toByte() && header[3] == 0xA3.toByte()
    return if (ebml) (if (text.contains("webm")) "webm" else "mkv") else null
}

internal fun classifyMedia(mime: String, name: String, header: ByteArray): LiveKind {
    val type = mime.lowercase()
    return when {
        isGifHeader(header) -> LiveKind.GIF
        type == "image/gif" -> LiveKind.BAD_GIF
        type.startsWith("image/") -> LiveKind.IMAGE
        type.startsWith("video/") -> LiveKind.VIDEO
        extensionOf(name) == "gif" -> LiveKind.BAD_GIF
        extensionOf(name) in VIDEO_EXTS || sniffVideoExtension(header) != null -> LiveKind.VIDEO
        else -> LiveKind.IMAGE
    }
}

/** Extension for the stored copy. Playback does not depend on it: MediaPlayer reads the content. */
internal fun videoExtension(mime: String, name: String, header: ByteArray): String =
    VIDEO_EXT_BY_MIME[mime.lowercase()]
        ?: extensionOf(name).takeIf { it in VIDEO_EXTS }
        ?: sniffVideoExtension(header)
        ?: "video"

internal fun sizeLimit(kind: LiveKind, sdk: Int): Long = when {
    kind == LiveKind.VIDEO -> MAX_VIDEO_BYTES
    sdk < 28 -> MAX_LEGACY_GIF_BYTES
    else -> MAX_GIF_BYTES
}

/** Null if the size is fine, otherwise a sentence for the person. */
internal fun sizeProblem(kind: LiveKind, bytes: Long, sdk: Int): String? {
    val limit = sizeLimit(kind, sdk)
    val label = if (kind == LiveKind.VIDEO) "video" else "GIF"
    return when {
        bytes <= 0L -> "The file is empty."
        bytes > limit -> "This $label is ${(bytes + 1048575) / 1048576} MB. The limit is ${limit / 1048576} MB."
        else -> null
    }
}

// ---------------------------------------------------------------- GIF timing

internal class GifInfo(val width: Int, val height: Int, val frames: Int, val durationMs: Long, val plays: Int)

/** Like browsers, treat a delay of 0 or 1 hundredths as 100 ms. */
internal fun gifDelayMs(hundredths: Int): Int = if (hundredths <= 1) 100 else hundredths * 10

/**
 * Walks the GIF blocks without decoding pixels, so memory use does not grow with the file.
 * plays = 0 means forever. A truncated file returns the frames that are complete. Null if not a GIF.
 */
internal fun readGifInfo(input: InputStream): GifInfo? {
    fun byte(): Int = input.read().also { if (it < 0) throw EOFException() }
    fun short(): Int { val low = byte(); return low or (byte() shl 8) }
    fun skip(count: Int) = repeat(count) { byte() }
    fun skipSubBlocks() { while (true) { val n = byte(); if (n == 0) return; skip(n) } }

    var width = 0
    var height = 0
    var frames = 0
    var duration = 0L
    var plays = 1
    var delay = 0
    try {
        val header = ByteArray(6) { byte().toByte() }
        if (!isGifHeader(header)) return null
        width = short()
        height = short()
        val packed = byte()
        skip(2)
        if (packed and 0x80 != 0) skip(3 * (2 shl (packed and 7)))
        while (true) {
            when (byte()) {
                0x21 -> when (byte()) {
                    0xF9 -> {
                        val size = byte()
                        if (size >= 4) { byte(); delay = short(); byte(); skip(size - 4) } else skip(size)
                        skipSubBlocks()
                    }
                    0xFF -> {
                        val name = String(ByteArray(byte()) { byte().toByte() }, Charsets.ISO_8859_1)
                        while (true) {
                            val n = byte()
                            if (n == 0) break
                            val data = ByteArray(n) { byte().toByte() }
                            if (name == "NETSCAPE2.0" && n >= 3 && data[0].toInt() == 1) {
                                val loops = (data[1].toInt() and 0xFF) or ((data[2].toInt() and 0xFF) shl 8)
                                plays = if (loops == 0) 0 else loops + 1
                            }
                        }
                    }
                    else -> skipSubBlocks()
                }
                0x2C -> {
                    skip(8)
                    val flags = byte()
                    if (flags and 0x80 != 0) skip(3 * (2 shl (flags and 7)))
                    byte()
                    skipSubBlocks()
                    frames++
                    duration += gifDelayMs(delay)
                    delay = 0
                }
                else -> break
            }
        }
    } catch (_: EOFException) {
    }
    return if (width > 0 && height > 0 && frames > 0) GifInfo(width, height, frames, duration, plays) else null
}

/** Position to show on the API 26-27 Movie path; a finite GIF stops on its last frame. */
internal fun movieTimeMs(elapsed: Long, duration: Long, plays: Int): Long {
    if (duration <= 0L) return 0L
    return if (plays > 0 && elapsed >= duration * plays) duration - 1 else elapsed % duration
}

// ---------------------------------------------------------------- drawing, state, labels

internal class CoverFit(val scale: Float, val dx: Float, val dy: Float)

/** Centre-crop: fill the destination, keep proportions. */
internal fun coverFit(srcW: Int, srcH: Int, dstW: Int, dstH: Int): CoverFit {
    val w = srcW.coerceAtLeast(1)
    val h = srcH.coerceAtLeast(1)
    val scale = maxOf(dstW.toFloat() / w, dstH.toFloat() / h)
    return CoverFit(scale, (dstW - w * scale) / 2f, (dstH - h * scale) / 2f)
}

internal fun shouldPlay(visible: Boolean, screenOn: Boolean, powerSave: Boolean): Boolean =
    visible && screenOn && !powerSave

internal fun liveLabel(mediaType: String, durationMs: Long): String {
    val kind = if (mediaType == "gif") "GIF" else "video"
    if (durationMs <= 0L) return kind
    val seconds = (durationMs + 999) / 1000
    return "%s · %d:%02d".format(kind, seconds / 60, seconds % 60)
}
