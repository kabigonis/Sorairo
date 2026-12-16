package com.kabigonis.sorairo

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.graphics.Rect
import android.graphics.RectF
import android.content.Context
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import kotlin.math.abs

// Window tile layout ViewGroup (moved verbatim from MainActivity.kt).

/**
 * Positions the existing workspace window views without recreating them.
 * Only explicit configuration changes animate; parent size changes snap.
 */
internal class TileLayout(context: Context, private val gapPx: Int) : ViewGroup(context) {
    private val animator = ValueAnimator()
    private var mode = "dwindle"
    private var ratio = 0.5f
    private var order = listOf("terminal", "pinned", "bottom")
    private var visible = setOf("terminal", "pinned", "bottom")
    private var lastWidth = 0
    private var lastHeight = 0

    /** One window taking part in a running animation: it is laid out once at [layout] and glides from [from] to [to]. */
    private class Tile(val view: View, val layout: Rect, val from: RectF, val to: RectF)
    private var activeTiles: List<Tile> = emptyList()

    init { clipChildren = false }

    var moveModeActive: () -> Boolean = { false }
    var onMoveTap: (String) -> Unit = {}
    private var moveTracking = false
    private var moveDownX = 0f
    private var moveDownY = 0f
    private val moveSlop = android.view.ViewConfiguration.get(context).scaledTouchSlop * 2

    private fun tileAt(x: Int, y: Int): String? {
        for (i in childCount - 1 downTo 0) {
            val c = getChildAt(i)
            if (c.visibility != View.VISIBLE) continue
            if (x >= c.left && x < c.right && y >= c.top && y < c.bottom) return c.tag as? String
        }
        return null
    }

    override fun onInterceptTouchEvent(ev: MotionEvent): Boolean = moveModeActive()

    override fun onTouchEvent(ev: MotionEvent): Boolean {
        if (!moveModeActive() && !moveTracking) return super.onTouchEvent(ev)
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                moveTracking = true; moveDownX = ev.x; moveDownY = ev.y
                return true
            }
            MotionEvent.ACTION_UP -> {
                val tracked = moveTracking
                moveTracking = false
                if (tracked && abs(ev.x - moveDownX) <= moveSlop && abs(ev.y - moveDownY) <= moveSlop) {
                    tileAt(ev.x.toInt(), ev.y.toInt())?.let { onMoveTap(it) }
                }
                return true
            }
            MotionEvent.ACTION_CANCEL -> { moveTracking = false; return true }
        }
        return moveTracking
    }

    fun configure(newMode: String, newRatio: Float, newOrder: List<String>,
                  newVisible: Set<String>, animate: Boolean = true) {
        val nextMode = newMode.takeIf { it in setOf("dwindle", "columns", "rows") } ?: "dwindle"
        val nextRatio = newRatio.coerceIn(0.3f, 0.7f)
        val nextOrder = (newOrder.filter { it in setOf("terminal", "pinned", "bottom") } +
            listOf("terminal", "pinned", "bottom")).distinct()
        val changed = mode != nextMode || ratio != nextRatio || order != nextOrder || visible != newVisible
        if (!changed) return
        val previouslyVisible = visible
        mode = nextMode
        ratio = nextRatio
        order = nextOrder
        visible = newVisible
        val targets = calculateRects(width, height).toMutableMap()
        val hiddenAfter = previouslyVisible - newVisible
        val appearing = newVisible - previouslyVisible
        val children = childrenForIds()
        children.forEach { (id, child) ->
            child.visibility = if (id in previouslyVisible || id in newVisible) View.VISIBLE else View.GONE
        }
        if (animate && width > 0 && height > 0) {
            animateTo(targets, hiddenAfter, appearing)
        } else {
            animator.cancel()
            hiddenAfter.forEach { children[it]?.visibility = View.GONE }
            applyRects(targets)
        }
    }

    private fun childrenForIds(): Map<String, View> =
        (0 until childCount).mapNotNull { i ->
            val child = getChildAt(i)
            (child.tag as? String)?.let { it to child }
        }.toMap()

    private fun calculateRects(w: Int, h: Int): Map<String, Rect> {
        val ids = order.filter { it in visible && childrenForIds().containsKey(it) }
        if (ids.isEmpty()) return emptyMap()
        val l = paddingLeft
        val t = paddingTop
        val rw = (w - paddingLeft - paddingRight).coerceAtLeast(0)
        val rh = (h - paddingTop - paddingBottom).coerceAtLeast(0)
        val gap = gapPx.coerceAtMost(minOf(rw, rh).coerceAtLeast(0))
        val result = linkedMapOf<String, Rect>()
        fun put(id: String, x: Int, y: Int, width: Int, height: Int) {
            result[id] = Rect(x, y, x + width.coerceAtLeast(0), y + height.coerceAtLeast(0))
        }
        when {
            ids.size == 1 -> put(ids[0], l, t, rw, rh)
            mode == "rows" -> {
                val each = (rh - gap * (ids.size - 1)).coerceAtLeast(0) / ids.size
                ids.forEachIndexed { i, id ->
                    val top = t + i * (each + gap)
                    put(id, l, top, rw, if (i == ids.lastIndex) t + rh - top else each)
                }
            }
            mode == "columns" -> {
                val each = (rw - gap * (ids.size - 1)).coerceAtLeast(0) / ids.size
                ids.forEachIndexed { i, id ->
                    val left = l + i * (each + gap)
                    put(id, left, t, if (i == ids.lastIndex) l + rw - left else each, rh)
                }
            }
            else -> {
                // Dwindle uses an even primary split, with remaining windows
                // stacked in the secondary area.
                val leftWidth = ((rw - gap) * ratio).toInt().coerceIn(0, (rw - gap).coerceAtLeast(0))
                put(ids[0], l, t, leftWidth, rh)
                val rightX = l + leftWidth + gap
                val rightW = (l + rw - rightX).coerceAtLeast(0)
                val rest = ids.drop(1)
                val each = (rh - gap * (rest.size - 1)).coerceAtLeast(0) / rest.size
                rest.forEachIndexed { i, id ->
                    val top = t + i * (each + gap)
                    put(id, rightX, top, rightW, if (i == rest.lastIndex) t + rh - top else each)
                }
            }
        }
        return result
    }

    private fun applyRects(rects: Map<String, Rect>) {
        val children = childrenForIds()
        rects.forEach { (id, rect) ->
            children[id]?.let { child ->
                val childWidth = (rect.right - rect.left).coerceAtLeast(0)
                val childHeight = (rect.bottom - rect.top).coerceAtLeast(0)
                child.measure(
                    MeasureSpec.makeMeasureSpec(childWidth, MeasureSpec.EXACTLY),
                    MeasureSpec.makeMeasureSpec(childHeight, MeasureSpec.EXACTLY)
                )
                child.layout(rect.left, rect.top, rect.right, rect.bottom)
            }
        }
        invalidate()
    }

    /** Where a window is drawn right now: its laid-out rectangle with a running animation's transform applied. */
    private fun visualRect(c: View): RectF {
        val l = c.left + c.translationX
        val t = c.top + c.translationY
        return RectF(l, t, l + c.width * c.scaleX, t + c.height * c.scaleY)
    }

    /**
     * Glides the windows to [targets] without re-laying them out on every frame. Each window is measured and laid
     * out ONCE at its final size, then moved and stretched from where it is now with translation and scale only
     * (drawn from a hardware layer), so the text-heavy windows (fastfetch, monitor, player) are not re-measured
     * ~13 times per switch. That per-frame relayout was the lag. [hiddenAfter] windows shrink to a point and are
     * hidden at the end; [appearing] windows grow out of the middle of their new place.
     */
    private fun animateTo(targets: Map<String, Rect>, hiddenAfter: Set<String>, appearing: Set<String> = emptySet()) {
        val children = childrenForIds()
        // Read where everything is drawn now (a running animation included) before the old animation is reset.
        val plan = ArrayList<Tile>()
        targets.forEach { (id, end) ->
            val child = children[id] ?: return@forEach
            val to = RectF(end)
            val from = if (id in appearing || child.width <= 0 || child.height <= 0) {
                RectF(to.centerX(), to.centerY(), to.centerX(), to.centerY())
            } else visualRect(child)
            plan.add(Tile(child, Rect(end), from, to))
        }
        hiddenAfter.forEach { id ->
            val child = children[id] ?: return@forEach
            if (child.width <= 0 || child.height <= 0) return@forEach
            val from = visualRect(child)
            val to = RectF(from.centerX(), from.centerY(), from.centerX(), from.centerY())
            plan.add(Tile(child, Rect(child.left, child.top, child.right, child.bottom), from, to))
        }
        animator.cancel()
        animator.removeAllUpdateListeners()
        animator.removeAllListeners()
        // Windows that stay get their one and only layout at the final size; hidden ones keep the size they have.
        plan.forEach { t ->
            val moved = t.layout.left != t.view.left || t.layout.top != t.view.top ||
                t.layout.width() != t.view.width || t.layout.height() != t.view.height || t.view.isLayoutRequested
            if (t.view.visibility == View.VISIBLE && moved) {
                t.view.measure(
                    MeasureSpec.makeMeasureSpec(t.layout.width(), MeasureSpec.EXACTLY),
                    MeasureSpec.makeMeasureSpec(t.layout.height(), MeasureSpec.EXACTLY)
                )
                t.view.layout(t.layout.left, t.layout.top, t.layout.right, t.layout.bottom)
            }
            t.view.pivotX = 0f
            t.view.pivotY = 0f
            t.view.setLayerType(View.LAYER_TYPE_HARDWARE, null)
        }
        activeTiles = plan
        fun render(f: Float) {
            plan.forEach { t ->
                val l = t.from.left + (t.to.left - t.from.left) * f
                val top = t.from.top + (t.to.top - t.from.top) * f
                val r = t.from.right + (t.to.right - t.from.right) * f
                val b = t.from.bottom + (t.to.bottom - t.from.bottom) * f
                val lw = t.layout.width()
                val lh = t.layout.height()
                t.view.translationX = l - t.layout.left
                t.view.translationY = top - t.layout.top
                t.view.scaleX = if (lw > 0) ((r - l) / lw).coerceAtLeast(0f) else 0f
                t.view.scaleY = if (lh > 0) ((b - top) / lh).coerceAtLeast(0f) else 0f
            }
        }
        render(0f)
        animator.addListener(object : AnimatorListenerAdapter() {
            override fun onAnimationEnd(animation: Animator) {
                plan.forEach { t ->
                    t.view.translationX = 0f
                    t.view.translationY = 0f
                    t.view.scaleX = 1f
                    t.view.scaleY = 1f
                    t.view.setLayerType(View.LAYER_TYPE_NONE, null)
                }
                if (activeTiles === plan) activeTiles = emptyList()
                hiddenAfter.filter { it !in visible }.forEach { childrenForIds()[it]?.visibility = View.GONE }
            }
        })
        animator.setFloatValues(0f, 1f)
        animator.duration = 240
        animator.interpolator = DecelerateInterpolator()
        animator.addUpdateListener { a -> render(a.animatedValue as Float) }
        animator.start()
    }

    /**
     * While windows glide, a window that asked for layout (its text changed, for example) is measured again at its
     * current size. Nothing else is touched, so the animation keeps running.
     */
    private fun relayoutRequestedTiles() {
        childrenForIds().values.forEach { child ->
            if (child.visibility == View.VISIBLE && child.isLayoutRequested && child.width > 0 && child.height > 0) {
                child.measure(
                    MeasureSpec.makeMeasureSpec(child.width, MeasureSpec.EXACTLY),
                    MeasureSpec.makeMeasureSpec(child.height, MeasureSpec.EXACTLY)
                )
                child.layout(child.left, child.top, child.right, child.bottom)
            }
        }
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec)
        val h = MeasureSpec.getSize(heightMeasureSpec)
        setMeasuredDimension(resolveSize(w, widthMeasureSpec), resolveSize(h, heightMeasureSpec))
        // Children are measured and laid out at their tile size in applyRects().
        // Measuring them full-size here used to clobber their real size whenever
        // a descendant called requestLayout(), leaving windows blank until toggled.
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        val w = right - left
        val h = bottom - top
        if (w != lastWidth || h != lastHeight) {
            val animating = animator.isRunning
            lastWidth = w
            lastHeight = h
            if (animating && w > 0 && h > 0) {
                // The window area changed size while an animation was running, for example the
                // "move: tap another window" bar disappearing right after a swap. Snapping here
                // is what made swaps teleport, so keep animating towards the new size instead.
                val hidden = childrenForIds()
                    .filter { (id, v) -> id !in visible && v.visibility == View.VISIBLE }.keys
                animateTo(calculateRects(w, h), hidden)
            } else {
                animator.cancel()
                applyRects(calculateRects(w, h))
            }
        } else if (animator.isRunning) {
            relayoutRequestedTiles()
        } else {
            // A descendant (pins list, player, monitor...) asked for layout. Always
            // re-place every tile, otherwise those windows stay unlaid-out/blank.
            applyRects(calculateRects(w, h))
        }
    }
}

