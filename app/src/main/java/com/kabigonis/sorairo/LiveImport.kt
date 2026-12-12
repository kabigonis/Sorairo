package com.kabigonis.sorairo

import android.media.MediaCodecList
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.media.MediaPlayer
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import android.provider.OpenableColumns
import android.util.Log
import java.io.File
import java.util.UUID
import com.kabigonis.sorairo.MainActivity.WallpaperEntry

private const val TAG = "SorairoLive"
private const val SPARE_BYTES = 200L * 1024 * 1024

private fun MainActivity.displayName(uri: Uri): Pair<String, Long> {
    var name = uri.lastPathSegment.orEmpty()
    var size = -1L
    runCatching {
        contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use {
            if (it.moveToFirst()) {
                if (!it.isNull(0)) name = it.getString(0)
                if (!it.isNull(1)) size = it.getLong(1)
            }
        }
    }
    return name to size
}

/** Shows why an import was refused (the caller's toast is generic) and aborts it. */
private fun MainActivity.reject(reason: String): Nothing {
    Log.w(TAG, "import refused: $reason")
    handler.post {
        if (!isFinishing && !isDestroyed) showSorairoConfirmDialog("Can't use this file", reason, "OK") {}
    }
    throw IllegalArgumentException(reason)
}

/** Before copying: refuse an animated file that is too big or won't fit, using the size the provider reports. */
internal fun MainActivity.checkImportSource(uri: Uri) {
    val (name, size) = displayName(uri)
    if (size < 0) return
    val mime = contentResolver.getType(uri).orEmpty()
    val kind = classifyMedia(mime, name, ByteArray(0))
    if (kind != LiveKind.GIF && kind != LiveKind.VIDEO && kind != LiveKind.BAD_GIF) return
    sizeProblem(if (kind == LiveKind.VIDEO) kind else LiveKind.GIF, size, Build.VERSION.SDK_INT)?.let { reject(it) }
    if (cacheDir.usableSpace < size + SPARE_BYTES) reject("Not enough free storage to import this file.")
}

/** Imports [sourceFile] if it is a GIF or video. Returns null for still images, which the caller handles. */
internal fun MainActivity.importAnimatedWallpaper(
    sourceFile: File, uri: Uri, source: String, contentHash: String
): WallpaperEntry? {
    val started = SystemClock.elapsedRealtime()
    val name = displayName(uri).first
    val mime = contentResolver.getType(uri).orEmpty()
    val header = ByteArray(64)
    sourceFile.inputStream().use { it.read(header) }
    val kind = classifyMedia(mime, name, header)
    if (kind == LiveKind.IMAGE) return null
    if (kind == LiveKind.BAD_GIF) reject("This file is named like a GIF but isn't one.")
    val bytes = sourceFile.length()
    sizeProblem(kind, bytes, Build.VERSION.SDK_INT)?.let { reject(it) }

    val problem = try {
        if (kind == LiveKind.GIF) {
            if (sourceFile.inputStream().buffered().use { readGifInfo(it) } == null) "This GIF is damaged." else null
        } else videoProblem(sourceFile)
    } catch (e: OutOfMemoryError) {
        "This file needs more memory than is available."
    } catch (e: Exception) {
        Log.w(TAG, "probe failed", e)
        "This tablet can't read this video format."
    }
    if (problem != null) reject(problem)

    val id = UUID.randomUUID().toString()
    val extension = if (kind == LiveKind.GIF) "gif" else videoExtension(mime, name, header)
    val destination = File(wallpaperDir(), "$id.$extension")
    // Same storage, so a rename avoids a second copy of a large file.
    if (!sourceFile.renameTo(destination)) sourceFile.copyTo(destination)
    val entry = WallpaperEntry(id, destination.name, source, sha256 = contentHash,
        mediaType = if (kind == LiveKind.GIF) "gif" else "video")
    synchronized(this) {
        readWallpaperIndex().firstOrNull { it.sha256 == contentHash }?.let { destination.delete(); return it }
        val items = readWallpaperIndex()
        items.add(0, entry)
        writeWallpaperIndex(items)
    }
    Log.i(TAG, "imported $bytes bytes, checks and save took ${SystemClock.elapsedRealtime() - started} ms")
    return entry
}

/** Null if this device can play the file, otherwise a sentence for the person. Throws if unreadable. */
private fun videoProblem(file: File): String? {
    val extractor = MediaExtractor()
    try {
        extractor.setDataSource(file.absolutePath)
        val format = (0 until extractor.trackCount).map { extractor.getTrackFormat(it) }
            .firstOrNull { it.getString(MediaFormat.KEY_MIME)?.startsWith("video/") == true }
            ?: return "This file has no video this tablet can read."
        val type = format.getString(MediaFormat.KEY_MIME)!!
        val width = format.getInteger(MediaFormat.KEY_WIDTH)
        val height = format.getInteger(MediaFormat.KEY_HEIGHT)
        val wanted = MediaFormat.createVideoFormat(type, width, height)
        if (MediaCodecList(MediaCodecList.REGULAR_CODECS).findDecoderForFormat(wanted) == null) {
            return "This tablet can't decode ${type.removePrefix("video/")} video at ${width}x$height."
        }
    } finally {
        extractor.release()
    }
    val player = MediaPlayer()
    try {
        player.setDataSource(file.absolutePath)
        player.prepare()
        if (player.videoWidth <= 0) return "This tablet can't play the video in this file."
    } finally {
        player.release()
    }
    val retriever = MediaMetadataRetriever()
    try {
        retriever.setDataSource(file.absolutePath)
        val frame = retriever.getFrameAtTime() ?: return "No picture could be read from this video."
        frame.recycle()
    } finally {
        retriever.release()
    }
    return null
}
