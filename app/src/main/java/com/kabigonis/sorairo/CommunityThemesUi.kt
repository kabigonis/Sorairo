package com.kabigonis.sorairo

import android.graphics.BitmapFactory
import android.graphics.Color
import android.text.InputType
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.io.File

// Community theme browser UI. The layout and filtering follow Omarchy Theme Marketplace
// by tahayvr (https://github.com/tahayvr/omarchy-theme-marketplace-plugin), Apache License 2.0,
// rewritten from QML to Kotlin and adapted for Android. See THIRD_PARTY.md.

private const val PAGE_SIZE = 24

private fun today(): String = java.time.LocalDate.now(java.time.ZoneOffset.UTC).toString()

internal fun MainActivity.fillCommunityThemes() {
    setSettingsWide(true)
    communityShown = PAGE_SIZE
    setScroll.isFillViewport = true
    setScroll.isVerticalScrollBarEnabled = false
    val p = pal
    val wide = resources.displayMetrics.widthPixels >= dp(720)
    setBox.removeAllViews()

    val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    val filters = LinearLayout(this)
    val chips = LinearLayout(this)
    val status = txt(11f, p.cDim).apply { setPadding(0, dp(4), 0, dp(4)) }
    val grid = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    val detail = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    val gridScroll = ScrollView(this).apply { isVerticalScrollBarEnabled = false; addView(grid) }
    val detailScroll = ScrollView(this).apply { isVerticalScrollBarEnabled = false; addView(detail) }
    // Narrow screens have no side pane: a tapped theme takes over from the grid.
    var detailOpen = false
    var matches: List<CatalogTheme> = emptyList()
    val cards = HashMap<String, View>()

    fun cardStroke(view: View, selected: Boolean) {
        view.background = box(Color.TRANSPARENT, if (selected) p.cAccent else Color.TRANSPARENT)
    }

    fun showDetail(t: CatalogTheme?, open: Boolean) {
        cards[communitySelected]?.let { cardStroke(it, false) }
        communitySelected = t?.key.orEmpty()
        cards[communitySelected]?.let { cardStroke(it, true) }
        detailOpen = open && !wide
        if (!wide) {
            gridScroll.visibility = if (detailOpen) View.GONE else View.VISIBLE
            detailScroll.visibility = if (detailOpen) View.VISIBLE else View.GONE
        }
        detail.removeAllViews()
        if (t == null) return
        if (detailOpen) detail.addView(chip("← back to themes", false) { showDetail(t, false) })
        fillThemeDetail(detail, t)
        detailScroll.scrollTo(0, 0)
    }

    fun addPage() {
        val columns = if (wide) {
            ((resources.displayMetrics.widthPixels - dp(420)) / dp(190)).coerceIn(2, 5)
        } else 2
        val installed = CommunityThemes.installedIds(this)
        val date = today()
        matches.subList(grid.childCount * columns, matches.size)
            .take(PAGE_SIZE)
            .chunked(columns)
            .forEach { themes ->
                val row = LinearLayout(this)
                for (i in 0 until columns) {
                    val t = themes.getOrNull(i)
                    val view = if (t == null) View(this) else {
                        communityCard(t, t.id in installed, date).also { card ->
                            cards[t.key] = card
                            cardStroke(card, t.key == communitySelected)
                            card.setOnClickListener { showDetail(t, true) }
                        }
                    }
                    row.addView(view, LinearLayout.LayoutParams(0, -2, 1f))
                }
                grid.addView(row)
            }
        communityShown = grid.childCount * columns
    }

    fun render() {
        val date = today()
        val installed = CommunityThemes.installedIds(this)
        val all = if (communityFilter.installed) {
            CommunityThemes.installedCatalog(this, communityCatalog)
        } else communityCatalog
        fun count(f: CatalogFilter) = queryCatalog(
            if (f.installed) CommunityThemes.installedCatalog(this, communityCatalog) else communityCatalog,
            f, installed, communityCollections, date
        ).size
        fun apply(f: CatalogFilter) {
            communityFilter = f
            render()
        }
        val f = communityFilter

        filters.removeAllViews()
        listOf("All" to "", "Dark" to "dark", "Light" to "light").forEach { (label, mode) ->
            filters.addView(chip("$label ${count(f.copy(mode = mode))}", f.mode == mode) { apply(f.copy(mode = mode)) })
        }
        filters.addView(chip("★ Featured ${count(f.copy(featured = true))}", f.featured) { apply(f.copy(featured = !f.featured)) })
        filters.addView(chip("New ${count(f.copy(onlyNew = true))}", f.onlyNew) { apply(f.copy(onlyNew = !f.onlyNew)) })
        filters.addView(chip("Installed ${count(f.copy(installed = true))}", f.installed) { apply(f.copy(installed = !f.installed)) })
        filters.addView(chip("Video ${count(f.copy(video = true))}", f.video) { apply(f.copy(video = !f.video)) })
        filters.addView(chip("Sort: ${f.sort.label}", false) {
            apply(f.copy(sort = CatalogSort.values()[(f.sort.ordinal + 1) % CatalogSort.values().size]))
        })

        chips.removeAllViews()
        chips.addView(chip("All themes ${count(f.copy(collection = ""))}", f.collection.isEmpty()) { apply(f.copy(collection = "")) })
        communityCollections.forEach { c ->
            chips.addView(chip("${c.title} ${count(f.copy(collection = c.slug))}", f.collection == c.slug) {
                apply(f.copy(collection = c.slug))
            })
        }

        matches = queryCatalog(all, f, installed, communityCollections, date)
        status.text = when {
            communityStatus.isNotEmpty() -> communityStatus
            matches.isEmpty() -> "no themes match"
            else -> ""
        }
        status.visibility = if (status.text.isEmpty()) View.GONE else View.VISIBLE
        grid.removeAllViews()
        cards.clear()
        gridScroll.scrollTo(0, 0)
        addPage()
        showDetail(matches.firstOrNull { it.key == communitySelected } ?: matches.firstOrNull(), detailOpen)
    }

    gridScroll.setOnScrollChangeListener { _, _, y, _, _ ->
        if (communityShown < matches.size && y + gridScroll.height >= grid.height - dp(200)) {
            gridScroll.post { if (communityShown < matches.size) addPage() }
        }
    }

    val search = EditText(this).apply {
        hint = "search by name, author, tag, description, colour or #hex"
        setHintTextColor(p.cDim)
        setTextColor(p.cFg)
        typeface = font
        textSize = 13f
        isSingleLine = true
        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        background = box(Color.TRANSPARENT, p.cDim)
        setPadding(dp(10), dp(7), dp(10), dp(7))
        setText(communityFilter.query)
        addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: android.text.Editable?) {
                communityFilter = communityFilter.copy(query = s?.toString().orEmpty())
                render()
            }
        })
    }

    val header = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
    header.addView(txt(15f, p.cFg, "▣ Theme Marketplace"))
    header.addView(search, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(12); marginEnd = dp(8) })
    header.addView(chip("⤮", false) {
        matches.randomOrNull()?.let { t ->
            while (t.key !in cards && communityShown < matches.size) addPage()
            showDetail(t, true)
            cards[t.key]?.let { card -> gridScroll.post { gridScroll.smoothScrollTo(0, (card.parent as View).top) } }
        }
    })
    header.addView(chip("↻", false) {
        communityStatus = "refreshing..."
        render()
        communityStatus = ""
        loadCommunityCatalog(force = true) { render() }
    })
    header.addView(chip("✕", false) {
        switchSettingsContent {
            fillStyleSettings()
            setScroll.scrollTo(0, 0)
        }
    })

    fun sideways(row: LinearLayout) = android.widget.HorizontalScrollView(this).apply {
        isHorizontalScrollBarEnabled = false
        setPadding(0, dp(6), 0, 0)
        addView(row)
    }
    val body = LinearLayout(this).apply { setPadding(0, dp(6), 0, 0) }
    body.addView(gridScroll, LinearLayout.LayoutParams(0, -1, 1f))
    if (wide) {
        body.addView(detailScroll, LinearLayout.LayoutParams(dp(320), -1).apply { marginStart = dp(12) })
    } else {
        detailScroll.visibility = View.GONE
        body.addView(detailScroll, LinearLayout.LayoutParams(0, -1, 1f))
    }
    root.addView(header)
    root.addView(sideways(filters))
    root.addView(sideways(chips))
    root.addView(status)
    root.addView(body, LinearLayout.LayoutParams(-1, 0, 1f))
    // A fixed height, so the grid and the detail pane scroll on their own.
    setBox.addView(root, LinearLayout.LayoutParams(-1, dp(480)))
    setScroll.post {
        val height = setScroll.height - setBox.paddingTop - setBox.paddingBottom
        if (height > 0) root.layoutParams = root.layoutParams.apply { this.height = height }
        setScroll.scrollTo(0, 0)
    }
    render()
    loadCommunityCatalog { render() }
}

private fun MainActivity.chip(label: String, selected: Boolean, onClick: () -> Unit): TextView =
    txt(12f, if (selected) pal.cAccent else pal.cFg, label).apply {
        setPadding(dp(10), dp(7), dp(10), dp(7))
        background = box(Color.TRANSPARENT, if (selected) pal.cAccent else pal.cDim)
        layoutParams = LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(6) }
        setOnClickListener { onClick() }
    }

/** A preview that stays 16:9 at whatever width its column gets. */
private fun MainActivity.preview(t: CatalogTheme): ImageView =
    object : ImageView(this) {
        override fun onMeasure(widthSpec: Int, heightSpec: Int) {
            val width = MeasureSpec.getSize(widthSpec)
            setMeasuredDimension(width, width * 9 / 16)
        }
    }.apply {
        scaleType = ImageView.ScaleType.CENTER_CROP
        setBackgroundColor((pal.cDim and 0x00FFFFFF) or (0x33 shl 24))
        loadThumb(t, this)
    }

private fun MainActivity.communityCard(t: CatalogTheme, installed: Boolean, today: String): View {
    val p = pal
    val frame = android.widget.FrameLayout(this)
    frame.addView(preview(t), android.widget.FrameLayout.LayoutParams(-1, -2))
    fun badge(label: String, color: Int, side: Int) {
        frame.addView(txt(10f, color, label).apply {
            setPadding(dp(5), dp(2), dp(5), dp(2))
            setBackgroundColor(solidColor())
        }, android.widget.FrameLayout.LayoutParams(-2, -2, side or Gravity.TOP).apply { setMargins(dp(4), dp(4), dp(4), 0) })
    }
    if (t.featured) badge("★ Featured", p.cAccent, Gravity.START)
    else if (isNewTheme(t, today)) badge("New", p.cFg, Gravity.START)
    if (installed) badge("✓ Installed", p.cGreen, Gravity.END)
    return LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(5), dp(5), dp(5), dp(8))
        addView(frame)
        listOf(txt(13f, p.cFg, t.title), txt(10f, p.cDim, t.author.ifEmpty { t.owner })).forEach {
            it.isSingleLine = true
            it.ellipsize = TextUtils.TruncateAt.END
            addView(it)
        }
    }
}

private fun MainActivity.fillThemeDetail(into: LinearLayout, t: CatalogTheme) {
    val p = pal
    val installed = t.id in CommunityThemes.installedIds(this)
    val active = installed && t.title == p.name
    into.addView(preview(t), LinearLayout.LayoutParams(-1, -2))
    into.addView(txt(20f, p.cFg, t.title).apply { setPadding(0, dp(10), 0, 0) })
    into.addView(txt(12f, p.cDim, "By ${t.author.ifEmpty { t.owner }}   ★ ${t.stars}"))
    if (t.description.isNotBlank()) {
        into.addView(txt(12f, p.cFg, t.description).apply { setPadding(0, dp(6), 0, 0) })
    }
    if (t.palette.isNotEmpty()) {
        val swatches = LinearLayout(this)
        t.palette.forEach { hex ->
            swatches.addView(View(this).apply { setBackgroundColor(Color.parseColor(hex)) }, LinearLayout.LayoutParams(0, -1, 1f))
        }
        into.addView(swatches, LinearLayout.LayoutParams(-1, dp(22)).apply { topMargin = dp(10) })
    }

    fun button(label: String, filled: Boolean, onClick: (TextView) -> Unit) {
        val view = txt(13f, if (filled) p.cBg else p.cFg, label).apply {
            gravity = Gravity.CENTER
            setPadding(dp(8), dp(10), dp(8), dp(10))
            background = box(if (filled) p.cAccent else Color.TRANSPARENT, if (filled) p.cAccent else p.cDim)
            setOnClickListener { onClick(this) }
        }
        into.addView(view, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
    }
    button(if (active) "Active" else if (installed) "Apply ${t.title}" else "Install ${t.title}", !active) { view ->
        if (installed) {
            installCommunityTheme(t, view)
        } else {
            showSorairoConfirmDialog(
                "Install theme?",
                "Install and apply ${t.title}? This also downloads its wallpapers on Wi-Fi.",
                "Install"
            ) { installCommunityTheme(t, view) }
        }
    }
    if (installed) {
        button("Uninstall", false) {
            showSorairoConfirmDialog(
                "Uninstall theme?",
                "Remove ${t.title} from your installed community themes?",
                "Uninstall"
            ) { removeCommunityTheme(t) }
        }
    }
    if (t.slug.isNotEmpty()) {
        button("Theme page", false) {
            val url = android.net.Uri.parse("https://themes.omarchy.org/themes/" + android.net.Uri.encode(t.slug))
            runCatching { startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, url)) }
        }
    }

    fun info(label: String, value: String) {
        if (value.isEmpty()) return
        val row = LinearLayout(this).apply { setPadding(0, dp(7), 0, 0) }
        row.addView(txt(11f, p.cDim, label), LinearLayout.LayoutParams(0, -2, 1f))
        row.addView(txt(11f, p.cFg, value))
        into.addView(row)
    }
    info("Style", listOf(t.mode, t.hue).filter { it.isNotEmpty() }.joinToString(" · "))
    if (t.wallpapers > 0) {
        info("Wallpapers", "${t.wallpapers} · ${t.wallpaperBytes / 1_048_576} MB" + if (t.hasVideo) " · video" else "")
    }
    info("Licence", t.license.ifEmpty { "Not stated" })
    info("Listed", t.addedAt.take(10))
}

// Shows the saved list straight away, then refreshes it from themes.omarchy.org when it is stale.
internal fun MainActivity.loadCommunityCatalog(force: Boolean = false, onChange: () -> Unit) {
    if (communityCatalog.isEmpty()) {
        communityStatus = "loading..."
        onChange()
    }
    netPool.execute {
        var have = communityCatalog
        if (have.isEmpty()) {
            have = CommunityThemes.cachedCatalog(this)
            if (have.isNotEmpty()) {
                val saved = CommunityThemes.cachedCollections(this, today())
                ui { communityCatalog = have; communityCollections = saved; communityStatus = ""; onChange() }
            }
        }
        if (force || have.isEmpty() || !CommunityThemes.catalogIsFresh(this)) {
            try {
                val fresh = CommunityThemes.fetchCatalog(this)
                val sets = CommunityThemes.cachedCollections(this, today())
                ui { communityCatalog = fresh; communityCollections = sets; communityStatus = ""; onChange() }
            } catch (e: Exception) {
                ui {
                    communityStatus = if (communityCatalog.isEmpty()) {
                        "couldn't load the list (${e.message})."
                    } else {
                        "couldn't refresh, showing the saved list"
                    }
                    onChange()
                }
            }
        }
    }
}

internal fun MainActivity.loadThumb(t: CatalogTheme, img: ImageView) {
    img.tag = t.key
    themeThumbs.get(t.key)?.let { img.setImageBitmap(it); return }
    netPool.execute {
        val file = CommunityThemes.imageFile(this, t) ?: return@execute
        val bmp = decodeThumb(file) ?: return@execute
        themeThumbs.put(t.key, bmp)
        ui { if (img.tag == t.key) img.setImageBitmap(bmp) }
    }
}

internal fun MainActivity.decodeThumb(file: File): android.graphics.Bitmap? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(file.path, bounds)
    if (bounds.outWidth <= 0) return null
    var sample = 1
    while (bounds.outWidth / (sample * 2) >= 560) sample *= 2
    return BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = sample })
}

internal fun MainActivity.installCommunityTheme(t: CatalogTheme, state: TextView) {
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
                onThemeApplied(index, communityInstalled = true)
                fillCommunityThemes()
                showOverlay()
                sorairoToast(this, "applied ${palette.name}", Toast.LENGTH_SHORT)
            }.onFailure { e ->
                state.text = "failed, tap to retry"
                sorairoToast(this, "couldn't install ${t.title}: ${e.message}", Toast.LENGTH_LONG)
            }
        }
    }
}

internal fun MainActivity.removeCommunityTheme(t: CatalogTheme) {
    val activeIndex = prefs.getInt("theme", 0).coerceIn(0, pals.size - 1)
    val activeName = pals[activeIndex].name
    CommunityThemes.remove(this, t.id)
    invalidatePals()
    val newIndex = when {
        activeIndex < builtInCount -> activeIndex
        activeName == t.title -> 0
        else -> pals.indexOfLast { it.name == activeName }.takeIf { it >= builtInCount } ?: 0
    }
    val activeChanged = pals.getOrNull(newIndex)?.name != activeName
    prefs.edit().putInt("theme", newIndex).apply()
    if (activeChanged) rebuild(false)
    fillCommunityThemes()
    showOverlay()
    sorairoToast(this, "removed ${t.title}", Toast.LENGTH_SHORT)
}
