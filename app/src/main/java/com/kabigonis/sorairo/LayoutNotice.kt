package com.kabigonis.sorairo

import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.widget.PopupWindow
import android.widget.TextView
import java.util.WeakHashMap

private val noticePopups = WeakHashMap<MainActivity, PopupWindow>()
private val noticeHides = WeakHashMap<MainActivity, Runnable>()

/** Layouts a workspace tap cycles through, in order. */
private val layoutCycle = listOf("dwindle", "columns", "rows")

/**
 * Switches the current workspace to its next layout (dwindle, columns, rows).
 * With [announce] it also pops the "Workspace layout set to ..." notice.
 */
internal fun MainActivity.cycleWorkspaceLayout(announce: Boolean = true) {
    val next = layoutCycle[(layoutCycle.indexOf(layoutModeFor(curWs)) + 1) % layoutCycle.size]
    setLayoutMode(curWs, next)
    if (announce) showLayoutNotice("Workspace layout set to $next")
}

/** A small boxed notice at the top-right of the screen, clear of the bar, that fades away by itself. */
internal fun MainActivity.showLayoutNotice(text: String, ms: Long = 1800L) {
    val root = findViewById<View>(android.R.id.content) ?: return
    if (!root.isShown) return
    noticeHides[this]?.let { handler.removeCallbacks(it) }
    noticePopups[this]?.let { if (it.isShowing) it.dismiss() }
    val p = pal
    val tv = TextView(this).apply {
        this.text = text
        textSize = 12f * uiScale
        typeface = Typeface.create("monospace", Typeface.NORMAL)
        setTextColor(p.cFg)
        maxLines = 1
        setPadding(dp(12), dp(8), dp(12), dp(8))
        background = GradientDrawable().apply {
            setColor(p.cBg or (0xFF shl 24))
            setStroke(dp(2), p.cAccent)
            cornerRadius = 0f
        }
    }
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
    val rl = IntArray(2)
    root.getLocationOnScreen(rl)
    val bar = barRect()
    var right = rl[0] + root.width - dp(10)
    var top = rl[1] + dp(10)
    if (bar != null) {
        when (barDock()) {
            DOCK_TOP -> top = bar.bottom + dp(10)
            DOCK_RIGHT -> right = bar.left - dp(10)
            else -> {}
        }
    }
    val x = (right - pw).coerceAtLeast(rl[0] + dp(4))
    noticePopups[this] = popup
    popup.showAtLocation(root, Gravity.TOP or Gravity.START, x, top)
    tv.alpha = 0f
    tv.translationY = -dp(6).toFloat()
    tv.animate().alpha(1f).translationY(0f).setDuration(140L).start()
    val hide = Runnable {
        tv.animate().alpha(0f).setDuration(200L).withEndAction { if (popup.isShowing) popup.dismiss() }.start()
    }
    noticeHides[this] = hide
    handler.postDelayed(hide, ms)
}
