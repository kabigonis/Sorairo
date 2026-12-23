package com.kabigonis.sorairo

import android.os.SystemClock
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import com.kabigonis.sorairo.MainActivity.WallpaperEntry
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

// "Suggested themes" in the match tab (Phase 2c, part 2): the 3 themes closest to the wallpaper's NORMAL-mode colors,
// from built-in, installed and cached community themes, each with one button. Ranking and the palette scan are
// Part 1 (ThemeSuggestions.kt, PaletteCache.kt, PaletteScan.kt); the words are in ThemeSuggestionsText.kt.

/** In-memory state of the section. The cards are redrawn in place (no page rebuild), so scrolling doesn't jump. */
internal object ThemeSuggestionsState {
    @Volatile var scanner: PaletteScanner? = null
    @Volatile var progress: ScanProgress? = null
    @Volatile var catalogLoading = false
    @Volatile var catalogFailed = false

    /** The wallpaper + light/dark the target belongs to, and the target itself: the 16 ANSI colors of the NORMAL-mode result. */
    @Volatile var targetKey: String? = null
    @Volatile var target: List<Int>? = null
    @Volatile var targetBusyKey: String? = null
    @Volatile var targetFailedKey: String? = null

    @Volatile var ranked: List<Suggestion> = emptyList()

    /** 3 when the section is wide enough for the cards to sit side by side, else 1. Kept between rebuilds. */
    @Volatile var columns = 1
    @Volatile var lastRerankAt = 0L
    val rerankSeq = AtomicInteger()

    /** The card list currently on screen; null or detached when the tab isn't showing. */
    @Volatile var container: LinearLayout? = null

    private val colorMemo = ConcurrentHashMap<String, ThemeColors>()

    /** Parsed colors of a cached community theme, remembered in memory so a re-rank doesn't re-read hundreds of files. */
    fun colorsFor(cache: PaletteCache, theme: CatalogTheme): ThemeColors? {
        colorMemo[theme.key]?.let { return it }
        val palette = cache.palette(theme) ?: return null
        val colors = ThemeColors(theme.title, palette.ansiColors.map { Contrast.parse(it) })
        colorMemo[theme.key] = colors
        return colors
    }
}

private fun MainActivity.suggestionsTabOpen(): Boolean = wallpaperPageOpen && wallpaperTab == "match" && !isDestroyed

internal fun MainActivity.buildSuggestionsSection(entry: WallpaperEntry): View {
    val box = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(0, dp(8), 0, dp(10))
    }
    ThemeSuggestionsState.container = box
    // Arrange the cards by the width this section actually gets (the panel can be narrower than the screen).
    box.addOnLayoutChangeListener { v, left, _, right, _, oldLeft, _, oldRight, _ ->
        if (right - left != oldRight - oldLeft) {
            val wanted = SuggestionsLayout.columns(
                (right - left) / resources.displayMetrics.density, ThemeSuggestionsState.columns
            )
            if (wanted != ThemeSuggestionsState.columns) {
                ThemeSuggestionsState.columns = wanted
                v.post { refreshSuggestions() }
            }
        }
    }
    ensureSuggestionTarget(entry)
    ensureSuggestionScan()
    fillSuggestions(box)
    return box
}

/** Redraws just the suggestions (not the whole page). */
private fun MainActivity.refreshSuggestions() {
    val box = ThemeSuggestionsState.container ?: return
    if (!box.isAttachedToWindow) return
    fillSuggestions(box)
}

// ------------------------------------------------------------------------------------------------ the target

/**
 * The colors every theme is compared with: the NORMAL-mode palette of this wallpaper in the current light/dark. It
 * doesn't depend on the mode picker, so switching modes never changes the cards. Computed once per wallpaper + light/dark,
 * in the background, from the same cached pixels the mode preview uses.
 */
private fun MainActivity.ensureSuggestionTarget(entry: WallpaperEntry) {
    val s = ThemeSuggestionsState
    val key = entry.id + "|" + matchLight
    if (s.targetKey == key || s.targetBusyKey == key) return
    s.targetBusyKey = key
    val light = matchLight
    netPool.execute {
        val colors = runCatching { SuggestionTarget.fromPixels(samplesFor(entry), light) }.getOrNull()
        ui {
            s.targetBusyKey = null
            if (colors != null) {
                s.target = colors
                s.targetKey = key
                s.targetFailedKey = null
                requestRerank()
            } else {
                s.target = null
                s.targetKey = null
                s.targetFailedKey = key
                s.ranked = emptyList()
            }
            refreshSuggestions()
        }
    }
}

// ------------------------------------------------------------------------------------------------ the scan

private fun MainActivity.ensureSuggestionScan() {
    val s = ThemeSuggestionsState
    if (s.catalogLoading) return
    if (s.scanner?.progress?.state == ScanState.RUNNING) return
    if (!SuggestionsText.shouldStartScan(s.progress)) return
    startSuggestionScan()
}

/** Loads the catalog (cached copy first, else the network), then runs the scan. Resumes from whatever is cached. */
private fun MainActivity.startSuggestionScan() {
    val s = ThemeSuggestionsState
    s.catalogLoading = true
    s.catalogFailed = false
    netPool.execute {
        var catalog = communityCatalog
        if (catalog.isEmpty()) catalog = CommunityThemes.cachedCatalog(this)
        if (catalog.isEmpty()) catalog = runCatching { CommunityThemes.fetchCatalog(this) }.getOrDefault(emptyList())
        ui {
            s.catalogLoading = false
            if (catalog.isEmpty()) {
                s.catalogFailed = true
                refreshSuggestions()
                return@ui
            }
            if (communityCatalog.isEmpty()) communityCatalog = catalog
            val cache = PaletteCache.forContext(this)
            cache.prune(catalog)
            val scanner = PaletteScanner(cache, PaletteFetcher { CommunityThemes.fetchPaletteText(it) }, catalog)
            s.scanner = scanner
            requestRerank() // whatever is already cached can be suggested right away
            scanner.start { p -> ui { onSuggestionScanProgress(p) } }
        }
    }
}

private fun MainActivity.onSuggestionScanProgress(p: ScanProgress) {
    val s = ThemeSuggestionsState
    s.progress = p
    if (!suggestionsTabOpen()) {
        // The tab was closed: stop, so nothing keeps downloading in the background. It resumes next time.
        s.scanner?.cancel()
        return
    }
    val now = SystemClock.uptimeMillis()
    if (p.state != ScanState.RUNNING || now - s.lastRerankAt >= 800L) {
        s.lastRerankAt = now
        requestRerank()
    }
    refreshSuggestions()
}

// ------------------------------------------------------------------------------------------------ ranking

/**
 * Ranks built-in, installed and cached community themes against the target, in the background. The inputs that live on
 * the UI thread (the theme list, the catalog) are copied here first; the file reading and ranking happen off it.
 */
private fun MainActivity.requestRerank() {
    val s = ThemeSuggestionsState
    val target = s.target ?: return
    val generatedStart = (pals.size - GeneratedThemes.count(this)).coerceAtLeast(builtInCount)
    val builtIn = (0 until builtInCount.coerceAtMost(pals.size)).map { ListedTheme(it, ThemeColors(pals[it].name, pals[it].cAnsi)) }
    val catalog = communityCatalog
    val installedEntries = CommunityThemes.installedCatalog(this, catalog)
    val installed = (builtInCount until generatedStart).map { i ->
        val name = pals[i].name
        InstalledTheme(i, installedEntries.firstOrNull { it.title == name }, ThemeColors(name, pals[i].cAnsi))
    }
    val cache = PaletteCache.forContext(this)
    val seq = s.rerankSeq.incrementAndGet()
    netPool.execute {
        val cached = catalog.mapNotNull { t -> s.colorsFor(cache, t)?.let { t to it } }
        val ranked = ThemeRanking.rank(target, SuggestionCandidates.build(builtIn, installed, cached))
        ui {
            if (seq == s.rerankSeq.get()) {
                s.ranked = ranked
                refreshSuggestions()
            }
        }
    }
}

// ------------------------------------------------------------------------------------------------ drawing

private fun MainActivity.fillSuggestions(box: LinearLayout) {
    val s = ThemeSuggestionsState
    val p = pal
    box.removeAllViews()
    box.addView(txt(14f, p.cBlue, SuggestionsText.TITLE))
    box.addView(txt(12f, p.cFg, SuggestionsText.EXPLAIN).apply { setPadding(0, dp(2), 0, dp(4)) })

    val status = SuggestionsText.status(s.progress, s.catalogFailed)
    if (status.isNotEmpty()) box.addView(txt(12f, p.cFg, status).apply { setPadding(0, dp(2), 0, dp(2)) })
    if (SuggestionsText.canRetry(s.progress) || s.catalogFailed) {
        box.addView(txt(13f, p.cAccent, "[ scan again ]").apply {
            setPadding(0, dp(6), dp(10), dp(6))
            setOnClickListener {
                s.progress = null
                s.catalogFailed = false
                ensureSuggestionScan()
                refreshSuggestions()
            }
        })
    }

    val ranked = s.ranked
    when {
        s.target == null && s.targetFailedKey != null ->
            box.addView(txt(12f, p.cFg, "this wallpaper's colors couldn't be read, so there is nothing to compare."))
        s.target == null ->
            box.addView(txt(12f, p.cFg, "reading this wallpaper's colors..."))
        ranked.isEmpty() ->
            box.addView(txt(12f, p.cFg, "no themes to compare yet."))
        else -> {
            val wide = s.columns >= 3
            val row = LinearLayout(this).apply {
                orientation = if (wide) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
                if (wide) weightSum = 3f
            }
            ranked.forEachIndexed { i, suggestion ->
                val last = i == ranked.size - 1
                val lp = if (wide) {
                    LinearLayout.LayoutParams(0, -2, 1f).apply { if (!last) rightMargin = dp(8) }
                } else {
                    LinearLayout.LayoutParams(-1, -2).apply { if (!last) bottomMargin = dp(6) }
                }
                row.addView(suggestionCard(suggestion, stacked = !wide), lp)
            }
            box.addView(row)
        }
    }
}

/**
 * One card. [stacked] (cards one under another, each with plenty of width): two rows, name | source | distance, then the
 * swatches and the button. Side by side (narrower cells): three rows, so nothing is squeezed.
 */
private fun MainActivity.suggestionCard(suggestion: Suggestion, stacked: Boolean): View {
    val p = pal
    val c = suggestion.candidate
    val active = c.themeIndex != null && c.themeIndex == prefs.getInt("theme", 0)
    val card = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        background = box(p.cBg, p.cDim)
        setPadding(dp(10), dp(6), dp(10), dp(6))
    }
    fun row() = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
    }
    val name = txt(14f, p.cFg, c.name).apply {
        isSingleLine = true
        ellipsize = android.text.TextUtils.TruncateAt.END
    }
    val distance = txt(13f, p.cFg, SuggestionsText.distance(suggestion.distance))
    val source = txt(12f, p.cFg, SuggestionsText.sourceLabel(c, active))
    val strip = row()
    c.colors.take(8).forEach { color ->
        strip.addView(View(this).apply { setBackgroundColor(color) }, LinearLayout.LayoutParams(0, -1, 1f).apply {
            setMargins(dp(1), 0, dp(1), 0)
        })
    }
    val label = SuggestionsText.buttonLabel(c, active)
    val button = if (label != null) suggestionButton(c, label) else null

    if (stacked) {
        val top = row()
        top.addView(name, LinearLayout.LayoutParams(0, -2, 1f))
        top.addView(source.apply { setPadding(dp(8), 0, dp(8), 0) })
        top.addView(distance)
        card.addView(top)
        val bottom = row()
        bottom.addView(strip, LinearLayout.LayoutParams(0, dp(20), 1f))
        if (button != null) bottom.addView(button)
        card.addView(bottom)
    } else {
        val top = row()
        top.addView(name, LinearLayout.LayoutParams(0, -2, 1f))
        top.addView(distance.apply { setPadding(dp(8), 0, 0, 0) })
        card.addView(top)
        card.addView(strip, LinearLayout.LayoutParams(-1, dp(18)).apply { setMargins(0, dp(6), 0, dp(2)) })
        val bottom = row()
        bottom.addView(source, LinearLayout.LayoutParams(0, -2, 1f))
        if (button != null) bottom.addView(button)
        card.addView(bottom)
    }
    return card
}

/** The one button of a card: apply (one tap) or install & apply (asks first). */
private fun MainActivity.suggestionButton(c: SuggestionCandidate, label: String): TextView {
    val button = txt(14f, pal.cAccent, "[ $label ]")
    button.minimumHeight = dp(44)
    button.gravity = Gravity.CENTER_VERTICAL or Gravity.END
    button.setPadding(dp(12), dp(8), 0, dp(8))
    button.setOnClickListener {
        val theme = c.catalog
        when {
            c.source != SuggestionSource.COMMUNITY && c.themeIndex != null -> applySuggestedTheme(c.themeIndex)
            theme != null -> showSorairoConfirmDialog(
                "Install theme?", SuggestionsText.installConfirm(theme.title), "Install"
            ) { installSuggestedTheme(theme, button) }
        }
    }
    return button
}

// ------------------------------------------------------------------------------------------------ actions

/**
 * What happens after a suggested theme is selected: the same as onThemeApplied (ThemeWallpapers.kt), EXCEPT that the
 * wallpaper is never swapped, because the suggestion was made from the wallpaper the person has chosen.
 * onThemeApplied has two effects, both about wallpapers: it applies one (generated, remembered or last-picked), and it
 * starts downloading the theme's own wallpapers into the library. Only the applying is dropped here; the download stays,
 * called with firstImmediately = false, which in beginThemeWallpaperDownloads guards every apply. Like onThemeApplied it
 * does nothing at all when "wallpaper follows theme" is off.
 */
internal fun MainActivity.afterSuggestionApplied(index: Int) {
    if (!prefs.getBoolean("wallpaper_follows_theme", true)) return
    val source = themeWallpaperSourceFor(index) ?: return
    beginThemeWallpaperDownloads(source, firstImmediately = false)
}

/** Built-in or installed theme: one tap, and the wallpaper stays. Selecting a theme again changes nothing and creates nothing. */
internal fun MainActivity.applySuggestedTheme(index: Int) {
    prefs.edit().putInt("theme", index).apply()
    rebuild(false)
    afterSuggestionApplied(index)
    reopenMatchTab()
}

/**
 * Community theme that isn't installed: install, then apply. The same steps as installCommunityTheme (CommunityThemesUi.kt),
 * written here because that function finishes by redrawing the community-themes page, which would pull the person off
 * the match tab (decision: keep this wrapper, don't hook installCommunityTheme). The wallpaper is not swapped here either
 * (see afterSuggestionApplied); the theme's wallpapers are still downloaded in the background, as the confirm says.
 * Installing again is harmless: CommunityThemes.install returns the existing copy.
 */
internal fun MainActivity.installSuggestedTheme(t: CatalogTheme, state: TextView) {
    if (!communityBusy.add(t.key)) return
    state.text = "downloading..."
    netPool.execute {
        val result = runCatching { CommunityThemes.install(this, t) }
        ui {
            communityBusy.remove(t.key)
            result.onSuccess { palette ->
                invalidatePals()
                val index = pals.indexOfLast { it.name == palette.name }.coerceAtLeast(0)
                prefs.edit().putInt("theme", index).apply()
                rebuild(false)
                afterSuggestionApplied(index)
                reopenMatchTab()
                sorairoToast(this, "applied ${palette.name}", Toast.LENGTH_SHORT)
            }.onFailure { e ->
                state.text = "failed, tap to retry"
                sorairoToast(this, "couldn't install ${t.title}: ${e.message}", Toast.LENGTH_LONG)
            }
        }
    }
}
