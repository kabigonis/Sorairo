package com.kabigonis.sorairo

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Matrix
import android.graphics.SurfaceTexture
import android.media.MediaMetadataRetriever
import android.media.MediaPlayer
import android.util.Log
import android.view.Surface
import android.view.TextureView
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import java.io.File
import com.kabigonis.sorairo.MainActivity.WallpaperEntry

// Home-screen video wallpaper. The player outlives the view, so a rebuild or a
// trip to another app continues where it was instead of loading again.
private object HomeVideo {
    private var player: MediaPlayer? = null
    private var path = ""
    private var prepared = false
    private var position = 0
    private var shown = true
    private var surface: Surface? = null
    private var view: HomeVideoView? = null

    fun load(file: File) {
        if (path != file.absolutePath) { release(); path = file.absolutePath }
        if (player != null) return
        val media = MediaPlayer()
        player = media
        try {
            media.setDataSource(path)
            media.setSurface(surface)
            media.setVolume(0f, 0f)
            media.isLooping = true
            media.setOnPreparedListener { prepared = true; it.seekTo(position); play(); view?.crop() }
            media.setOnVideoSizeChangedListener { _, _, _ -> view?.crop() }
            media.setOnErrorListener { _, _, _ -> drop(); true }
            media.prepareAsync()
        } catch (e: Exception) {
            Log.w("SorairoLive", "home video failed", e)
            drop()
        }
    }

    fun attach(target: HomeVideoView, texture: SurfaceTexture) {
        view = target
        surface?.release()
        surface = Surface(texture)
        if (player == null && path.isNotEmpty()) load(File(path))
        else runCatching { player?.setSurface(surface) }
        play()
    }

    fun detach(target: HomeVideoView) {
        if (view !== target) return
        view = null
        runCatching { player?.setSurface(null) }
        surface?.release()
        surface = null
        play()
    }

    fun setShown(value: Boolean) { shown = value; play() }

    fun size(): Pair<Int, Int>? = player?.takeIf { prepared }?.let { it.videoWidth to it.videoHeight }

    private fun play() {
        val media = player?.takeIf { prepared } ?: return
        runCatching {
            if (shown && surface != null) media.start()
            else if (media.isPlaying) media.pause()
        }
    }

    /** Lets go of the player but remembers the position. */
    private fun drop() {
        if (prepared) runCatching { position = player!!.currentPosition }
        prepared = false
        runCatching { player?.release() }
        player = null
    }

    fun release() {
        drop()
        path = ""
        position = 0
    }
}

private class HomeVideoView(context: Context) : TextureView(context), TextureView.SurfaceTextureListener {
    init {
        isOpaque = false
        surfaceTextureListener = this
    }

    /** Centre-crop: fill the screen without stretching. */
    fun crop() {
        val (w, h) = HomeVideo.size() ?: return
        if (w <= 0 || h <= 0 || width <= 0 || height <= 0) return
        val fit = coverFit(w, h, width, height)
        setTransform(Matrix().apply {
            setScale(w * fit.scale / width, h * fit.scale / height, width / 2f, height / 2f)
        })
    }

    override fun onSurfaceTextureAvailable(texture: SurfaceTexture, width: Int, height: Int) {
        HomeVideo.attach(this, texture)
        crop()
    }
    override fun onSurfaceTextureSizeChanged(texture: SurfaceTexture, width: Int, height: Int) = crop()
    override fun onSurfaceTextureDestroyed(texture: SurfaceTexture): Boolean {
        HomeVideo.detach(this)
        return true
    }
    override fun onSurfaceTextureUpdated(texture: SurfaceTexture) {}
    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        HomeVideo.setShown(visibility == View.VISIBLE)
    }
}

internal fun MainActivity.showHomeVideo(entry: WallpaperEntry) {
    val parent = wall.parent as? ViewGroup ?: return
    val file = File(wallpaperDir(), entry.file)
    showPoster(entry, file)
    HomeVideo.load(file)
    if ((0 until parent.childCount).none { parent.getChildAt(it) is HomeVideoView }) {
        parent.addView(HomeVideoView(this), parent.indexOfChild(wall) + 1, FrameLayout.LayoutParams(-1, -1))
    }
}

/** First frame underneath, so there is a picture instead of black while the player gets ready. */
private fun MainActivity.showPoster(entry: WallpaperEntry, file: File) {
    screenWallpaperCache.get(entry.id)?.let { wall.setImageBitmap(it); return }
    wall.setImageDrawable(null)
    wallpaperExecutor.execute {
        val frame: Bitmap? = try {
            val retriever = MediaMetadataRetriever()
            try {
                retriever.setDataSource(file.absolutePath)
                retriever.getFrameAtTime(0L)
            } finally { retriever.release() }
        } catch (_: Exception) { null } catch (_: OutOfMemoryError) { null }
        handler.post {
            if (frame != null && prefs.getString("wall_current_id", null) == entry.id) {
                screenWallpaperCache.put(entry.id, frame)
                wall.setImageBitmap(frame)
            }
        }
    }
}

internal fun MainActivity.clearHomeVideo() {
    HomeVideo.release()
    if (!wallInitialized) return
    val parent = wall.parent as? ViewGroup ?: return
    for (i in parent.childCount - 1 downTo 0) {
        if (parent.getChildAt(i) is HomeVideoView) parent.removeViewAt(i)
    }
}
