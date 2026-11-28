package com.kabigonis.sorairo

import android.graphics.Color
import android.graphics.Rect
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.PopupWindow
import android.widget.TextView
import java.util.WeakHashMap

// Docking for the bar: it can sit on the top, bottom, left or right edge. Long-press an empty part of the
// bar and drag it toward the edge you want (WaybarLayout draws the preview); the choice is remembered.
// Top and bottom keep the horizontal strip. Left and right turn it into a vertical column.

internal const val DOCK_TOP = 0
internal const val DOCK_BOTTOM = 1
internal const val DOCK_LEFT = 2
internal const val DOCK_RIGHT = 3

/** Bar height (dp) when docked top or bottom, and bar width (dp) when docked left or right. */
internal const val BAR_H_DP = 34
internal const val BAR_SIDE_DP = 56

private const val DOCK_KEY = "bar_dock"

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
    d.bar.setVertical(vertical, refresh)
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
    if (refresh) {
        updateNowPlaying()
        d.content.requestLayout()
    }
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
