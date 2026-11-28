package com.kabigonis.sorairo

import android.graphics.Rect
import android.view.View
import android.widget.LinearLayout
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
