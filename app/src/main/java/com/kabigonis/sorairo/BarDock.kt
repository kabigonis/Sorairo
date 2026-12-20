package com.kabigonis.sorairo

import android.graphics.Color
import android.graphics.Rect
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewTreeObserver
import android.view.animation.DecelerateInterpolator
import android.widget.LinearLayout
import android.widget.PopupWindow
import android.widget.TextView
import java.util.WeakHashMap
import androidx.viewpager2.widget.ViewPager2

// Docking for the bar: it can sit on the top, bottom, left or right edge. Long-press an empty part of the
// bar and drag it toward the edge you want (WaybarLayout draws the preview); the choice is remembered.
// Top and bottom keep the horizontal strip. Left and right turn it into a vertical column.

internal const val DOCK_TOP = 0
internal const val DOCK_BOTTOM = 1
internal const val DOCK_LEFT = 2
internal const val DOCK_RIGHT = 3

/** Bar height (dp) when docked top or bottom, and bar width (dp) when docked left or right. */
internal const val BAR_H_DP = 40
internal const val BAR_SIDE_DP = 64

private const val DOCK_KEY = "bar_dock"
private const val LOCK_KEY = "bar_locked"

/**
 * True while the bar is locked: its modules and its dock edge can no longer be dragged (long-press does nothing)
 * and the terminal's `bar` / `barreset` refuse too. Taps and everything else on the bar keep working.
 * The lock is a plain setting: it is never behind sudo, so it can always be switched off again.
 */
internal fun MainActivity.barLocked(): Boolean = prefs.getBoolean(LOCK_KEY, false)

internal fun MainActivity.setBarLocked(on: Boolean) {
    prefs.edit().putBoolean(LOCK_KEY, on).apply()
    refreshOmarchyActionTray()
}

private class DockViews(val content: LinearLayout, val bar: WaybarLayout, val body: View)

private val dockViews = WeakHashMap<MainActivity, DockViews>()

internal fun dockName(dock: Int): String = when (dock) {
    DOCK_BOTTOM -> "bottom"
    DOCK_LEFT -> "left"
    DOCK_RIGHT -> "right"
    else -> "top"
}

internal fun dockFromName(name: String): Int? = when (name.trim().lowercase()) {
    "top" -> DOCK_TOP
    "bottom" -> DOCK_BOTTOM
    "left" -> DOCK_LEFT
    "right" -> DOCK_RIGHT
    else -> null
}

internal fun MainActivity.barDock(): Int = prefs.getInt(DOCK_KEY, DOCK_TOP).coerceIn(DOCK_TOP, DOCK_RIGHT)

/** True while the bar is docked to the left or right edge. */
internal fun MainActivity.barIsVertical(): Boolean = barDock().let { it == DOCK_LEFT || it == DOCK_RIGHT }

/** Called once from buildUi: [content] holds the bar and [body] (the workspaces); this places them for the saved dock. */
internal fun MainActivity.registerBarDock(content: LinearLayout, bar: WaybarLayout, body: View) {
    dockViews[this] = DockViews(content, bar, body)
    applyBarDock(refresh = false)
}

/** Moves the bar to [dock], remembers it and re-lays the screen. */
internal fun MainActivity.setBarDock(dock: Int) {
    prefs.edit().putInt(DOCK_KEY, dock).apply()
    dismissActivePopup()
    dismissBarFlyout()
    applyBarDock(refresh = true)
}

/** Puts the bar next to the workspaces on the saved edge, with the matching orientation and margins. */
internal fun MainActivity.applyBarDock(refresh: Boolean) {
    val d = dockViews[this] ?: return
    val dock = barDock()
    val vertical = dock == DOCK_LEFT || dock == DOCK_RIGHT
    // remember where the bar and the windows are now, so they can glide to the new layout
    val oldBar = if (refresh) settledScreenRect(d.bar) else null
    val oldBody = if (refresh) settledScreenRect(d.body) else null
    d.bar.setVertical(vertical, refresh)
    // Windows need to know the bar's edge: they slide in from / out toward it, and re-flow into the new area.
    for (tiles in tileLayouts) tiles?.setDockEdge(dock, animateResize = refresh)
    // Workspaces slide the same way the bar runs: up/down beside a side bar, left/right otherwise.
    val ws = curWs
    pager.orientation = if (vertical) ViewPager2.ORIENTATION_VERTICAL else ViewPager2.ORIENTATION_HORIZONTAL
    pager.post { pager.setCurrentItem(ws, false) }
    updateWallpaperParallax(ws.toFloat())
    d.content.removeView(d.bar)
    d.content.removeView(d.body)
    d.content.orientation = if (vertical) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
    val barLp = if (vertical) {
        LinearLayout.LayoutParams(dp(BAR_SIDE_DP), -1).apply {
            setMargins(if (dock == DOCK_LEFT) dp(6) else 0, dp(6), if (dock == DOCK_RIGHT) dp(6) else 0, dp(6))
        }
    } else {
        LinearLayout.LayoutParams(-1, dp(BAR_H_DP)).apply {
            setMargins(dp(12), if (dock == DOCK_TOP) dp(6) else 0, dp(12), if (dock == DOCK_BOTTOM) dp(6) else 0)
        }
    }
    val bodyLp = if (vertical) LinearLayout.LayoutParams(0, -1, 1f) else LinearLayout.LayoutParams(-1, 0, 1f)
    if (dock == DOCK_TOP || dock == DOCK_LEFT) {
        d.content.addView(d.bar, barLp)
        d.content.addView(d.body, bodyLp)
    } else {
        d.content.addView(d.body, bodyLp)
        d.content.addView(d.bar, barLp)
    }
    placeMoveHint(dock)
    if (refresh) {
        updateNowPlaying()
        d.content.requestLayout()
        if (oldBar != null && oldBody != null) animateDockChange(d, oldBar, oldBody)
    }
}

/** The "move: tap another window" strip sits next to the bar: at the top of the windows, or just above a bottom bar. */
private fun MainActivity.placeMoveHint(dock: Int) {
    val parent = moveHint.parent as? LinearLayout ?: return
    val atEnd = dock == DOCK_BOTTOM
    val want = if (atEnd) parent.childCount - 1 else 0
    if (parent.indexOfChild(moveHint) == want) return
    parent.removeView(moveHint)
    parent.addView(moveHint, if (atEnd) parent.childCount else 0)
}

/** Side docks: lifts only the windows (not the bar) by [px] so they sit above the on-screen keyboard. */
internal fun MainActivity.setBarBodyBottomInset(px: Int) {
    val d = dockViews[this] ?: return
    val lp = d.body.layoutParams as? LinearLayout.LayoutParams ?: return
    if (lp.bottomMargin == px) return
    lp.bottomMargin = px
    d.body.layoutParams = lp
}

/** The view's rectangle on screen with any running animation cleared first, or null if it is not laid out. */
private fun settledScreenRect(v: View): Rect? {
    v.animate().cancel()
    v.translationX = 0f
    v.translationY = 0f
    v.scaleX = 1f
    v.scaleY = 1f
    v.alpha = 1f
    if (v.width == 0 || v.height == 0) return null
    val loc = IntArray(2)
    v.getLocationOnScreen(loc)
    return Rect(loc[0], loc[1], loc[0] + v.width, loc[1] + v.height)
}

/**
 * FLIP animation for moving the bar to another edge: once the new layout is measured, the windows start out
 * at their old position and the bar starts at its old spot, then both glide to the new layout (the window tiles
 * also re-flow from their old sizes to the new ones).
 */
private fun MainActivity.animateDockChange(d: DockViews, oldBar: Rect, oldBody: Rect) {
    val vto = d.content.viewTreeObserver
    vto.addOnPreDrawListener(object : ViewTreeObserver.OnPreDrawListener {
        override fun onPreDraw(): Boolean {
            if (d.content.viewTreeObserver.isAlive) d.content.viewTreeObserver.removeOnPreDrawListener(this)
            val loc = IntArray(2)
            if (d.body.width == 0 || d.bar.width == 0) return true
            d.body.getLocationOnScreen(loc)
            val nbx = loc[0]
            val nby = loc[1]
            d.bar.getLocationOnScreen(loc)
            val nrx = loc[0]
            val nry = loc[1]
            val ease = DecelerateInterpolator(1.8f)
            // windows: the area slides from its old spot to the new one. It is not stretched: the window tiles
            // re-flow into the new size themselves (see TileLayout.setDockEdge), so their text never distorts.
            d.body.translationX = (oldBody.left - nbx).toFloat()
            d.body.translationY = (oldBody.top - nby).toFloat()
            d.body.animate().translationX(0f).translationY(0f)
                .setDuration(340L).setInterpolator(ease).start()
            // bar: slides in from where it was while its new layout fades in
            d.bar.translationX = (oldBar.left - nrx).toFloat()
            d.bar.translationY = (oldBar.top - nry).toFloat()
            d.bar.alpha = 0.15f
            d.bar.animate().translationX(0f).translationY(0f).alpha(1f)
                .setDuration(340L).setInterpolator(ease).start()
            return true
        }
    })
}

/** The bar's rectangle in screen coordinates, or null before it has been laid out. */
internal fun MainActivity.barRect(): Rect? {
    val bar = dockViews[this]?.bar ?: return null
    if (bar.width == 0 || bar.height == 0) return null
    val loc = IntArray(2)
    bar.getLocationOnScreen(loc)
    return Rect(loc[0], loc[1], loc[0] + bar.width, loc[1] + bar.height)
}

/** True if the screen point lies on the bar (the home swipe-up gesture ignores touches that start there). */
internal fun MainActivity.barContainsScreenPoint(x: Float, y: Float): Boolean =
    barRect()?.contains(x.toInt(), y.toInt()) == true

// ---- flyout label: a side bar has no room for the song title or the audio device name, so they pop out beside it ----

private val flyouts = WeakHashMap<MainActivity, PopupWindow>()
private val flyoutHides = WeakHashMap<MainActivity, Runnable>()
private val lastSongs = WeakHashMap<MainActivity, String>()
private val lastDevices = WeakHashMap<MainActivity, String>()

internal fun MainActivity.dismissBarFlyout() {
    flyoutHides[this]?.let { handler.removeCallbacks(it) }
    flyouts[this]?.let { if (it.isShowing) it.dismiss() }
}

/** Shows [text] in a small box beside the side bar, level with [anchor], for a couple of seconds. */
internal fun MainActivity.showBarFlyout(text: String, anchor: View, ms: Long = 2600L) {
    if (text.isBlank() || !barIsVertical() || !anchor.isShown) return
    val rect = barRect() ?: return
    dismissBarFlyout()
    val p = pal
    val tv = TextView(this).apply {
        this.text = text
        textSize = 12f * uiScale
        typeface = Typeface.create("monospace", Typeface.NORMAL)
        setTextColor(p.cFg)
        maxLines = 2
        ellipsize = TextUtils.TruncateAt.END
        maxWidth = dp(260)
        setPadding(dp(10), dp(6), dp(10), dp(6))
        background = GradientDrawable().apply {
            setColor(p.cBg or (0xFF shl 24))
            setStroke(dp(1), p.cDim)
            cornerRadius = 0f
        }
    }
    // Measure first, so the box is placed exactly on the bar's inner edge from its very first frame.
    val spec = View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
    tv.measure(spec, spec)
    val pw = tv.measuredWidth
    val ph = tv.measuredHeight
    val popup = PopupWindow(tv, pw, ph, false).apply {
        isTouchable = false
        isFocusable = false
        setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        elevation = 0f
    }
    val al = IntArray(2)
    anchor.getLocationOnScreen(al)
    val left = barDock() == DOCK_LEFT
    val x = if (left) rect.right + dp(6) else rect.left - pw - dp(6)
    // level with the anchor, but moved up until it fits on screen
    val root = findViewById<View>(android.R.id.content)
    val rl = IntArray(2)
    root.getLocationOnScreen(rl)
    val minY = rl[1] + dp(8)
    val y = (al[1] + anchor.height / 2 - ph / 2).coerceIn(minY, maxOf(minY, rl[1] + root.height - ph - dp(8)))
    flyouts[this] = popup
    popup.showAtLocation(anchor, Gravity.TOP or Gravity.START, x, y)
    tv.alpha = 0f
    tv.translationX = (if (left) -dp(8) else dp(8)).toFloat()
    tv.animate().alpha(1f).translationX(0f).setDuration(150L).start()
    val hide = Runnable {
        tv.animate().alpha(0f).setDuration(180L).withEndAction { if (popup.isShowing) popup.dismiss() }.start()
    }
    flyoutHides[this] = hide
    handler.postDelayed(hide, ms)
}

/** Called every status tick: pops the title out when the track changes (side bar only). */
internal fun MainActivity.noteSongForFlyout(title: String?) {
    val prev = lastSongs[this]
    val now = title ?: ""
    lastSongs[this] = now
    if (title == null || prev == null || prev == now || !barIsVertical()) return
    // give the bar a moment to lay the (just revealed) visualizer out, then point at it
    handler.postDelayed({ if (barIsVertical()) showBarFlyout(title, vis) }, 250L)
}

/** Called every status tick: pops the device name out when headphones connect or change (side bar only). */
internal fun MainActivity.noteDeviceForFlyout(name: String?) {
    val prev = lastDevices[this]
    val now = name ?: ""
    lastDevices[this] = now
    if (name == null || prev == null || prev == now || !barIsVertical()) return
    handler.postDelayed({ if (barIsVertical()) showBarFlyout("♪ $name", status) }, 250L)
}
