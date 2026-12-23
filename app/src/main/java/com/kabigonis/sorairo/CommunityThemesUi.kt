package com.kabigonis.sorairo

import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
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

private fun today(): String = java.time.LocalDate.now(java.time.ZoneOffset.UTC).toString()

internal fun MainActivity.fillCommunityThemes() {
    setSettingsWide(true)
    setScroll.isFillViewport = true
    setScroll.isVerticalScrollBarEnabled = false
    val p = pal
    val wide = resources.displayMetrics.widthPixels >= dp(720)
    setBox.removeAllViews()

    val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    val filters = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
    val chips = LinearLayout(this)
    val status = txt(11f, p.cDim).apply { setPadding(0, dp(4), 0, dp(4)) }
    val empty = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER_HORIZONTAL
        setPadding(0, dp(40), 0, 0)
    }
    // A GridView only keeps the cards on screen and reuses them while scrolling.
    val grid = android.widget.GridView(this).apply {
        numColumns = if (wide) ((resources.displayMetrics.widthPixels - dp(420)) / dp(190)).coerceIn(2, 5) else 2
        stretchMode = android.widget.GridView.STRETCH_COLUMN_WIDTH
        selector = android.graphics.drawable.ColorDrawable(Color.TRANSPARENT)
        isVerticalScrollBarEnabled = false
    }
    val gridArea = android.widget.FrameLayout(this).apply { addView(grid); addView(empty) }
    val detail = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    val detailScroll = ScrollView(this).apply { isVerticalScrollBarEnabled = false; addView(detail) }
    // Narrow screens have no side pane: a tapped theme takes over from the grid.
    var detailOpen = false
    var matches: List<CatalogTheme> = emptyList()
    var installedNow: Set<String> = emptySet()
    var date = today()
    var firstDraw = true

    // Same 180 ms colour ease as the window focus border.
    fun easeStroke(view: View, color: Int) {
        val shape = view.background as? GradientDrawable ?: return
        val from = view.tag as? Int ?: Color.TRANSPARENT
        view.tag = color
        if (from == color) return
        android.animation.ValueAnimator.ofObject(android.animation.ArgbEvaluator(), from, color).apply {
            duration = 180L
            addUpdateListener { if (view.tag == color) shape.setStroke(dp(2), it.animatedValue as Int) }
        }.start()
    }

    fun cardStroke(view: View, selected: Boolean) {
        if (view.background == null) view.background = GradientDrawable().apply { setStroke(dp(2), Color.TRANSPARENT) }
        easeStroke(view, if (selected) p.cAccent else Color.TRANSPARENT)
    }

    fun showDetail(t: CatalogTheme?, open: Boolean) {
        val changed = t?.key.orEmpty() != communitySelected || detail.childCount == 0 || open != detailOpen
        communitySelected = t?.key.orEmpty()
        for (i in 0 until grid.childCount) {
            val card = grid.getChildAt(i) as ThemeCard
            cardStroke(card, card.key == communitySelected)
        }
        detailOpen = open && !wide
        if (!wide) {
            gridArea.visibility = if (detailOpen) View.GONE else View.VISIBLE
            detailScroll.visibility = if (detailOpen) View.VISIBLE else View.GONE
        }
        detail.removeAllViews()
        if (t == null) return
        if (detailOpen) detail.addView(chip("← back to themes", false) { showDetail(t, false) })
        fillThemeDetail(detail, t)
        if (changed) {
            detailScroll.scrollTo(0, 0)
            detail.alpha = 0f
            detail.translationY = dp(8).toFloat()
            detail.animate().alpha(1f).translationY(0f).setDuration(170L)
                .setInterpolator(android.view.animation.DecelerateInterpolator(1.6f)).start()
        }
    }

    val adapter = object : android.widget.BaseAdapter() {
        override fun getCount() = matches.size
        override fun getItem(position: Int) = matches[position]
        override fun getItemId(position: Int) = position.toLong()
        override fun getView(position: Int, old: View?, parent: android.view.ViewGroup): View {
            val card = old as? ThemeCard ?: ThemeCard(this@fillCommunityThemes)
            val t = matches[position]
            card.show(t, t.id in installedNow, date)
            // A reused card takes its border at once; only taps ease it.
            val color = if (t.key == communitySelected) p.cAccent else Color.TRANSPARENT
            (card.background as GradientDrawable).setStroke(dp(2), color)
            card.tag = color
            return card
        }
    }
    grid.adapter = adapter
    grid.setOnItemClickListener { _, _, position, _ -> showDetail(matches[position], true) }

    var redraw: () -> Unit = {}
    fun setFilter(f: CatalogFilter) {
        communityFilter = f
        redraw()
    }

    fun style(view: TextView, label: String, selected: Boolean) {
        view.text = label
        view.setTextColor(if (selected) p.cAccent else p.cFg)
        easeStroke(view, if (selected) p.cAccent else p.cDim)
    }
    fun toggle(row: LinearLayout, onClick: () -> Unit): TextView =
        chip("", false, onClick).also { view ->
            view.background = GradientDrawable().apply { setStroke(dp(2), p.cDim) }
            view.tag = p.cDim
            row.addView(view)
        }

    val modes = listOf("All" to "", "Dark" to "dark", "Light" to "light").map { (label, mode) ->
        Triple(label, mode, toggle(filters) { setFilter(communityFilter.copy(mode = mode)) })
    }
    val featured = toggle(filters) { setFilter(communityFilter.copy(featured = !communityFilter.featured)) }
    val fresh = toggle(filters) { setFilter(communityFilter.copy(onlyNew = !communityFilter.onlyNew)) }
    val mine = toggle(filters) { setFilter(communityFilter.copy(installed = !communityFilter.installed)) }
    val video = toggle(filters) { setFilter(communityFilter.copy(video = !communityFilter.video)) }
    val sort = toggle(filters) {
        val next = CatalogSort.values()[(communityFilter.sort.ordinal + 1) % CatalogSort.values().size]
        setFilter(communityFilter.copy(sort = next))
    }
    val sets = HashMap<String, TextView>()

    fun render() {
        date = today()
        val installed = CommunityThemes.installedIds(this)
        installedNow = installed
        val own = CommunityThemes.installedCatalog(this, communityCatalog)
        fun count(f: CatalogFilter) =
            queryCatalog(if (f.installed) own else communityCatalog, f, installed, communityCollections, date).size
        val f = communityFilter

        modes.forEach { (label, mode, view) -> style(view, "$label ${count(f.copy(mode = mode))}", f.mode == mode) }
        style(featured, "★ Featured ${count(f.copy(featured = true))}", f.featured)
        style(fresh, "New ${count(f.copy(onlyNew = true))}", f.onlyNew)
        style(mine, "Installed ${count(f.copy(installed = true))}", f.installed)
        style(video, "Video ${count(f.copy(video = true))}", f.video)
        style(sort, "Sort: ${f.sort.label}", false)

        val wanted = listOf("" to "All themes") + communityCollections.map { it.slug to it.title }
        if (sets.keys != wanted.map { it.first }.toSet()) {
            sets.clear()
            chips.removeAllViews()
            wanted.forEach { (slug, _) -> sets[slug] = toggle(chips) { setFilter(communityFilter.copy(collection = slug)) } }
        }
        wanted.forEach { (slug, title) ->
            style(sets.getValue(slug), "$title ${count(f.copy(collection = slug))}", f.collection == slug)
        }

        matches = queryCatalog(if (f.installed) own else communityCatalog, f, installed, communityCollections, date)
        status.text = communityStatus
        status.visibility = if (communityStatus.isEmpty()) View.GONE else View.VISIBLE
        empty.removeAllViews()
        if (matches.isEmpty() && communityCatalog.isNotEmpty()) {
            empty.addView(txt(13f, p.cDim, "no theme matches all of these filters"))
            empty.addView(chip("clear filters", true) {
                // The search box clears itself through its own listener.
                communityFilter = CatalogFilter(sort = communityFilter.sort)
                fillCommunityThemes()
            }, LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(10) })
        }
        adapter.notifyDataSetChanged()
        showDetail(matches.firstOrNull { it.key == communitySelected } ?: matches.firstOrNull(), detailOpen)
        // Reopening the screen returns to the chosen theme; a new filter starts at the top.
        val start = if (firstDraw) matches.indexOfFirst { it.key == communitySelected } else 0
        grid.setSelection(start.coerceAtLeast(0))
        if (matches.isNotEmpty()) firstDraw = false
        grid.animate().cancel()
        grid.alpha = 0f
        grid.animate().alpha(1f).setDuration(160L).start()
    }
    redraw = { render() }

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
    header.addView(marketplaceMark(), LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(8) })
    header.addView(txt(15f, p.cFg, "Theme Marketplace"))
    header.addView(search, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(12); marginEnd = dp(8) })
    val filterSlot = LinearLayout(this)
    header.addView(filterSlot, LinearLayout.LayoutParams(-2, -2))
    val side = chip("A", false) {}.let { sample ->
        val free = View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
        sample.measure(free, free)
        sample.measuredHeight
    }
    // Square, and as tall as the filter chips, like the plugin's.
    fun iconButton(kind: IconButton.Kind, label: String, onClick: () -> Unit): IconButton {
        val button = IconButton(this, kind, p.cFg).apply {
            contentDescription = label
            background = box(Color.TRANSPARENT, p.cDim)
            setOnClickListener { onClick() }
        }
        header.addView(button, LinearLayout.LayoutParams(side, side).apply { marginStart = dp(6) })
        return button
    }
    var glide: android.animation.ValueAnimator? = null
    var shuffle = 0
    fun stopGlide() {
        shuffle++
        glide?.cancel()
        glide = null
    }
    // A finger on the grid takes over from the glide.
    grid.setOnTouchListener { _, event ->
        if (event.actionMasked == android.view.MotionEvent.ACTION_DOWN) stopGlide()
        false
    }
    iconButton(IconButton.Kind.SHUFFLE, "random theme") {
        val t = matches.filter { it.key != communitySelected }.randomOrNull() ?: matches.firstOrNull()
        if (t != null) {
            stopGlide()
            val run = shuffle
            if (detailOpen) showDetail(null, false)
            val target = matches.indexOf(t)
            val columns = grid.numColumns.coerceAtLeast(1)
            val row = target / columns
            val travel = 30 // Rows flown past at most.
            val from = grid.firstVisiblePosition / columns
            if (kotlin.math.abs(row - from) > travel) {
                grid.setSelection((if (row > from) row - travel else row + travel) * columns)
            }
            grid.post post@{
                val first = grid.getChildAt(0)
                if (run != shuffle || first == null || matches.getOrNull(target)?.key != t.key) return@post
                val height = first.height
                val rows = row - grid.firstVisiblePosition / columns
                val distance = rows * height + first.top - ((grid.height - height) / 2).coerceAtLeast(0)
                var moved = 0
                glide = android.animation.ValueAnimator.ofFloat(0f, 1f).apply {
                    duration = (500L + 25L * kotlin.math.abs(rows)).coerceAtMost(1200L)
                    // Quick to get going, long soft landing.
                    interpolator = android.view.animation.PathInterpolator(0.35f, 0f, 0.15f, 1f)
                    addUpdateListener {
                        val now = (distance * it.animatedValue as Float).toInt()
                        grid.scrollListBy(now - moved)
                        moved = now
                    }
                    addListener(object : android.animation.AnimatorListenerAdapter() {
                        override fun onAnimationEnd(animation: android.animation.Animator) {
                            // Also called after cancel, so check this glide is still the wanted one.
                            if (run == shuffle && matches.getOrNull(target)?.key == t.key) showDetail(t, true)
                        }
                    })
                    start()
                }
            }
        }
    }
    var refreshing = false
    lateinit var refresh: IconButton
    fun note(text: String) {
        status.text = text
        status.visibility = if (text.isEmpty()) View.GONE else View.VISIBLE
    }
    refresh = iconButton(IconButton.Kind.REFRESH, "refresh the list") {
        if (!refreshing) {
            refreshing = true
            refresh.spin(true)
            note("checking for new themes...")
            loadCommunityCatalog(force = true) { changed ->
                refreshing = false
                refresh.spin(false)
                if (changed) {
                    render()
                } else {
                    note("already up to date")
                    status.postDelayed({ note(communityStatus) }, 1500L)
                }
            }
        }
    }
    iconButton(IconButton.Kind.CLOSE, "close") {
        switchSettingsContent {
            fillStyleSettings()
            setScroll.scrollTo(0, 0)
        }
    }

    fun sideways(row: LinearLayout) = android.widget.HorizontalScrollView(this).apply {
        isHorizontalScrollBarEnabled = false
        addView(row)
    }
    val left = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    left.addView(sideways(chips))
    left.addView(status)
    left.addView(gridArea, LinearLayout.LayoutParams(-1, 0, 1f).apply { topMargin = dp(8) })
    val body = LinearLayout(this).apply { setPadding(0, dp(8), 0, 0) }
    body.addView(left, LinearLayout.LayoutParams(0, -1, 1f))
    if (wide) {
        body.addView(detailScroll, LinearLayout.LayoutParams(dp(320), -1).apply { marginStart = dp(12) })
    } else {
        detailScroll.visibility = View.GONE
        body.addView(detailScroll, LinearLayout.LayoutParams(0, -1, 1f))
    }
    val filterRow = sideways(filters).apply { setPadding(0, dp(6), 0, 0) }
    root.addView(header)
    root.addView(filterRow)
    root.addView(body, LinearLayout.LayoutParams(-1, 0, 1f))
    // Like the plugin, the filters share the title row when there is room for the search box beside them.
    root.post {
        val free = View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
        filters.measure(free, free)
        if (filters.measuredWidth + dp(520) <= root.width) {
            root.removeView(filterRow)
            filterRow.removeView(filters)
            filterSlot.addView(filters)
        }
    }
    // A fixed height, so the grid and the detail pane scroll on their own.
    setBox.addView(root, LinearLayout.LayoutParams(-1, dp(480)))
    setScroll.post {
        val height = setScroll.height - setBox.paddingTop - setBox.paddingBottom
        if (height > 0) root.layoutParams = root.layoutParams.apply { this.height = height }
        setScroll.scrollTo(0, 0)
    }
    render()
    catalogPool.execute { CommunityThemes.trimCache(this) }
    loadCommunityCatalog { changed -> if (changed) render() }
}

private fun MainActivity.chip(label: String, selected: Boolean, onClick: () -> Unit): TextView =
    txt(12f, if (selected) pal.cAccent else pal.cFg, label).apply {
        setPadding(dp(10), dp(7), dp(10), dp(7))
        background = box(Color.TRANSPARENT, if (selected) pal.cAccent else pal.cDim)
        layoutParams = LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(6) }
        setOnClickListener { onClick() }
    }

/** A preview that stays 16:9 at whatever width its column gets. */
private fun MainActivity.previewView(): ImageView =
    object : ImageView(this) {
        override fun onMeasure(widthSpec: Int, heightSpec: Int) {
            val width = MeasureSpec.getSize(widthSpec)
            setMeasuredDimension(width, width * 9 / 16)
        }
    }.apply {
        scaleType = ImageView.ScaleType.CENTER_CROP
        setBackgroundColor((pal.cDim and 0x00FFFFFF) or (0x33 shl 24))
    }

/** One grid cell, built once and refilled as the grid reuses it. */
private class ThemeCard(private val main: MainActivity) : LinearLayout(main) {
    var key = ""
        private set
    private val p = main.pal
    private val image = main.previewView()
    private val start = badge()
    private val end = badge()
    private val title = main.txt(13f, p.cFg)
    private val author = main.txt(10f, p.cDim)

    init {
        orientation = VERTICAL
        setPadding(main.dp(5), main.dp(5), main.dp(5), main.dp(8))
        background = GradientDrawable().apply { setStroke(main.dp(2), Color.TRANSPARENT) }
        val frame = android.widget.FrameLayout(main)
        frame.addView(image, android.widget.FrameLayout.LayoutParams(-1, -2))
        listOf(start to Gravity.START, end to Gravity.END).forEach { (view, side) ->
            frame.addView(view, android.widget.FrameLayout.LayoutParams(-2, -2, side or Gravity.TOP).apply {
                setMargins(main.dp(4), main.dp(4), main.dp(4), 0)
            })
        }
        addView(frame)
        listOf(title, author).forEach {
            it.isSingleLine = true
            it.ellipsize = TextUtils.TruncateAt.END
            addView(it)
        }
    }

    private fun badge() = main.txt(10f, p.cFg).apply {
        setPadding(main.dp(5), main.dp(2), main.dp(5), main.dp(2))
        setBackgroundColor(main.solidColor())
    }

    private fun set(view: TextView, text: String, color: Int) {
        view.text = text
        view.setTextColor(color)
        view.visibility = if (text.isEmpty()) View.GONE else View.VISIBLE
    }

    fun show(t: CatalogTheme, installed: Boolean, today: String) {
        key = t.key
        title.text = t.title
        author.text = t.author.ifEmpty { t.owner }
        when {
            t.featured -> set(start, "★ Featured", p.cAccent)
            isNewTheme(t, today) -> set(start, "New", p.cFg)
            else -> set(start, "", p.cFg)
        }
        set(end, if (installed) "✓ Installed" else "", p.cGreen)
        main.loadThumb(t, image)
    }
}

private fun MainActivity.fillThemeDetail(into: LinearLayout, t: CatalogTheme) {
    val p = pal
    val installed = t.id in CommunityThemes.installedIds(this)
    val active = installed && t.title == p.name
    into.addView(previewView().also { loadThumb(t, it) }, LinearLayout.LayoutParams(-1, -2))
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
                "Remove ${t.title} from your installed marketplace themes?",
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
// [onChange] gets false when there is nothing new to draw.
internal fun MainActivity.loadCommunityCatalog(force: Boolean = false, onChange: (Boolean) -> Unit) {
    if (communityCatalog.isEmpty()) {
        communityStatus = "loading..."
        onChange(true)
    }
    // Its own thread: on the shared pool it would wait behind every queued screenshot.
    catalogPool.execute {
        var have = communityCatalog
        if (have.isEmpty()) {
            have = CommunityThemes.cachedCatalog(this)
            if (have.isNotEmpty()) {
                val saved = CommunityThemes.cachedCollections(this, today())
                ui { communityCatalog = have; communityCollections = saved; communityStatus = ""; onChange(true) }
            }
        }
        if (force || have.isEmpty() || !CommunityThemes.catalogIsFresh(this)) {
            try {
                val latest = CommunityThemes.fetchCatalog(this, reuseSaved = have.isNotEmpty())
                if (latest == null) {
                    ui { communityStatus = ""; onChange(false) }
                } else {
                    val sets = CommunityThemes.cachedCollections(this, today())
                    ui { communityCatalog = latest; communityCollections = sets; communityStatus = ""; onChange(true) }
                }
            } catch (e: Exception) {
                ui {
                    communityStatus = if (communityCatalog.isEmpty()) {
                        "couldn't load the list (${e.message})."
                    } else {
                        "couldn't refresh, showing the saved list"
                    }
                    onChange(true)
                }
            }
        } else {
            ui { onChange(false) }
        }
    }
}

internal fun MainActivity.loadThumb(t: CatalogTheme, img: ImageView) {
    img.tag = t.key
    themeThumbs.get(t.key)?.let { img.setImageBitmap(it); return }
    thumbPool.execute {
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

/** The "OMA" wordmark beside the title, set in the app's font. */
private fun MainActivity.marketplaceMark(): TextView =
    txt(12f, pal.cAccent, "OMA").apply {
        setTypeface(font, android.graphics.Typeface.BOLD)
        letterSpacing = 0.08f
        setPadding(dp(6), dp(2), dp(5), dp(2))
        background = box(Color.TRANSPARENT, pal.cAccent)
    }
