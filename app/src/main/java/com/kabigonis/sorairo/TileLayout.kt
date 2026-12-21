package com.kabigonis.sorairo

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.TimeInterpolator
import android.animation.ValueAnimator
import android.graphics.Rect
import android.content.Context
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.animation.AccelerateInterpolator
import android.view.animation.DecelerateInterpolator
import android.view.animation.LinearInterpolator
import kotlin.math.abs

// Window tile layout ViewGroup (moved verbatim from MainActivity.kt, then made dock-aware).

/**
 * Positions the existing workspace window views without recreating them.
 * Only explicit configuration changes animate; parent size changes snap, except for the one
 * resize that follows moving the bar to another edge (see [setDockEdge]).
 *
 * Windows that appear or disappear slide in from, and out toward, the edge the bar is docked to
 * (with a fade) while the remaining windows glide to their new places.
 */
internal class TileLayout(context: Context, private val gapPx: Int) : ViewGroup(context) {
    private val animator = ValueAnimator()
    private var mode = "dwindle"
    private var ratio = 0.5f
    private var order = listOf("terminal", "pinned", "bottom")
    private var visible = setOf("terminal", "pinned", "bottom")
    private var lastWidth = 0
    private var lastHeight = 0

    // The edge the bar sits on: decides where windows slide from/to and which side needs breathing room.
    private var dockEdge = DOCK_TOP
    private var animateNextResize = false
    private val clearResizeFlag = Runnable { animateNextResize = false }

    // Per-window open/close animation state (alpha + slide). presence: 0 = gone, 1 = fully shown.
    private val edgeAnims = HashMap<String, ValueAnimator>()
    private val edgePresence = HashMap<String, Float>()

    init { clipChildren = false }

    /**
     * Tells the layout which edge the bar is docked to. With [animateResize] the next size change is
     * glided (the windows re-flow into the new area) instead of snapping.
     */
    fun setDockEdge(edge: Int, animateResize: Boolean = false) {
        val e = edge.coerceIn(DOCK_TOP, DOCK_RIGHT)
        val edgeChanged = dockEdge != e
        dockEdge = e
        // A bottom bar sits right under the windows: leave the same gap the top bar has above them.
        val bottomPad = if (e == DOCK_BOTTOM) gapPx * 2 / 3 else 0
        if (paddingBottom != bottomPad) setPadding(paddingLeft, paddingTop, paddingRight, bottomPad)
        if (animateResize && edgeChanged) glideNextResize()
    }

    /**
     * The next size change of this layout glides instead of snapping: used when something around it changes
     * size on purpose (the bar moved, the "move" strip above the windows went away).
     */
    fun glideNextResize() {
        animateNextResize = true
        removeCallbacks(clearResizeFlag)
        postDelayed(clearResizeFlag, 900L)
    }

    private fun slideX(): Float {
        val d = (gapPx * EDGE_SLIDE_GAPS).toFloat()
        return when (dockEdge) { DOCK_LEFT -> -d; DOCK_RIGHT -> d; else -> 0f }
    }

    private fun slideY(): Float {
        val d = (gapPx * EDGE_SLIDE_GAPS).toFloat()
        return when (dockEdge) { DOCK_TOP -> -d; DOCK_BOTTOM -> d; else -> 0f }
    }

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
        val targets = calculateRects(width, height)
        val children = childrenForIds()
        if (!(animate && width > 0 && height > 0)) {
            animator.cancel()
            cancelEdgeAnimations()
            children.forEach { (id, child) ->
                child.alpha = 1f
                child.translationX = 0f
                child.translationY = 0f
                child.visibility = if (id in newVisible) View.VISIBLE else View.GONE
            }
            applyRects(targets)
            return
        }
        val shownNow = newVisible - previouslyVisible
        val hiddenNow = previouslyVisible - newVisible
        children.forEach { (id, child) ->
            if (id !in previouslyVisible && id !in newVisible && edgeAnims[id] == null) {
                child.visibility = View.GONE
            }
        }
        // Windows that appear: put them at their final spot at once (so they never start from stale
        // bounds), then fade and slide them in from the bar's edge while the others re-flow.
        shownNow.forEach { id ->
            val child = children[id] ?: return@forEach
            val fromPresence = if (child.visibility == View.VISIBLE) (edgePresence[id] ?: 1f) else 0f
            if (child.visibility != View.VISIBLE) {
                child.visibility = View.VISIBLE
                targets[id]?.let { applyRects(mapOf(id to it)) }
            }
            runEdge(id, child, fromPresence, 1f, OPEN_MS, OPEN_EASE) {}
        }
        // Windows that disappear stay where they are and slide out toward the bar's edge.
        hiddenNow.forEach { id ->
            val child = children[id] ?: return@forEach
            if (child.visibility != View.VISIBLE) return@forEach
            runEdge(id, child, edgePresence[id] ?: 1f, 0f, CLOSE_MS, CLOSE_EASE) {
                if (id !in visible) {
                    child.visibility = View.GONE
                    child.alpha = 1f
                    child.translationX = 0f
                    child.translationY = 0f
                    edgePresence.remove(id)
                }
            }
        }
        animateTo(targets, stagger = true)
    }

    /** Fades and slides [child] between presence [from] and [to]; [onEnd] runs only if it was not cancelled. */
    private fun runEdge(id: String, child: View, from: Float, to: Float, ms: Long,
                        ease: TimeInterpolator, onEnd: () -> Unit) {
        edgeAnims.remove(id)?.cancel()
        val sx = slideX()
        val sy = slideY()
        fun setPresence(p: Float) {
            edgePresence[id] = p
            child.alpha = p
            child.translationX = sx * (1f - p)
            child.translationY = sy * (1f - p)
        }
        setPresence(from)
        val a = ValueAnimator.ofFloat(from, to)
        a.duration = ms
        a.interpolator = ease
        a.addUpdateListener { setPresence(it.animatedValue as Float) }
        a.addListener(object : AnimatorListenerAdapter() {
            private var cancelled = false
            override fun onAnimationCancel(animation: Animator) { cancelled = true }
            override fun onAnimationEnd(animation: Animator) {
                if (cancelled) return
                if (edgeAnims[id] === animation) edgeAnims.remove(id)
                if (to >= 1f) {
                    edgePresence.remove(id)
                    child.alpha = 1f
                    child.translationX = 0f
                    child.translationY = 0f
                }
                onEnd()
            }
        })
        edgeAnims[id] = a
        a.start()
    }

    private fun cancelEdgeAnimations() {
        edgeAnims.values.toList().forEach { it.cancel() }
        edgeAnims.clear()
        edgePresence.clear()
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

    /**
     * Glides every visible window from where it is now to its target rectangle. With [stagger] each
     * window starts a few milliseconds after the previous one, so a re-flow does not move as one block.
     */
    private fun animateTo(targets: Map<String, Rect>, stagger: Boolean) {
        animator.cancel()
        if (targets.isEmpty()) return
        val children = childrenForIds()
        val starts = targets.mapValues { (id, _) ->
            val child = children[id]
            if (child != null && child.visibility == View.VISIBLE && child.width > 0 && child.height > 0) {
                Rect(child.left, child.top, child.right, child.bottom)
            } else {
                val target = targets.getValue(id)
                val cx = (target.left + target.right) / 2
                val cy = (target.top + target.bottom) / 2
                Rect(cx, cy, cx, cy)
            }
        }
        val ids = targets.keys.toList()
        val step = if (stagger && ids.size > 1) STAGGER_MS else 0L
        val total = REFLOW_MS + step * (ids.size - 1)
        animator.removeAllUpdateListeners()
        animator.removeAllListeners()
        animator.setFloatValues(0f, 1f)
        animator.duration = total
        animator.interpolator = LinearInterpolator()
        animator.addUpdateListener { a ->
            val elapsed = (a.animatedValue as Float) * total
            val current = LinkedHashMap<String, Rect>()
            ids.forEachIndexed { i, id ->
                val end = targets.getValue(id)
                val start = starts[id] ?: end
                val local = ((elapsed - i * step) / REFLOW_MS).coerceIn(0f, 1f)
                val f = REFLOW_EASE.getInterpolation(local)
                current[id] = Rect(
                    (start.left + (end.left - start.left) * f).toInt(),
                    (start.top + (end.top - start.top) * f).toInt(),
                    (start.right + (end.right - start.right) * f).toInt(),
                    (start.bottom + (end.bottom - start.bottom) * f).toInt()
                )
            }
            applyRects(current)
        }
        animator.start()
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
            // The bar just moved to another edge: let the windows re-flow into the new area.
            val glide = animateNextResize && lastWidth > 0 && lastHeight > 0 && w > 0 && h > 0
            lastWidth = w
            lastHeight = h
            if (glide) {
                animateNextResize = false
                removeCallbacks(clearResizeFlag)
            }
            if ((animating || glide) && w > 0 && h > 0) {
                // The window area changed size while an animation was running, for example the
                // "move: tap another window" bar disappearing right after a swap. Snapping here
                // is what made swaps teleport, so keep animating towards the new size instead.
                animateTo(calculateRects(w, h), stagger = glide && !animating)
            } else {
                animator.cancel()
                applyRects(calculateRects(w, h))
            }
        } else if (!animator.isRunning) {
            // A descendant (pins list, player, monitor...) asked for layout. Always
            // re-place every tile, otherwise those windows stay unlaid-out/blank.
            applyRects(calculateRects(w, h))
        }
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(clearResizeFlag)
        super.onDetachedFromWindow()
    }

    private companion object {
        /** How far (in gaps) a window travels while it slides in from / out toward the bar's edge. */
        const val EDGE_SLIDE_GAPS = 3
        const val OPEN_MS = 240L
        const val CLOSE_MS = 170L
        const val REFLOW_MS = 220L
        const val STAGGER_MS = 24L
        val OPEN_EASE: TimeInterpolator = DecelerateInterpolator(1.6f)
        val CLOSE_EASE: TimeInterpolator = AccelerateInterpolator(1.3f)
        val REFLOW_EASE: TimeInterpolator = DecelerateInterpolator(1.4f)
    }
}
