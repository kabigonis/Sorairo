package com.kabigonis.sorairo

import android.animation.ValueAnimator
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.RectF
import android.os.SystemClock
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import java.util.WeakHashMap
import kotlin.math.abs

// The bar can be docked to any screen edge (see BarDock.kt): long-press an empty part of the bar and drag it
// to the edge you want. Docked left or right it becomes a vertical column and every module runs along
// the vertical axis instead; the zones then mean top / centre / bottom.
// The bar is a set of movable modules, like Waybar's modules-left / modules-center / modules-right.
// Long-press ANY module and slide it: guide lines show the three zones and the centre line, the other
// modules glide out of the way, and the layout is remembered. In the centre zone the clock stays exactly
// centred and the other centre modules hang off it; without a clock the centre group is centred as a whole.

internal const val MOD_WS = "ws"
internal const val MOD_MUSIC = "music"
internal const val MOD_TRAY = "tray"
internal const val MOD_CLOCK = "clock"
internal const val MOD_GLOBE = "globe"
internal const val MOD_STATUS = "status"
internal const val MOD_WIFI = "wifi"
internal const val MOD_AUDIO = "audio"
internal const val MOD_DISPLAY = "display"
internal const val MOD_BATTERY = "battery"

private const val ZONE_LEFT = 0
private const val ZONE_CENTER = 1
private const val ZONE_RIGHT = 2
private const val LAYOUT_KEY = "bar_layout_v2"

/** Half-width (dp) of the centre zone: a module dropped this close to the centre line joins the centre. */
private const val SNAP_DP = 120

private fun defaultZones(): List<MutableList<String>> = listOf(
    mutableListOf(MOD_WS, MOD_MUSIC),
    mutableListOf(MOD_TRAY, MOD_CLOCK, MOD_GLOBE),
    mutableListOf(MOD_STATUS, MOD_WIFI, MOD_AUDIO, MOD_DISPLAY, MOD_BATTERY)
)

private val waybars = WeakHashMap<MainActivity, WaybarLayout>()

/** Puts every top-bar module back where it started. */
internal fun MainActivity.resetBarLayout() {
    waybars[this]?.resetLayout()
}

internal class WaybarLayout(private val act: MainActivity) : FrameLayout(act) {
    private val modules = LinkedHashMap<String, View>()
    private var zones: List<MutableList<String>> = defaultZones()
    private val overlay = GuideOverlay()

    /** True while the bar is docked to the left or right edge: modules then run top to bottom. */
    var vertical = false
        private set

    private var dragId: String? = null
    private var dragStartTx = 0f
    private var dragDownX = 0f
    private var dockPending = false
    private var dockDragging = false
    private var dockTarget = DOCK_TOP
    private var dockOverlay: DockOverlay? = null
    private var activeZone = ZONE_CENTER
    private var pendingId: String? = null
    private var downTime = 0L
    private var downX = 0f
    private var downY = 0f
    private var lastX = 0f
    private var lastY = 0f
    private var settleUntil = 0L
    private var trayGrowLeft = true
    private val slop = ViewConfiguration.get(act).scaledTouchSlop
    private val longPress = Runnable { pendingId?.let { startDrag(it) } }
    private val dockLongPress = Runnable { if (dockPending) startDockDrag() }

    private var elastic: Pair<String, TextView>? = null

    /** Marks a text inside module [id] that may shrink (and end with "...") so it never runs under another zone. */
    fun setElastic(id: String, text: TextView) {
        elastic = id to text
    }

    fun addModule(id: String, view: View, w: Int = LayoutParams.WRAP_CONTENT, h: Int = LayoutParams.WRAP_CONTENT) {
        modules[id] = view
        addView(view, LayoutParams(w, h, moduleGravity()))
    }

    private fun moduleGravity(): Int =
        if (vertical) Gravity.TOP or Gravity.CENTER_HORIZONTAL else Gravity.START or Gravity.CENTER_VERTICAL

    /**
     * Switches the bar between a horizontal strip (top / bottom dock) and a vertical column (left / right dock).
     * The modules keep their zones and order; only the axis and a few module internals change.
     */
    fun setVertical(v: Boolean, refresh: Boolean = true) {
        if (v == vertical) return
        vertical = v
        for ((id, view) in modules) {
            view.animate().cancel()
            view.translationX = 0f
            view.translationY = 0f
            val lp = view.layoutParams as LayoutParams
            lp.gravity = moduleGravity()
            if (id == MOD_TRAY) {
                lp.width = if (v) act.dp(30) else ViewGroup.LayoutParams.WRAP_CONTENT
                lp.height = if (v) ViewGroup.LayoutParams.WRAP_CONTENT else act.dp(30)
            }
            view.layoutParams = lp
        }
        (modules[MOD_WS] as? LinearLayout)?.orientation = if (v) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL
        (modules[MOD_MUSIC] as? LinearLayout)?.let { m ->
            m.orientation = if (v) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL
            // Bigger tap target: the full bar thickness on a side bar, the full bar height on a top/bottom bar.
            m.gravity = if (v) Gravity.CENTER else Gravity.CENTER_VERTICAL
            m.minimumWidth = if (v) act.dp(BAR_SIDE_DP - 12) else 0
            m.minimumHeight = if (v) act.dp(48) else act.dp(BAR_H_DP)
            for (i in 0 until m.childCount) {
                val c = m.getChildAt(i)
                if (c is VisualizerView) {
                    val clp = c.layoutParams as? LinearLayout.LayoutParams ?: continue
                    clp.marginStart = if (v) 0 else act.dp(14)
                    clp.marginEnd = if (v) 0 else act.dp(8)
                    clp.topMargin = if (v) act.dp(6) else 0
                    clp.bottomMargin = if (v) act.dp(6) else 0
                    c.layoutParams = clp
                }
            }
        }
        (modules[MOD_CLOCK] as? TextView)?.let { c ->
            c.gravity = if (v) Gravity.CENTER_HORIZONTAL else (Gravity.TOP or Gravity.START)
            c.setPadding(act.dp(if (v) 4 else 10), act.dp(8), act.dp(if (v) 4 else 10), act.dp(8))
        }
        (modules[MOD_STATUS] as? TextView)?.let { s ->
            // Headphone note: on a side bar it spans the full bar thickness, like the music module, so the
            // name flyout is easy to tap open. On a top/bottom bar it keeps its normal text size.
            s.gravity = if (v) Gravity.CENTER else (Gravity.TOP or Gravity.START)
            s.minWidth = if (v) act.dp(BAR_SIDE_DP - 12) else 0
            s.minHeight = if (v) act.dp(44) else 0
        }
        act.setOmarchyTrayVertical(v)
        if (refresh) {
            act.updateStatus()
            applyTrayDirection(force = true)
        }
        requestLayout()
    }

    /** Call once every module is added: restores the saved layout and adds the guide-line overlay. */
    fun finishSetup() {
        loadLayout()
        addView(overlay, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        overlay.visibility = View.GONE
        applyTrayDirection(force = true)
        waybars[act] = this
        requestLayout()
    }

    fun resetLayout() {
        zones = defaultZones()
        act.prefs.edit().remove(LAYOUT_KEY).apply()
        applyTrayDirection()
        place(true)
        requestLayout()
    }

    // ---- saved layout ----

    private fun serialize(): String =
        zones.mapIndexed { i, l -> "${"LCR"[i]}:${l.joinToString(",")}" }.joinToString("|")

    private fun loadLayout() {
        val saved = act.prefs.getString(LAYOUT_KEY, null) ?: return
        try {
            val parts = saved.split("|")
            if (parts.size != 3) return
            val lists = parts.mapIndexed { i, p ->
                if (!p.startsWith("${"LCR"[i]}:")) return
                p.substring(2).split(",").filter { it.isNotEmpty() }.toMutableList()
            }
            val all = lists.flatten()
            if (all.size == modules.size && all.toSet() == modules.keys) zones = lists
        } catch (_: Exception) {
        }
    }

    // ---- geometry ----

    private fun dp(v: Int): Float = act.dp(v).toFloat()

    /** Length of the bar along its main axis (width when horizontal, height when vertical). */
    private val total: Float get() = (if (vertical) height else width).toFloat()

    private fun sizeOf(v: View): Float = (if (vertical) v.height else v.width).toFloat()

    private fun startOf(v: View): Float = if (vertical) v.top + v.translationY else v.left + v.translationX

    private fun posOf(v: View): Float = if (vertical) v.translationY else v.translationX

    private fun setPos(v: View, p: Float) {
        if (vertical) v.translationY = p else v.translationX = p
    }

    private fun along(ev: MotionEvent): Float = if (vertical) ev.y else ev.x

    private fun present(id: String): Boolean {
        val v = modules[id] ?: return false
        return v.visibility != View.GONE && v.width > 0 && v.height > 0
    }

    private fun widthOf(id: String): Float = if (present(id)) sizeOf(modules.getValue(id)) else 0f

    /** Space between the right edge of [a] and the left edge of its right-hand neighbour [b]; negative = overlap
     *  (the clock, tray and globe boxes carry invisible slack around their glyphs). */
    private fun gap(a: String, b: String): Float = when {
        vertical -> 0f
        (a == MOD_CLOCK && b == MOD_TRAY) || (a == MOD_TRAY && b == MOD_CLOCK) -> -dp(4)
        (a == MOD_CLOCK && b == MOD_GLOBE) || (a == MOD_GLOBE && b == MOD_CLOCK) -> -dp(8)
        a == MOD_TRAY || b == MOD_TRAY || a == MOD_GLOBE || b == MOD_GLOBE -> -dp(3)
        else -> 0f
    }

    /** Left edge of each present module for the given zone lists. */
    private fun targets(lists: List<List<String>>): HashMap<String, Float> {
        val res = HashMap<String, Float>()
        val w = total

        var cur = 0f
        var prev: String? = null
        for (id in lists[ZONE_LEFT]) {
            if (!present(id)) continue
            if (prev != null) cur += gap(prev, id)
            res[id] = cur
            cur += widthOf(id)
            prev = id
        }

        cur = w
        prev = null
        for (id in lists[ZONE_RIGHT].asReversed()) {
            if (!present(id)) continue
            if (prev != null) cur -= gap(id, prev)
            cur -= widthOf(id)
            res[id] = cur
            prev = id
        }

        val c = lists[ZONE_CENTER].filter { present(it) }
        val ci = c.indexOf(MOD_CLOCK)
        if (ci >= 0) {
            val cw = widthOf(MOD_CLOCK)
            val clockLeft = (w - cw) / 2f
            res[MOD_CLOCK] = clockLeft
            var cursor = clockLeft
            var next = MOD_CLOCK
            for (k in ci - 1 downTo 0) {
                val id = c[k]
                cursor -= gap(id, next)
                cursor -= widthOf(id)
                res[id] = cursor
                next = id
            }
            cursor = clockLeft + cw
            var before = MOD_CLOCK
            for (k in ci + 1 until c.size) {
                val id = c[k]
                cursor += gap(before, id)
                res[id] = cursor
                cursor += widthOf(id)
                before = id
            }
        } else if (c.isNotEmpty()) {
            var total = 0f
            for ((i, id) in c.withIndex()) {
                total += widthOf(id)
                if (i > 0) total += gap(c[i - 1], id)
            }
            var cursor = (w - total) / 2f
            var before: String? = null
            for (id in c) {
                if (before != null) cursor += gap(before, id)
                res[id] = cursor
                cursor += widthOf(id)
                before = id
            }
        }
        return res
    }

    private fun place(animate: Boolean) {
        if (total == 0f) return
        val t = targets(zones)
        val now = SystemClock.uptimeMillis()
        if (animate) settleUntil = now + 220L
        val settling = now < settleUntil
        for ((id, v) in modules) {
            if (id == dragId) continue
            val x = t[id] ?: continue
            if (settling) {
                if (abs(posOf(v) - x) > 0.5f) {
                    val a = v.animate()
                    (if (vertical) a.translationY(x) else a.translationX(x)).setDuration(180L).start()
                }
            } else if (posOf(v) != x) {
                v.animate().cancel()
                setPos(v, x)
            }
        }
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        super.onLayout(changed, l, t, r, b)
        place(false)
        fitElastic()
        if (dragId != null) overlay.invalidate()
    }

    /**
     * Keeps a long song title from running under the tray/clock (or under the left modules when the music
     * module sits on the right): the text gets only the room up to the nearest module of another zone.
     */
    private fun fitElastic() {
        val (id, tv) = elastic ?: return
        if (vertical) return
        if (!present(id) || tv.visibility == View.GONE || tv.width == 0) return
        val t = targets(zones)
        val left = t[id] ?: return
        val module = modules.getValue(id)
        val margin = dp(8)
        val overhead = (module.width - tv.width).coerceAtLeast(0)
        val avail: Float = when (zoneOf(id)) {
            ZONE_LEFT -> {
                val edge = (zones[ZONE_CENTER] + zones[ZONE_RIGHT]).filter { present(it) }
                    .mapNotNull { t[it] }.minOrNull()
                if (edge != null) edge - left - margin else width - left
            }
            ZONE_RIGHT -> {
                val edge = (zones[ZONE_LEFT] + zones[ZONE_CENTER]).filter { present(it) }
                    .mapNotNull { m -> t[m]?.plus(widthOf(m)) }.maxOrNull()
                if (edge != null) left + module.width - edge - margin else left + module.width
            }
            else -> return
        }
        val max = (avail - overhead).toInt().coerceAtLeast(act.dp(60))
        if (tv.maxWidth != max) post { tv.maxWidth = max }
    }

    // ---- tray direction ----

    private fun zoneOf(id: String): Int = zones.indexOfFirst { id in it }

    /**
     * The tray's options open toward the middle of the bar, where there is room: a tray in the left (top) zone opens
     * to the right (down), a tray in the right (bottom) zone opens to the left (up). In the centre zone it flips
     * around the clock as before.
     */
    private fun applyTrayDirection(force: Boolean = false) {
        val growLeft = when (zoneOf(MOD_TRAY)) {
            ZONE_LEFT -> false
            ZONE_RIGHT -> true
            else -> {
                val c = zones[ZONE_CENTER]
                val ci = c.indexOf(MOD_CLOCK)
                ci < 0 || c.indexOf(MOD_TRAY) < ci
            }
        }
        if (force || growLeft != trayGrowLeft) {
            trayGrowLeft = growLeft
            act.setOmarchyTrayGrowLeft(growLeft)
        }
    }

    // ---- touch: long-press any module, then slide ----

    private fun moduleAt(x: Float, y: Float): String? {
        for ((id, v) in modules) {
            if (v.visibility == View.GONE || v.width == 0 || v.height == 0) continue
            val l = v.left + v.translationX
            val t = v.top + v.translationY
            if (x >= l && x <= l + v.width && y >= t && y <= t + v.height) return id
        }
        return null
    }

    private fun cancelPending() {
        removeCallbacks(longPress)
        removeCallbacks(dockLongPress)
        pendingId = null
        dockPending = false
    }

    private fun superDispatch(ev: MotionEvent): Boolean = super.dispatchTouchEvent(ev)

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                cancelPending()
                downTime = ev.downTime
                downX = ev.x
                downY = ev.y
                lastX = ev.x
                lastY = ev.y
                pendingId = moduleAt(ev.x, ev.y)
                val delay = ViewConfiguration.getLongPressTimeout().toLong()
                if (act.barLocked()) {
                    // Locked: no module drag and no dock drag. Taps still reach the modules.
                    pendingId = null
                    dockPending = false
                } else if (pendingId != null) {
                    postDelayed(longPress, delay)
                } else {
                    // empty part of the bar: a long press lifts the whole bar so it can be docked to an edge
                    dockPending = true
                    postDelayed(dockLongPress, delay + 150L)
                }
            }
            MotionEvent.ACTION_MOVE -> {
                lastX = ev.x
                lastY = ev.y
                if (dockDragging) {
                    moveDockDrag(ev.rawX, ev.rawY)
                    return true
                }
                if (dragId != null) {
                    moveDrag(along(ev))
                    return true
                }
                if ((pendingId != null || dockPending) &&
                    (abs(ev.x - downX) > slop || abs(ev.y - downY) > slop)
                ) cancelPending()
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                cancelPending()
                if (dockDragging) {
                    finishDockDrag()
                    return true
                }
                if (dragId != null) {
                    finishDrag()
                    return true
                }
            }
            else -> if (dragId != null || dockDragging) return true
        }
        return superDispatch(ev)
    }

    private fun startDrag(id: String) {
        val v = modules[id] ?: return
        pendingId = null
        dragId = id
        dragStartTx = posOf(v)
        dragDownX = if (vertical) lastY else lastX
        parent?.requestDisallowInterceptTouchEvent(true)
        performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        // Tell the children the touch is over so a tap/press on the glyph doesn't also fire.
        val cancel = MotionEvent.obtain(downTime, SystemClock.uptimeMillis(), MotionEvent.ACTION_CANCEL, lastX, lastY, 0)
        superDispatch(cancel)
        cancel.recycle()
        v.animate().cancel()
        v.animate().scaleX(1.08f).scaleY(1.08f).alpha(0.92f).setDuration(120L).start()
        v.translationZ = dp(4)
        activeZone = zoneOf(id)
        overlay.visibility = View.VISIBLE
        overlay.invalidate()
    }

    private fun moveDrag(x: Float) {
        val id = dragId ?: return
        val v = modules[id] ?: return
        val w = sizeOf(v)
        val tx = (dragStartTx + x - dragDownX).coerceIn(0f, (total - w).coerceAtLeast(0f))
        setPos(v, tx)
        val cx = tx + w / 2f
        val mid = total / 2f
        val zone = when {
            abs(cx - mid) <= dp(SNAP_DP) -> ZONE_CENTER
            cx < mid -> ZONE_LEFT
            else -> ZONE_RIGHT
        }
        // Decide the drop position against the layout WITHOUT the dragged module, so the choice
        // doesn't feed back on itself while the others slide around.
        val others = zones.map { l -> l.filter { it != id } }
        val t = targets(others)
        val list = others[zone].toMutableList()
        var idx = 0
        for ((i, m) in list.withIndex()) {
            val left = t[m] ?: continue
            if (left + widthOf(m) / 2f < cx) idx = i + 1
        }
        list.add(idx, id)
        val next = others.mapIndexed { i, l -> if (i == zone) list else l.toMutableList() }
        if (next != zones) {
            zones = next
            performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
            applyTrayDirection()
            place(true)
        }
        activeZone = zone
        overlay.invalidate()
    }

    private fun finishDrag() {
        val id = dragId ?: return
        val v = modules[id]
        dragId = null
        v?.animate()?.scaleX(1f)?.scaleY(1f)?.alpha(1f)?.setDuration(140L)?.start()
        v?.translationZ = 0f
        overlay.visibility = View.GONE
        act.prefs.edit().putString(LAYOUT_KEY, serialize()).apply()
        applyTrayDirection()
        place(true)
    }

    // ---- guide lines ----

    /** Drawn above the bar while a module is lifted: the three zones, the centre line and the module's outline. */
    private inner class GuideOverlay : View(act) {
        private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
        private val fill = Paint().apply { style = Paint.Style.FILL }

        init {
            isClickable = false
            isFocusable = false
        }

        private fun withAlpha(color: Int, a: Int) = (color and 0x00FFFFFF) or (a shl 24)

        override fun onDraw(c: Canvas) {
            val id = dragId ?: return
            val p = act.pal
            val vert = vertical
            val aLen = if (vert) height.toFloat() else width.toFloat()
            val cLen = if (vert) width.toFloat() else height.toFloat()
            val mid = aLen / 2f
            val snap = dp(SNAP_DP)
            val accent = p.cAccent or (0xFF shl 24)

            fun band(a0: Float, a1: Float, paint: Paint) {
                if (vert) c.drawRect(0f, a0, cLen, a1, paint) else c.drawRect(a0, 0f, a1, cLen, paint)
            }
            fun line(a: Float) {
                if (vert) c.drawLine(0f, a, cLen, a, stroke) else c.drawLine(a, 0f, a, cLen, stroke)
            }

            // zone shading: the zone the module would join is lit
            val edges = floatArrayOf(0f, (mid - snap).coerceAtLeast(0f), (mid + snap).coerceAtMost(aLen), aLen)
            for (z in 0..2) {
                fill.color = withAlpha(accent, if (z == activeZone) 0x30 else 0x0E)
                band(edges[z], edges[z + 1], fill)
            }

            // zone dividers (dashed)
            stroke.strokeWidth = dp(1)
            stroke.pathEffect = DashPathEffect(floatArrayOf(dp(4), dp(4)), 0f)
            stroke.color = withAlpha(p.cDim or (0xFF shl 24), 0x99)
            line(edges[1])
            line(edges[2])

            // centre guide: solid and bright while the module is in the centre zone
            if (activeZone == ZONE_CENTER) {
                stroke.pathEffect = null
                stroke.strokeWidth = dp(2)
                stroke.color = accent
            } else {
                stroke.pathEffect = DashPathEffect(floatArrayOf(dp(3), dp(3)), 0f)
                stroke.strokeWidth = dp(1)
                stroke.color = withAlpha(accent, 0xAA)
            }
            line(mid)

            // outline of the lifted module
            val v = modules[id] ?: return
            val s0 = startOf(v)
            stroke.pathEffect = null
            stroke.strokeWidth = dp(1)
            stroke.color = withAlpha(p.cFg or (0xFF shl 24), 0xCC)
            if (vert) {
                c.drawRect(v.left.toFloat() + dp(2), s0, v.right.toFloat() - dp(2), s0 + v.height, stroke)
            } else {
                c.drawRect(s0, v.top.toFloat() + dp(2), s0 + v.width, v.bottom.toFloat() - dp(2), stroke)
            }
        }
    }

    // ---- dock drag: long-press an empty part of the bar, then slide it to the edge you want ----

    private fun startDockDrag() {
        dockPending = false
        dockDragging = true
        dockTarget = act.barDock()
        parent?.requestDisallowInterceptTouchEvent(true)
        performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        val cancel = MotionEvent.obtain(downTime, SystemClock.uptimeMillis(), MotionEvent.ACTION_CANCEL, lastX, lastY, 0)
        superDispatch(cancel)
        cancel.recycle()
        animate().cancel()
        animate().alpha(0.45f).setDuration(120L).start()
        val ov = DockOverlay()
        ov.target = dockTarget
        dockOverlay = ov
        ov.alpha = 0f
        act.findViewById<ViewGroup>(android.R.id.content)?.addView(ov, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        ov.animate().alpha(1f).setDuration(180L).start()
    }

    private fun moveDockDrag(rawX: Float, rawY: Float) {
        val ov = dockOverlay ?: return
        val loc = IntArray(2)
        ov.getLocationOnScreen(loc)
        val x = rawX - loc[0]
        val y = rawY - loc[1]
        val w = ov.width.toFloat()
        val h = ov.height.toFloat()
        // distance to top, bottom, left, right edge: the nearest one is the target
        val d = floatArrayOf(y, h - y, x, w - x)
        var best = 0
        for (i in 1..3) if (d[i] < d[best]) best = i
        if (best != dockTarget) {
            dockTarget = best
            ov.target = best
            performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
            ov.invalidate()
        }
    }

    private fun finishDockDrag() {
        val target = dockTarget
        dockDragging = false
        dockOverlay?.let { ov ->
            ov.animate().cancel()
            ov.animate().alpha(0f).setDuration(180L).withEndAction { (ov.parent as? ViewGroup)?.removeView(ov) }.start()
        }
        dockOverlay = null
        animate().cancel()
        animate().alpha(1f).setDuration(140L).start()
        // Re-parent after this touch event has finished, not in the middle of it.
        if (target != act.barDock()) act.handler.post { act.setBarDock(target) }
    }

    /** Full-screen preview while the bar is lifted: the four edges and a ghost of the bar at the nearest one. */
    private inner class DockOverlay : View(act) {
        // The target edge; changing it glides the highlight and the ghost bar to the new edge.
        var target = DOCK_TOP
            set(v) {
                if (field == v) return
                field = v
                glideToTarget()
            }
        private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
        private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        private val label = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }
        private val strength = floatArrayOf(0f, 0f, 0f, 0f) // how strongly each edge is highlighted (0..1)
        private val ghost = RectF()
        private var labelAlpha = 1f
        private var ready = false
        private var glide: ValueAnimator? = null

        init {
            isClickable = false
            isFocusable = false
        }

        private fun withAlpha(color: Int, a: Int) = (color and 0x00FFFFFF) or (a shl 24)

        /** Where the ghost of the bar sits when docked at [d]. */
        private fun ghostFor(d: Int, out: RectF) {
            val w = width.toFloat()
            val h = height.toFloat()
            val thick = dp(BAR_SIDE_DP)
            val bh = dp(BAR_H_DP)
            when (d) {
                DOCK_TOP -> out.set(dp(12), dp(6), w - dp(12), dp(6) + bh)
                DOCK_BOTTOM -> out.set(dp(12), h - dp(6) - bh, w - dp(12), h - dp(6))
                DOCK_LEFT -> out.set(dp(6), dp(6), dp(6) + thick, h - dp(6))
                else -> out.set(w - dp(6) - thick, dp(6), w - dp(6), h - dp(6))
            }
        }

        private fun glideToTarget() {
            if (!ready) return // first draw snaps to the target
            // Crossfade only: the old edge fades out and the new one fades in. Nothing slides or resizes.
            val fromStrength = strength.copyOf()
            glide?.cancel()
            glide = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = 220L
                interpolator = DecelerateInterpolator(1.4f)
                addUpdateListener {
                    val t = it.animatedValue as Float
                    for (i in 0..3) strength[i] = fromStrength[i] + ((if (i == target) 1f else 0f) - fromStrength[i]) * t
                    labelAlpha = 0.25f + 0.75f * t
                    invalidate()
                }
                start()
            }
        }

        override fun onDetachedFromWindow() {
            glide?.cancel()
            super.onDetachedFromWindow()
        }

        override fun onDraw(c: Canvas) {
            val p = act.pal
            val accent = p.cAccent or (0xFF shl 24)
            val w = width.toFloat()
            val h = height.toFloat()
            val strip = dp(56)
            if (!ready && width > 0) {
                ready = true
                for (i in 0..3) strength[i] = if (i == target) 1f else 0f
            }

            for (d in 0..3) {
                fill.color = withAlpha(accent, 0x14 + ((0x50 - 0x14) * strength[d]).toInt())
                when (d) {
                    DOCK_TOP -> c.drawRect(0f, 0f, w, strip, fill)
                    DOCK_BOTTOM -> c.drawRect(0f, h - strip, w, h, fill)
                    DOCK_LEFT -> c.drawRect(0f, 0f, strip, h, fill)
                    else -> c.drawRect(w - strip, 0f, w, h, fill)
                }
            }

            // ghost of the bar at each edge, faded in or out by how strongly that edge is selected
            stroke.strokeWidth = dp(2)
            for (d in 0..3) {
                if (strength[d] <= 0.01f) continue
                ghostFor(d, ghost)
                fill.color = withAlpha(accent, (0x22 * strength[d]).toInt())
                c.drawRect(ghost, fill)
                stroke.color = withAlpha(accent, (0xFF * strength[d]).toInt())
                c.drawRect(ghost, stroke)
            }

            label.color = withAlpha(accent, (0xFF * labelAlpha).toInt())
            label.textSize = dp(14)
            c.drawText("dock ${dockName(target)}", w / 2f, h / 2f, label)
        }
    }
}
