package com.kabigonis.sorairo

import android.graphics.Bitmap
import android.view.Gravity
import android.view.View
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import com.kabigonis.sorairo.MainActivity.WallpaperEntry
import com.kabigonis.sorairo.palette.PaletteException
import com.kabigonis.sorairo.palette.PixelSampler
import java.io.File

// Theme match tab: makes a theme from a custom wallpaper's colors with the palette engine (palette/PaletteEngine.kt,
// a port of Aether) and the adapter that writes colors.toml (palette/PaletteTheme.kt).
// Only wallpapers the user added (device or online) are offered; built-in theme wallpapers never are.

/** Wallpapers the user added themselves, as opposed to ones downloaded for a built-in theme. */
internal fun MainActivity.isCustomWallpaper(entry: WallpaperEntry): Boolean =
    entry.mediaType == "image" &&
        (entry.source.equals("device", true) || entry.source.equals("wallhaven", true))

/** True when [index] in the theme list is one of the generated themes (they come last). */
internal fun MainActivity.isGeneratedThemeIndex(index: Int): Boolean {
    val count = GeneratedThemes.count(this)
    return count > 0 && index >= pals.size - count
}

/** The library wallpaper a generated theme was made from, if the theme at [index] is one and it still exists. */
internal fun MainActivity.generatedWallpaperFor(index: Int): WallpaperEntry? {
    val all = GeneratedThemes.loadAll(this)
    val start = pals.size - all.size
    if (all.isEmpty() || index < start) return null
    val wallpaperId = all.getOrNull(index - start)?.wallpaperId ?: return null
    return readWallpaperIndex().firstOrNull { it.id == wallpaperId }
}

private fun MainActivity.matchKey(entry: WallpaperEntry): String =
    entry.id + "|" + ThemeMatchState.mode.key + "|" + matchLight

/**
 * The wallpaper's pixels, sampled the way Aether does (see PixelSampler): scaled to 400 px on the long side,
 * then stepped down to about 50,000 pixels, transparent ones skipped. Decoding is capped (inSampleSize and a
 * 40 megapixel limit in decodeWallhavenImage), so even a 4000 px wallpaper is never decoded at full size.
 * Slow: call it off the main thread.
 */
private fun MainActivity.sampleWallpaper(entry: WallpaperEntry): IntArray {
    val decoded = decodeWallhavenImage(File(wallpaperDir(), entry.file), PixelSampler.IMAGE_SCALE_SIZE * 2)
    val (width, height) = PixelSampler.scaledSize(decoded.width, decoded.height)
    val scaled = if (decoded.width == width && decoded.height == height) {
        decoded
    } else {
        Bitmap.createScaledBitmap(decoded, width, height, true)
    }
    val pixels = IntArray(width * height)
    scaled.getPixels(pixels, 0, width, 0, 0, width, height)
    if (scaled !== decoded) scaled.recycle()
    decoded.recycle()
    return PixelSampler.sample(pixels, width, height)
}

private val sampleLock = Any()

/** The wallpaper's sampled pixels, decoded at most once even when two background jobs (mode preview, suggestions) ask together. */
internal fun MainActivity.samplesFor(entry: WallpaperEntry): IntArray = synchronized(sampleLock) {
    ThemeMatchState.cachedSamples(entry.id)
        ?: sampleWallpaper(entry).also { ThemeMatchState.cacheSamples(entry.id, it) }
}

/**
 * Samples the wallpaper (once per wallpaper) and runs the engine, both on a background thread, then stores
 * the result in the tab's state and redraws. The UI thread only ever draws.
 */
internal fun MainActivity.startThemeMatch(entry: WallpaperEntry, key: String) {
    matchBusy = true
    val mode = ThemeMatchState.mode
    val light = matchLight
    netPool.execute {
        val outcome = runCatching {
            MatchGenerator.generate(samplesFor(entry), mode, light)
        }
        ui {
            matchBusy = false
            matchResultKey = key
            ThemeMatchState.result = outcome.getOrNull()
            ThemeMatchState.error = outcome.exceptionOrNull()?.let {
                if (it is PaletteException) "this wallpaper doesn't have enough different colors for a theme"
                else "couldn't read this wallpaper"
            }
            if (wallpaperPageOpen && wallpaperTab == "match") fillWallpaperSettings()
        }
    }
}

internal fun MainActivity.buildThemeMatchSection(): View {
    val p = pal
    val section = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(0, dp(4), 0, dp(12))
    }
    val custom = readWallpaperIndex().filter { isCustomWallpaper(it) }
    if (custom.isEmpty()) {
        section.addView(txt(12f, p.cDim,
            "no custom wallpapers yet. add one from your device (+ add from device) or download one in the online tab, then come back.").apply {
            setPadding(dp(2), dp(10), 0, dp(14))
        })
        addSavedMatches(section)
        return section
    }
    if (custom.none { it.id == matchWallpaperId }) {
        val currentId = prefs.getString("wall_current_id", null)
        matchWallpaperId = (custom.firstOrNull { it.id == currentId } ?: custom.first()).id
    }
    val entry = custom.first { it.id == matchWallpaperId }

    section.addView(txt(10f, p.cDim, "make a theme from a wallpaper's colors").apply {
        setPadding(dp(2), 0, 0, dp(2))
    })

    // Wallpaper picker.
    val strip = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        setPadding(0, dp(4), 0, dp(6))
    }
    custom.forEach { item ->
        val thumb = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            background = box(p.cBg, if (item.id == entry.id) p.cAccent else p.cDim)
            setPadding(dp(2), dp(2), dp(2), dp(2))
            setOnClickListener {
                if (item.id != matchWallpaperId) {
                    matchWallpaperId = item.id
                    fillWallpaperSettings()
                }
            }
        }
        loadWallpaperThumbnail(item, thumb, dp(160))
        strip.addView(thumb, LinearLayout.LayoutParams(dp(72), dp(46)).apply { rightMargin = dp(6) })
    }
    section.addView(HorizontalScrollView(this).apply {
        isHorizontalScrollBarEnabled = false
        addView(strip)
    })

    // Mode (23, grouped) and dark/light.
    fun chip(label: String, active: Boolean, action: () -> Unit): TextView =
        txt(11f, if (active) p.cAccent else p.cDim, if (active) "[ $label ]" else label).apply {
            setPadding(dp(5), dp(8), dp(7), dp(8))
            setOnClickListener { action() }
        }
    ThemeMatchModes.groups.forEach { group ->
        section.addView(txt(9f, p.cDim, group.title).apply { setPadding(dp(2), dp(6), 0, 0) })
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        group.modes.forEach { mode ->
            row.addView(chip(mode.key, ThemeMatchState.mode == mode) {
                ThemeMatchState.mode = mode
                fillWallpaperSettings()
            })
        }
        section.addView(HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            addView(row)
        })
    }
    section.addView(txt(12f, p.cFg, SuggestionsText.HINT).apply { setPadding(dp(2), dp(6), 0, dp(4)) })
    val modeRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
    modeRow.addView(chip("dark", !matchLight) { matchLight = false; fillWallpaperSettings() })
    modeRow.addView(chip("light", matchLight) { matchLight = true; fillWallpaperSettings() })
    section.addView(modeRow)

    // Generate (or reuse) the result for this wallpaper, mode and dark/light.
    val key = matchKey(entry)
    if (key != matchResultKey && !matchBusy) startThemeMatch(entry, key)
    val result = ThemeMatchState.result.takeIf { key == matchResultKey }
    if (result == null) {
        val message = if (matchBusy || key != matchResultKey) "reading colors..."
        else ThemeMatchState.error ?: "couldn't read this wallpaper"
        section.addView(txt(11f, p.cDim, message).apply { setPadding(dp(2), dp(12), 0, dp(12)) })
        addSuggestionsAndSaved(section, entry)
        return section
    }
    val preview = OmarchyThemes.fromColorsToml("preview", result.toml)
    if (preview == null) {
        section.addView(txt(11f, p.cDim, "couldn't build a theme from this wallpaper").apply {
            setPadding(dp(2), dp(12), 0, dp(12))
        })
        addSuggestionsAndSaved(section, entry)
        return section
    }

    // Preview: the 16 colors, each with how well it reads on the background.
    val backgroundColor = Contrast.parse(preview.bg)
    fun swatchRow(items: List<Pair<String, String>>): LinearLayout {
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        items.forEach { (label, hex) ->
            val color = Contrast.parse(hex)
            val onColor = Contrast.readable(0xFF000000.toInt(), color, 0xFFFFFFFF.toInt())
            val badge = if (label == "bg") "" else ThemeMatch.badge(Contrast.ratio(color, backgroundColor))
            val cell = txt(8f, onColor, label + "\n" + badge).apply {
                gravity = Gravity.CENTER
                background = if (label == "bg") box(color, p.cDim) else null
                if (label != "bg") setBackgroundColor(color)
            }
            row.addView(cell, LinearLayout.LayoutParams(0, dp(46), 1f).apply {
                setMargins(dp(1), dp(1), dp(1), dp(1))
            })
        }
        return row
    }
    val ansi = preview.ansiColors
    section.addView(swatchRow(listOf(
        "bg" to ansi[0], "red" to ansi[1], "grn" to ansi[2], "yel" to ansi[3],
        "blu" to ansi[4], "mag" to ansi[5], "cyn" to ansi[6], "fg" to ansi[7]
    )).apply { setPadding(0, dp(8), 0, 0) })
    section.addView(swatchRow(listOf(
        "dim" to ansi[8], "red+" to ansi[9], "grn+" to ansi[10], "yel+" to ansi[11],
        "blu+" to ansi[12], "mag+" to ansi[13], "cyn+" to ansi[14], "acc" to preview.accent
    )))

    val styleNote = "mode " + result.mode.key
    section.addView(txt(10f, p.cDim, styleNote).apply { setPadding(dp(2), dp(8), 0, dp(4)) })

    // Actions.
    val actions = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
    }
    actions.addView(txt(12f, p.cAccent, "[ apply theme ]").apply {
        setPadding(dp(4), dp(10), dp(10), dp(10))
        setOnClickListener { applyMatchedTheme(entry, result) }
    })
    actions.addView(txt(11f, p.cDim, "[ reset ]").apply {
        setPadding(dp(4), dp(10), dp(10), dp(10))
        setOnClickListener {
            ThemeMatchState.mode = ThemeMatchModes.DEFAULT
            matchLight = false
            fillWallpaperSettings()
        }
    })
    if (matchPreviousTheme >= 0 && isGeneratedThemeIndex(prefs.getInt("theme", 0))) {
        actions.addView(txt(11f, p.cBlue, "[ revert ]").apply {
            setPadding(dp(4), dp(10), dp(10), dp(10))
            setOnClickListener { revertMatchedTheme() }
        })
    }
    section.addView(actions)
    addSuggestionsAndSaved(section, entry)
    return section
}

/**
 * Under the main feature (the generated theme, its preview and its apply button): the suggested existing themes
 * (ThemeSuggestionsUi.kt), then the saved matches. Suggestions are a second option, so they come after, not before.
 */
private fun MainActivity.addSuggestionsAndSaved(section: LinearLayout, entry: WallpaperEntry) {
    section.addView(buildSuggestionsSection(entry))
    addSavedMatches(section)
}

/** The themes made so far, to use again or remove. */
private fun MainActivity.addSavedMatches(section: LinearLayout) {
    val p = pal
    val saved = GeneratedThemes.loadAll(this)
    if (saved.isEmpty()) return
    section.addView(txt(10f, p.cDim, "saved matches").apply { setPadding(dp(2), dp(14), 0, dp(4)) })
    val start = pals.size - saved.size
    val active = prefs.getInt("theme", 0)
    saved.forEachIndexed { position, item ->
        val index = start + position
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(2), dp(2), dp(2), dp(2))
        }
        row.addView(View(this).apply { setBackgroundColor(Contrast.parse(item.palette.bg)) },
            LinearLayout.LayoutParams(dp(10), dp(24)))
        row.addView(View(this).apply { setBackgroundColor(Contrast.parse(item.palette.accent)) },
            LinearLayout.LayoutParams(dp(10), dp(24)).apply { rightMargin = dp(8) })
        row.addView(txt(11f, if (index == active) p.cAccent else p.cFg,
            (if (index == active) "● " else "") + item.palette.name).apply {
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
        }, LinearLayout.LayoutParams(0, -2, 1f))
        row.addView(txt(11f, p.cAccent, "[ use ]").apply {
            setPadding(dp(8), dp(8), dp(4), dp(8))
            setOnClickListener { useGeneratedTheme(index) }
        })
        row.addView(txt(11f, p.cDim, "[ remove ]").apply {
            setPadding(dp(4), dp(8), dp(2), dp(8))
            setOnClickListener { removeGeneratedTheme(item) }
        })
        section.addView(row)
    }
}

/** Rebuilds the UI for the new theme and comes back to this tab, the way opening the wallpaper page does. */
internal fun MainActivity.reopenMatchTab() {
    showSettings()
    wallpaperPageOpen = true
    wallpaperTab = "match"
    fillWallpaperSettings()
}

internal fun MainActivity.applyMatchedTheme(entry: WallpaperEntry, result: MatchResult) {
    val id = GeneratedThemes.idFor(entry.id, result.mode, result.light)
    val label = entry.credit?.takeIf { it.isNotBlank() }?.take(18) ?: entry.id.take(6)
    val title = "Match · " + label + " · " + result.mode.key + (if (result.light) " · light" else "")
    val before = prefs.getInt("theme", 0)
    val wasGenerated = isGeneratedThemeIndex(before)
    if (!GeneratedThemes.save(this, id, title, entry.id, result.toml)) {
        sorairoToast(this, "couldn't save the theme", Toast.LENGTH_LONG)
        return
    }
    invalidatePals()
    val all = GeneratedThemes.loadAll(this)
    val position = all.indexOfFirst { it.id == id }
    if (position < 0) {
        sorairoToast(this, "couldn't load the new theme", Toast.LENGTH_LONG)
        return
    }
    val index = pals.size - all.size + position
    // Remember where to go back to, unless we were already on a generated theme.
    if (!wasGenerated) matchPreviousTheme = before
    prefs.edit().putInt("theme", index).apply()
    rebuild(false)
    onThemeApplied(index)
    reopenMatchTab()
    sorairoToast(this, "applied $title", Toast.LENGTH_SHORT)
}

internal fun MainActivity.useGeneratedTheme(index: Int) {
    val before = prefs.getInt("theme", 0)
    if (!isGeneratedThemeIndex(before)) matchPreviousTheme = before
    prefs.edit().putInt("theme", index).apply()
    rebuild(false)
    onThemeApplied(index)
    reopenMatchTab()
}

internal fun MainActivity.revertMatchedTheme() {
    if (matchPreviousTheme < 0) return
    val index = matchPreviousTheme.coerceIn(0, pals.size - 1)
    matchPreviousTheme = -1
    prefs.edit().putInt("theme", index).apply()
    rebuild(false)
    onThemeApplied(index)
    reopenMatchTab()
}

internal fun MainActivity.removeGeneratedTheme(entry: GeneratedThemes.Entry) {
    val activeIndex = prefs.getInt("theme", 0).coerceIn(0, pals.size - 1)
    val activeName = pals[activeIndex].name
    GeneratedThemes.remove(this, entry.id)
    invalidatePals()
    val newIndex = when {
        activeIndex < builtInCount -> activeIndex
        activeName == entry.palette.name -> matchPreviousTheme.takeIf { it >= 0 && it < pals.size } ?: 0
        else -> pals.indexOfLast { it.name == activeName }.coerceAtLeast(0)
    }
    val changed = pals.getOrNull(newIndex)?.name != activeName
    prefs.edit().putInt("theme", newIndex).apply()
    if (changed) {
        matchPreviousTheme = -1
        rebuild(false)
        onThemeApplied(newIndex)
        reopenMatchTab()
    } else {
        fillWallpaperSettings()
    }
    sorairoToast(this, "removed ${entry.palette.name}", Toast.LENGTH_SHORT)
}
