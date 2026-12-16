package com.kabigonis.sorairo

import android.app.Dialog
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.ImageDecoder
import android.graphics.drawable.AnimatedImageDrawable
import android.media.AudioManager
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.text.TextUtils
import android.view.Gravity
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.VideoView
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.min
import com.kabigonis.sorairo.MainActivity.WallpaperEntry

// The "live" tab of the wallpaper page: animated entries only.

private val liveDurations = ConcurrentHashMap<String, Long>()

internal fun MainActivity.buildLiveWallpaperSection(target: LinearLayout) {
    val p = pal
    target.addView(txt(12f, p.cAccent, "[ + import GIF or video ]").apply {
        setPadding(dp(2), dp(8), 0, dp(10))
        setOnClickListener { pickWall.launch(arrayOf("image/gif", "video/*")) }
    })
    val entries = readWallpaperIndex().filter { it.mediaType == "gif" || it.mediaType == "video" }
    if (entries.isEmpty()) {
        target.addView(txt(12f, p.cDim, "no live wallpapers yet"))
        return
    }
    val grid = RecyclerView(this).apply {
        layoutManager = GridLayoutManager(this@buildLiveWallpaperSection, 3)
        isNestedScrollingEnabled = false
        overScrollMode = android.view.View.OVER_SCROLL_NEVER
        adapter = liveAdapter(entries)
    }
    target.addView(grid, LinearLayout.LayoutParams(-1, -2))
    grid.post {
        val columns = (grid.width / dp(132)).coerceIn(1, 10)
        (grid.layoutManager as? GridLayoutManager)?.spanCount = columns
        val rows = (entries.size + columns - 1) / columns
        grid.layoutParams = grid.layoutParams.apply { height = rows * dp(140) }
    }
}

private fun MainActivity.liveAdapter(entries: List<WallpaperEntry>) =
    object : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
        override fun getItemCount() = entries.size

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
            val card = LinearLayout(parent.context).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(3), dp(3), dp(3), dp(3))
                layoutParams = RecyclerView.LayoutParams(-1, dp(136)).apply { setMargins(dp(2), dp(2), dp(2), dp(2)) }
            }
            card.addView(ImageView(parent.context).apply {
                scaleType = ImageView.ScaleType.CENTER_CROP
                background = box(pal.cBg, pal.cDim)
            }, LinearLayout.LayoutParams(-1, dp(92)))
            card.addView(txt(10f, pal.cFg), LinearLayout.LayoutParams(-1, dp(17)))
            card.addView(txt(9f, pal.cDim).apply {
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.MIDDLE
            }, LinearLayout.LayoutParams(-1, dp(15)))
            return object : RecyclerView.ViewHolder(card) {}
        }

        override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
            val entry = entries[position]
            val card = holder.itemView as LinearLayout
            loadLiveThumbnail(entry, card.getChildAt(0) as ImageView)
            loadLiveLabel(entry, card.getChildAt(1) as TextView)
            (card.getChildAt(2) as TextView).text = entry.file
            val current = prefs.getString("wall_current_id", null) == entry.id
            card.background = if (current) box(pal.cBg, pal.cAccent) else null
            card.setOnClickListener { showLivePreview(entry) }
            card.setOnLongClickListener { confirmRemoveWallpaper(entry); true }
        }
    }

/** First frame, scaled down so a 4K video doesn't fill the thumbnail cache. */
private fun MainActivity.loadLiveThumbnail(entry: WallpaperEntry, target: ImageView) {
    if (entry.mediaType == "gif") {
        loadWallpaperThumbnail(entry, target, dp(180))
        return
    }
    target.tag = entry.id
    wallpaperThumbCache.get(entry.id)?.let { target.setImageBitmap(it); return }
    target.setImageDrawable(null)
    wallpaperExecutor.execute {
        val bitmap = try {
            val retriever = MediaMetadataRetriever()
            try {
                retriever.setDataSource(File(wallpaperDir(), entry.file).absolutePath)
                retriever.getFrameAtTime(0L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)?.let { full ->
                    val scale = min(1f, dp(360).toFloat() / maxOf(full.width, full.height))
                    Bitmap.createScaledBitmap(full, (full.width * scale).toInt().coerceAtLeast(1),
                        (full.height * scale).toInt().coerceAtLeast(1), true)
                }
            } finally { retriever.release() }
        } catch (_: Exception) { null } catch (_: OutOfMemoryError) { null }
        if (bitmap != null) wallpaperThumbCache.put(entry.id, bitmap)
        handler.post { if (target.tag == entry.id && bitmap != null) target.setImageBitmap(bitmap) }
    }
}

private fun MainActivity.loadLiveLabel(entry: WallpaperEntry, target: TextView) {
    target.tag = entry.id
    liveDurations[entry.id]?.let { target.text = liveLabel(entry.mediaType, it); return }
    target.text = liveLabel(entry.mediaType, 0L)
    wallpaperExecutor.execute {
        val file = File(wallpaperDir(), entry.file)
        val duration = runCatching {
            if (entry.mediaType == "gif") {
                file.inputStream().buffered().use { readGifInfo(it) }?.durationMs ?: 0L
            } else {
                val retriever = MediaMetadataRetriever()
                try {
                    retriever.setDataSource(file.absolutePath)
                    retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
                } finally { retriever.release() }
            }
        }.getOrDefault(0L)
        liveDurations[entry.id] = duration
        handler.post { if (target.tag == entry.id) target.text = liveLabel(entry.mediaType, duration) }
    }
}

private fun MainActivity.showLivePreview(entry: WallpaperEntry) {
    val p = pal
    val dialog = Dialog(this)
    val shell = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        background = box(solidColor(), p.cAccent)
        setPadding(dp(14), dp(14), dp(14), dp(8))
    }
    val frame = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }
    shell.addView(frame, LinearLayout.LayoutParams(-1, dp(280)))
    val file = File(wallpaperDir(), entry.file)
    var video: VideoView? = null
    if (entry.mediaType == "video") {
        video = VideoView(this).apply {
            // Must be set before the video is opened, or it interrupts the music player.
            setAudioFocusRequest(AudioManager.AUDIOFOCUS_NONE)
            setOnPreparedListener { mp -> mp.setVolume(0f, 0f); mp.isLooping = true; start() }
            setOnErrorListener { _, _, _ -> sorairoToast(context, "couldn't preview this video"); true }
            setVideoURI(Uri.fromFile(file))
        }
        frame.addView(video, FrameLayout.LayoutParams(-1, -1, Gravity.CENTER))
    } else {
        val image = ImageView(this).apply { scaleType = ImageView.ScaleType.FIT_CENTER }
        frame.addView(image, FrameLayout.LayoutParams(-1, -1))
        if (Build.VERSION.SDK_INT >= 28) wallpaperExecutor.execute {
            val drawable = try {
                ImageDecoder.decodeDrawable(ImageDecoder.createSource(file))
            } catch (_: Exception) { null } catch (_: OutOfMemoryError) { null }
            handler.post {
                image.setImageDrawable(drawable)
                (drawable as? AnimatedImageDrawable)?.start()
            }
        } else loadWallpaperThumbnail(entry, image, dp(360))
    }
    fun action(label: String, color: Int, run: () -> Unit) {
        shell.addView(txt(13f, color, label).apply {
            setPadding(dp(4), dp(11), dp(4), dp(11))
            setOnClickListener { dialog.dismiss(); run() }
        })
    }
    action("set as live wallpaper", p.cAccent) { applyWallpaper(entry.id, applyToSystem = true) }
    action("remove", p.cFg) {
        showSorairoConfirmDialog(
            "Remove this wallpaper?",
            "This removes the saved copy from your wallpaper library.",
            "Remove"
        ) {
            removeWallpaper(entry)
            liveDurations.remove(entry.id)
            fillWallpaperSettings()
        }
    }
    action("close", p.cDim) {}
    dialog.setContentView(shell)
    dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)
    dialog.setOnDismissListener { video?.stopPlayback() }
    dialog.show()
    dialog.window?.setLayout(
        min(dp(560), resources.displayMetrics.widthPixels - dp(40)),
        WindowManager.LayoutParams.WRAP_CONTENT
    )
}
