package com.kabigonis.sorairo

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ImageDecoder
import android.graphics.Movie
import android.graphics.drawable.AnimatedImageDrawable
import android.graphics.drawable.Drawable
import android.media.MediaPlayer
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.service.wallpaper.WallpaperService
import android.util.Log
import android.view.SurfaceHolder
import android.widget.Toast
import androidx.core.content.ContextCompat
import java.io.File
import java.util.concurrent.Executors

/**
 * System live-wallpaper renderer for media stored in Sorairo's wallpaper library.
 * The selected file is read from the app's private wallpaper directory.
 */
class SorairoLiveWallpaperService : WallpaperService() {
    private val decodeExecutor = Executors.newSingleThreadExecutor()

    override fun onCreateEngine(): Engine = MediaEngine()

    override fun onDestroy() {
        decodeExecutor.shutdown()
        super.onDestroy()
    }

    private inner class MediaEngine : Engine(), Drawable.Callback,
        SharedPreferences.OnSharedPreferenceChangeListener {
        private val handler = Handler(Looper.getMainLooper())
        private var generation = 0
        private var playingFile: File? = null
        private var picture: Drawable? = null
        private var movie: Movie? = null
        private var movieElapsed = 0L
        private var movieLastTick = 0L
        private var plays = 0
        private var player: MediaPlayer? = null
        private var prepared = false
        private var visible = false
        private var screenOn = true
        private var powerSave = false
        /** A surface that was drawn with a Canvas may refuse a video decoder afterwards. */
        private var canvasUsed = false

        private val power by lazy { getSystemService(Context.POWER_SERVICE) as PowerManager }
        private val prefs by lazy { getSharedPreferences("launcher", MODE_PRIVATE) }

        private val stateReceiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                when (intent?.action) {
                    Intent.ACTION_SCREEN_OFF -> screenOn = false
                    Intent.ACTION_SCREEN_ON -> screenOn = true
                    PowerManager.ACTION_POWER_SAVE_MODE_CHANGED -> powerSave = power.isPowerSaveMode
                }
                updatePlayback()
            }
        }

        private val movieTick = object : Runnable {
            override fun run() {
                val current = movie ?: return
                if (!playing()) return
                val now = SystemClock.uptimeMillis()
                movieElapsed += now - movieLastTick
                movieLastTick = now
                renderFrame()
                val duration = current.duration().coerceAtLeast(1).toLong()
                if (plays == 0 || movieElapsed < duration * plays) handler.postDelayed(this, 33L)
            }
        }

        override fun onCreate(surfaceHolder: SurfaceHolder) {
            super.onCreate(surfaceHolder)
            screenOn = power.isInteractive
            powerSave = power.isPowerSaveMode
            val filter = IntentFilter().apply {
                addAction(Intent.ACTION_SCREEN_OFF)
                addAction(Intent.ACTION_SCREEN_ON)
                addAction(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED)
            }
            ContextCompat.registerReceiver(this@SorairoLiveWallpaperService, stateReceiver, filter,
                ContextCompat.RECEIVER_NOT_EXPORTED)
            prefs.registerOnSharedPreferenceChangeListener(this)
        }

        override fun onSurfaceCreated(holder: SurfaceHolder) {
            super.onSurfaceCreated(holder)
            canvasUsed = false
            startMedia()
        }

        override fun onSurfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
            super.onSurfaceChanged(holder, format, width, height)
            renderFrame()
        }

        override fun onVisibilityChanged(isVisible: Boolean) {
            visible = isVisible
            if (isVisible) {
                screenOn = power.isInteractive
                powerSave = power.isPowerSaveMode
            }
            updatePlayback()
        }

        override fun onSurfaceDestroyed(holder: SurfaceHolder) {
            releaseMedia()
            super.onSurfaceDestroyed(holder)
        }

        override fun onDestroy() {
            prefs.unregisterOnSharedPreferenceChangeListener(this)
            runCatching { unregisterReceiver(stateReceiver) }
            releaseMedia()
            super.onDestroy()
        }

        /** Picks up a new choice while this wallpaper is already active. */
        override fun onSharedPreferenceChanged(changed: SharedPreferences?, key: String?) {
            if (key != "live_wallpaper_file" || !surfaceHolder.surface.isValid) return
            val next = selectedFile()
            if (next == null && playingFile?.isFile == true) return
            if (next != playingFile) startMedia()
        }

        private fun selectedFile(): File? {
            val name = prefs.getString("live_wallpaper_file", null) ?: return null
            if (name.contains('/') || name.contains('\\')) return null
            return File(File(filesDir, "wallpapers"), name).takeIf { it.isFile }
        }

        private fun playing() = shouldPlay(visible, screenOn, powerSave)

        private fun startMedia() {
            releaseMedia()
            val file = selectedFile() ?: return
            playingFile = file
            val header = ByteArray(6)
            runCatching { file.inputStream().use { it.read(header) } }
            if (isGifHeader(header)) startGif(file) else startVideo(file)
        }

        private fun startGif(file: File) {
            val ticket = generation
            val frame = surfaceHolder.surfaceFrame
            val targetW = frame.width()
            val targetH = frame.height()
            decodeExecutor.execute {
                var drawable: Drawable? = null
                var legacy: Movie? = null
                var loops = 0
                try {
                    if (Build.VERSION.SDK_INT >= 28) {
                        drawable = ImageDecoder.decodeDrawable(ImageDecoder.createSource(file)) { decoder, info, _ ->
                            // Shrink a GIF that is larger than needed to cover the screen; never enlarge it here.
                            val w = info.size.width
                            val h = info.size.height
                            val scale = if (targetW > 0 && targetH > 0) coverFit(w, h, targetW, targetH).scale else 1f
                            if (scale < 1f) decoder.setTargetSize(
                                (w * scale).toInt().coerceAtLeast(1), (h * scale).toInt().coerceAtLeast(1))
                        }
                    } else {
                        legacy = Movie.decodeFile(file.absolutePath)
                        loops = file.inputStream().buffered().use { readGifInfo(it) }?.plays ?: 0
                    }
                } catch (e: Exception) {
                    Log.w(TAG, "couldn't decode GIF", e)
                } catch (e: OutOfMemoryError) {
                    Log.w(TAG, "out of memory decoding GIF", e)
                }
                handler.post {
                    if (ticket != generation) return@post
                    if (drawable == null && legacy == null) {
                        report("Sorairo couldn't play this GIF")
                        return@post
                    }
                    picture = drawable?.also { it.callback = this@MediaEngine }
                    movie = legacy
                    plays = loops
                    updatePlayback()
                    renderFrame()
                }
            }
        }

        private fun startVideo(file: File) {
            val media = MediaPlayer()
            player = media
            try {
                // setSurface, not setDisplay: setDisplay asks to keep the screen on, which wallpapers forbid.
                media.setSurface(surfaceHolder.surface)
                media.setVolume(0f, 0f)
                media.isLooping = true
                media.setDataSource(file.absolutePath)
                media.setOnPreparedListener {
                    prepared = true
                    runCatching { it.setVideoScalingMode(MediaPlayer.VIDEO_SCALING_MODE_SCALE_TO_FIT_WITH_CROPPING) }
                    if (playing()) it.start() else it.seekTo(0)
                }
                media.setOnErrorListener { _, what, extra ->
                    videoFailed("error $what/$extra")
                    true
                }
                media.prepareAsync()
            } catch (e: Exception) {
                videoFailed(e.toString())
            }
        }

        private fun videoFailed(detail: String) {
            Log.w(TAG, "video wallpaper failed: $detail")
            report(if (canvasUsed) "Video didn't start. Set a still wallpaper once, then set this video again"
                else "Sorairo couldn't play this video")
            releasePlayer()
        }

        private fun report(message: String) {
            Log.w(TAG, message)
            Toast.makeText(applicationContext, message, Toast.LENGTH_LONG).show()
        }

        private fun updatePlayback() {
            val play = playing()
            player?.let { media ->
                if (prepared) runCatching {
                    if (play && !media.isPlaying) media.start()
                    else if (!play && media.isPlaying) media.pause()
                }
            }
            if (Build.VERSION.SDK_INT >= 28) (picture as? AnimatedImageDrawable)?.let {
                if (play) it.start() else it.stop()
            }
            handler.removeCallbacks(movieTick)
            if (movie != null && play) {
                movieLastTick = SystemClock.uptimeMillis()
                handler.post(movieTick)
            }
            if (play) renderFrame()
        }

        private fun renderFrame() {
            val drawable = picture
            val legacy = movie
            if (drawable == null && legacy == null) return
            val holder = surfaceHolder
            if (!holder.surface.isValid) return
            // Software canvas: AnimatedImageDrawable then schedules each frame through this Drawable.Callback.
            val canvas: Canvas = try { holder.lockCanvas() ?: return } catch (_: Exception) { return }
            canvasUsed = true
            try {
                val width = drawable?.intrinsicWidth ?: legacy!!.width()
                val height = drawable?.intrinsicHeight ?: legacy!!.height()
                val fit = coverFit(width, height, canvas.width, canvas.height)
                canvas.drawColor(Color.BLACK)
                canvas.translate(fit.dx, fit.dy)
                canvas.scale(fit.scale, fit.scale)
                if (drawable != null) {
                    drawable.setBounds(0, 0, width, height)
                    drawable.draw(canvas)
                } else {
                    legacy!!.setTime(movieTimeMs(movieElapsed, legacy.duration().toLong(), plays).toInt())
                    legacy.draw(canvas, 0f, 0f)
                }
            } catch (e: Exception) {
                Log.w(TAG, "couldn't draw GIF frame", e)
            } finally {
                runCatching { holder.unlockCanvasAndPost(canvas) }
            }
        }

        override fun invalidateDrawable(who: Drawable) {
            if (who === picture && visible && screenOn) renderFrame()
        }

        override fun scheduleDrawable(who: Drawable, what: Runnable, time: Long) {
            handler.removeCallbacks(what, who)
            handler.postAtTime(what, who, time)
        }

        override fun unscheduleDrawable(who: Drawable, what: Runnable) {
            handler.removeCallbacks(what, who)
        }

        private fun releasePlayer() {
            prepared = false
            player?.let { media ->
                runCatching { media.setOnPreparedListener(null); media.reset() }
                runCatching { media.release() }
            }
            player = null
        }

        private fun releaseMedia() {
            generation++
            playingFile = null
            handler.removeCallbacks(movieTick)
            picture?.let {
                if (Build.VERSION.SDK_INT >= 28) (it as? AnimatedImageDrawable)?.stop()
                it.callback = null
                handler.removeCallbacksAndMessages(it)
            }
            picture = null
            movie = null
            movieElapsed = 0L
            releasePlayer()
        }
    }

    private companion object {
        const val TAG = "SorairoLive"
    }
}
