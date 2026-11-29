package com.kabigonis.sorairo

import android.content.Context
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.viewpager2.widget.ViewPager2
import kotlin.math.abs

/**
 * One workspace page. When the bar is on a side the workspace pager runs vertically, so a vertical swipe over
 * a scrolling window (terminal output, the player queue) would otherwise be stolen by the pager. This lets
 * such a view scroll first; once it reaches its end, or when nothing under the finger scrolls, the swipe
 * changes workspace as usual. With a horizontal pager it does nothing.
 */
internal class ScrollGuardFrame(context: Context) : FrameLayout(context) {
    private var scroller: View? = null
    private var downX = 0f
    private var downY = 0f

    private fun pagerIsVertical(): Boolean =
        (parent?.parent as? ViewPager2)?.orientation == ViewPager2.ORIENTATION_VERTICAL

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        if (pagerIsVertical()) {
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = ev.x
                    downY = ev.y
                    scroller = scrollerAt(ev.x, ev.y)
                }
                MotionEvent.ACTION_MOVE -> {
                    val s = scroller
                    val dy = ev.y - downY
                    // Finger moving up scrolls the content toward its end (+1); moving down toward its start (-1).
                    if (s != null && abs(dy) > abs(ev.x - downX) && s.canScrollVertically(if (dy < 0) 1 else -1)) {
                        parent?.requestDisallowInterceptTouchEvent(true)
                    }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> scroller = null
            }
        }
        return super.dispatchTouchEvent(ev)
    }

    /** The innermost view under (x, y) that can scroll vertically, or null. */
    private fun scrollerAt(x: Float, y: Float): View? {
        var found: View? = null
        var group: ViewGroup = this
        var px = x
        var py = y
        while (true) {
            var next: View? = null
            for (i in group.childCount - 1 downTo 0) {
                val c = group.getChildAt(i)
                if (c.visibility != View.VISIBLE) continue
                val lx = px + group.scrollX - c.left - c.translationX
                val ly = py + group.scrollY - c.top - c.translationY
                if (lx >= 0f && lx <= c.width && ly >= 0f && ly <= c.height) {
                    next = c
                    px = lx
                    py = ly
                    break
                }
            }
            val n = next ?: return found
            if (n.canScrollVertically(1) || n.canScrollVertically(-1)) found = n
            group = n as? ViewGroup ?: return found
        }
    }
}
