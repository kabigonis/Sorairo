package com.kabigonis.sorairo

import android.app.WallpaperManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.widget.Toast
import java.io.File
import com.kabigonis.sorairo.MainActivity.WallpaperEntry

private val frameExecutor = java.util.concurrent.Executors.newSingleThreadExecutor()
private val frameLatest = java.util.concurrent.ConcurrentHashMap<Int, Int>()
private val frameCounter = java.util.concurrent.atomic.AtomicInteger()

/** True while Sorairo's live wallpaper is the Android home wallpaper. */
internal fun MainActivity.isSorairoLiveWallpaperActive(): Boolean = runCatching {
    val info = WallpaperManager.getInstance(this).wallpaperInfo
    info != null && info.packageName == packageName &&
        info.serviceName == SorairoLiveWallpaperService::class.java.name
}.getOrDefault(false)

/**
 * Applies a GIF/video to Android without the system chooser when it can.
 * Already active: only the chosen file changes. Otherwise, if [stillFrameIfInactive],
 * a still frame is set directly on the screens in [which]. Returns false when the
 * caller should open the chooser.
 */
internal fun MainActivity.applyAnimatedSystemWallpaper(
    entry: WallpaperEntry, which: Int, stillFrameIfInactive: Boolean
): Boolean {
    if (entry.mediaType != "gif" && entry.mediaType != "video") return false
    if (isSorairoLiveWallpaperActive()) {
        prefs.edit().putString("live_wallpaper_file", entry.file).apply()
        if (!stillFrameIfInactive) sorairoToast(this, "Live wallpaper updated", Toast.LENGTH_SHORT)
        return true
    }
    if (!stillFrameIfInactive) return false
    prefs.edit().putString("live_wallpaper_file", entry.file).apply()
    val ticket = frameCounter.incrementAndGet()
    frameLatest[which] = ticket
    frameExecutor.execute {
        if (frameLatest[which] != ticket) return@execute
        val result = runCatching {
            val frame = firstFrame(entry) ?: error("couldn't read a frame from this wallpaper")
            try {
                WallpaperManager.getInstance(applicationContext).setBitmap(frame, null, true, which)
            } finally {
                frame.recycle()
            }
        }
        handler.post {
            result.onFailure {
                sorairoToast(this, it.message ?: "couldn't apply system wallpaper", Toast.LENGTH_LONG)
            }
        }
    }
    return true
}

private fun MainActivity.firstFrame(entry: WallpaperEntry): Bitmap? {
    val path = File(wallpaperDir(), entry.file).absolutePath
    return try {
        if (entry.mediaType == "gif") BitmapFactory.decodeFile(path)
        else {
            val retriever = MediaMetadataRetriever()
            try {
                retriever.setDataSource(path)
                retriever.getFrameAtTime(0L)
            } finally { retriever.release() }
        }
    } catch (_: OutOfMemoryError) { null }
}

internal fun MainActivity.confirmRemoveWallpaper(entry: WallpaperEntry) {
    showSorairoConfirmDialog(
        "Remove this wallpaper?",
        "This removes the saved copy from your wallpaper library.",
        "Remove"
    ) {
        removeWallpaper(entry)
        fillWallpaperSettings()
    }
}
