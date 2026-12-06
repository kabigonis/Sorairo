package com.kabigonis.sorairo

import android.animation.ValueAnimator
import android.content.Intent
import android.graphics.Rect
import android.os.Build
import kotlin.math.abs
import android.view.animation.DecelerateInterpolator
import android.graphics.Color
import android.graphics.Typeface
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.TextStyle
import java.time.temporal.WeekFields
import java.util.Locale

// Omarchy-style calendar popup. Opens when the normal top-bar clock is tapped.
// It is deliberately separate from the Dynamic Island (the island replaces the clock when enabled).

/** First cell of a 6-row month grid: the start of the week that contains the 1st. */
internal fun calendarGridStart(month: YearMonth, firstDow: DayOfWeek): LocalDate {
    val first = month.atDay(1)
    val offset = (first.dayOfWeek.value - firstDow.value + 7) % 7
    return first.minusDays(offset.toLong())
}

/** How far through the year [d] is, as a whole percent (Nov 22 of a non-leap year is 89). */
internal fun yearProgressPercent(d: LocalDate): Int =
    (d.dayOfYear * 100f / d.lengthOfYear()).toInt().coerceIn(0, 100)

/**
 * Pins a dialog under the top bar like the Omarchy popups: [horizontal] is Gravity.CENTER_HORIZONTAL
 * (calendar, under the clock) or Gravity.END (battery, under the status icons). No screen dimming.
 */
internal fun MainActivity.anchorDialogToTop(
    dialog: AlertDialog?,
    horizontal: Int,
    sideMarginPx: Int = 0,
    panelWidth: Int = 0,
    anchor: View? = null,
    pinBottomOnSides: Boolean = false
) {
    if (dialog == null) return
    val w = dialog.window ?: return
    // Lay the popup out against the physical screen, not the inset-adjusted frame. Otherwise it rides
    // down with the system status bar when the user pulls the Android quick-settings shade.
    WindowCompat.setDecorFitsSystemWindows(w, false)
    w.addFlags(WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS)
    w.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
    // The popup moves itself out of the keyboard's way (below). ADJUST_RESIZE (with decor-fits off) makes the system
    // report the keyboard height to this window; ADJUST_NOTHING hides it, which is why the keyboard covered popups.
    w.setSoftInputMode(
        (w.attributes.softInputMode and WindowManager.LayoutParams.SOFT_INPUT_MASK_ADJUST.inv()) or
            WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
    )
    val lp = w.attributes
    val dock = barDock()
    val root = findViewById<View>(android.R.id.content)
    val rl = IntArray(2)
    root.getLocationOnScreen(rl)
    val rootLeft = rl[0]
    val rootTop = rl[1]
    val rootRight = rl[0] + root.width
    val rootBottom = rl[1] + root.height
    val margin = dp(8)
    var imeH = imeBottomNow
    var slideX = 0f
    var slideY = -dp(10).toFloat()
    var refit: ((Int, Int) -> Unit)? = null
    if (dock == DOCK_TOP) {
        lp.y = barBottomY()
        if (anchor != null && panelWidth > 0) {
            // centred under the icon that opened it, kept on screen
            w.setGravity(Gravity.TOP or Gravity.START)
            val loc = IntArray(2)
            anchor.getLocationOnScreen(loc)
            val screenW = resources.displayMetrics.widthPixels
            val cx = loc[0] + anchor.width / 2
            lp.x = (cx - panelWidth / 2).coerceIn(dp(8), maxOf(dp(8), screenW - panelWidth - dp(8)))
        } else {
            w.setGravity(Gravity.TOP or horizontal)
            if (horizontal == Gravity.END) lp.x = sideMarginPx
        }
        // keep clear of the keyboard: move up until it fits
        val baseY = lp.y
        refit = { _, ph -> lp.y = minOf(baseY, rootBottom - imeH - ph - margin).coerceAtLeast(margin) }
    } else {
        // Bar docked at the bottom or a side. The popup is placed exactly on the first frame (no jump), and if it
        // does not fit it is moved up until it does. Later size changes glide (see the move animation below).
        val rect = barRect()
        val a = anchor ?: (if (clockInitialized) clock else null)
        val al = IntArray(2)
        val haveA = a != null && a.isShown
        if (haveA) a!!.getLocationOnScreen(al)
        val gap = dp(10)
        if (dock == DOCK_BOTTOM) {
            // Pinned by its bottom edge just above the bar, so a popup that changes height (World Clock: clocks <->
            // globe) simply grows upward and never needs to be re-positioned. The keyboard pushes it up.
            w.setGravity(Gravity.BOTTOM or Gravity.START)
            val displayH = if (Build.VERSION.SDK_INT >= 30) {
                windowManager.maximumWindowMetrics.bounds.height()
            } else {
                resources.displayMetrics.heightPixels
            }
            val baseBottom = displayH - ((rect?.top ?: (rootBottom - dp(BAR_H_DP))) - gap)
            val place = { pw: Int, _: Int ->
                val x = when {
                    anchor != null && panelWidth > 0 && haveA -> al[0] + anchor.width / 2 - pw / 2
                    horizontal == Gravity.END -> rootRight - pw - sideMarginPx
                    else -> rootLeft + (root.width - pw) / 2
                }
                lp.x = x.coerceIn(margin, maxOf(margin, rootRight - pw - margin))
                lp.y = maxOf(baseBottom, imeH + margin)
            }
            val decor0 = w.decorView
            val wSpec = if (lp.width > 0) View.MeasureSpec.makeMeasureSpec(lp.width, View.MeasureSpec.EXACTLY)
            else View.MeasureSpec.makeMeasureSpec(maxOf(0, root.width - 2 * margin), View.MeasureSpec.AT_MOST)
            decor0.measure(wSpec, View.MeasureSpec.makeMeasureSpec(maxOf(0, root.height - 2 * margin), View.MeasureSpec.AT_MOST))
            place(decor0.measuredWidth, decor0.measuredHeight)
            refit = place
            slideY = dp(10).toFloat()
        } else if (pinBottomOnSides) {
            // Left/right bar: sits at the bottom corner of the workspace next to the bar (like the bottom of the terminal
            // window), so a popup that grows (search list) simply grows upward and the keyboard only lifts it.
            w.setGravity(Gravity.BOTTOM or Gravity.START)
            val displayH = if (Build.VERSION.SDK_INT >= 30) {
                windowManager.maximumWindowMetrics.bounds.height()
            } else {
                resources.displayMetrics.heightPixels
            }
            val stableBottom = ViewCompat.getRootWindowInsets(root)
                ?.getInsetsIgnoringVisibility(WindowInsetsCompat.Type.systemBars())?.bottom ?: 0
            val baseBottom = (displayH - rootBottom) + stableBottom + dp(12)
            val place = { pw: Int, _: Int ->
                val x = if (dock == DOCK_LEFT) {
                    (rect?.right ?: dp(BAR_SIDE_DP)) + gap
                } else {
                    (rect?.left ?: (rootRight - dp(BAR_SIDE_DP))) - pw - gap
                }
                lp.x = x.coerceIn(margin, maxOf(margin, rootRight - pw - margin))
                lp.y = maxOf(baseBottom, imeH + margin)
            }
            val decor0 = w.decorView
            val wSpec = if (lp.width > 0) View.MeasureSpec.makeMeasureSpec(lp.width, View.MeasureSpec.EXACTLY)
            else View.MeasureSpec.makeMeasureSpec(maxOf(0, root.width - 2 * margin), View.MeasureSpec.AT_MOST)
            decor0.measure(wSpec, View.MeasureSpec.makeMeasureSpec(maxOf(0, root.height - 2 * margin), View.MeasureSpec.AT_MOST))
            place(decor0.measuredWidth, decor0.measuredHeight)
            refit = place
            slideX = if (dock == DOCK_LEFT) -dp(10).toFloat() else dp(10).toFloat()
            slideY = 0f
        } else {
            w.setGravity(Gravity.TOP or Gravity.START)
            val place = { pw: Int, ph: Int ->
                val x = if (dock == DOCK_LEFT) {
                    (rect?.right ?: dp(BAR_SIDE_DP)) + gap
                } else {
                    (rect?.left ?: (rootRight - dp(BAR_SIDE_DP))) - pw - gap
                }
                // level with the icon that opened it; moved up if it would run off the screen
                val y = if (haveA) al[1] - dp(6) else (rect?.top ?: margin)
                lp.x = x.coerceIn(margin, maxOf(margin, rootRight - pw - margin))
                lp.y = y.coerceIn(rootTop + margin, maxOf(rootTop + margin, rootBottom - imeH - ph - margin))
            }
            val decor0 = w.decorView
            val wSpec = if (lp.width > 0) View.MeasureSpec.makeMeasureSpec(lp.width, View.MeasureSpec.EXACTLY)
            else View.MeasureSpec.makeMeasureSpec(maxOf(0, root.width - 2 * margin), View.MeasureSpec.AT_MOST)
            decor0.measure(wSpec, View.MeasureSpec.makeMeasureSpec(maxOf(0, root.height - 2 * margin), View.MeasureSpec.AT_MOST))
            place(decor0.measuredWidth, decor0.measuredHeight)
            refit = place
            slideX = if (dock == DOCK_LEFT) -dp(10).toFloat() else dp(10).toFloat()
            slideY = 0f
        }
    }
    lp.dimAmount = 0f
    w.attributes = lp
    // Ignore the initial focus transition while the dialog is being shown. Some Android
    // builds report a transient focus loss before the popup has ever acquired focus; closing
    // here makes the panel appear to never open. Once it has held focus, later loss dismisses it.
    var hasReceivedFocus = false
    w.decorView.viewTreeObserver.addOnWindowFocusChangeListener { hasFocus ->
        if (hasFocus) {
            hasReceivedFocus = true
        } else if (hasReceivedFocus && dialog.isShowing) {
            dialog.dismiss()
        }
    }
    // short slide-and-fade in, like the Omarchy popups
    val decor = w.decorView
    decor.alpha = 0f
    decor.translationX = slideX
    decor.translationY = slideY
    decor.animate().alpha(1f).translationX(0f).translationY(0f).setDuration(170).start()
    // If the real size turns out different from the measured one (or changes later, e.g. a list swapping for a
    // globe), or the keyboard comes or goes, fit the popup again.
    val fitState = PopupFitState()
    fitStates[dialog] = fitState
    var moveAnim: ValueAnimator? = null
    var lastTargetY = lp.y
    val applyFit: () -> Unit = {
        val fit = refit
        if (fit != null && dialog.isShowing && decor.width > 0 && decor.height > 0) {
            val ox = lp.x
            val curY = lp.y // may be mid-glide
            // while the window animates to a new size, fit against the size it is heading to
            val ph = if (fitState.hintH > 0) fitState.hintH else decor.height
            fit(decor.width, ph)
            val ty = lp.y
            lp.y = curY
            if (lp.x != ox) w.attributes = lp
            if (abs(ty - lastTargetY) >= dp(3)) {
                // glide to the new position instead of jumping; only restarted when the target really changes
                lastTargetY = ty
                moveAnim?.cancel()
                moveAnim = ValueAnimator.ofInt(curY, ty).apply {
                    duration = 220L
                    interpolator = DecelerateInterpolator(1.5f)
                    addUpdateListener {
                        if (dialog.isShowing) {
                            lp.y = it.animatedValue as Int
                            w.attributes = lp
                        }
                    }
                    start()
                }
            }
        }
    }
    fitState.refit = applyFit
    if (refit != null) {
        var lastW = -1
        var lastH = -1
        decor.viewTreeObserver.addOnGlobalLayoutListener {
            // ignore 1-2px size wobble so a popup can never chase its own tail
            if (abs(decor.width - lastW) > dp(2) || abs(decor.height - lastH) > dp(2)) {
                lastW = decor.width
                lastH = decor.height
                applyFit()
            }
        }
        // The keyboard height: from the window insets, or (if this build does not report them to a popup) from how
        // much of the display the visible frame has lost. Checked a few times a second so it never depends on a
        // callback firing.
        val visible = Rect()
        val displayH = if (Build.VERSION.SDK_INT >= 30) {
            windowManager.maximumWindowMetrics.bounds.height()
        } else {
            resources.displayMetrics.heightPixels
        }
        val readIme: () -> Int = {
            val fromInsets = ViewCompat.getRootWindowInsets(decor)?.getInsets(WindowInsetsCompat.Type.ime())?.bottom ?: 0
            decor.getWindowVisibleDisplayFrame(visible)
            val lost = displayH - visible.bottom
            if (fromInsets > 0) fromInsets else if (lost > dp(120)) lost else 0
        }
        // Keyboard height changes of a few px are measurement noise, not a real change: ignore them (a 1px flicker
        // here re-fitted the popup twice a second and made it shiver). Opening and closing always pass through.
        // While the keyboard animates, the popup follows it frame by frame (below); the slower polling must not fight that.
        var imeFollowing = false
        val setIme: (Int) -> Unit = { reading ->
            val h = maxOf(reading, imeBottomNow)
            if (h > dp(100)) lastImeHeight = h
            if (imeFollowing || fitState.hintActive) {
                // ignore: the animation callback is driving the position
            } else if ((h == 0) != (imeH == 0) || abs(h - imeH) >= dp(8)) {
                imeH = h
                applyFit()
            }
        }
        fitState.settle = { setIme(readIme()) }
        fitState.applyIme = { h ->
            if (h != imeH) {
                imeH = h
                applyFit()
            }
        }
        val poll = object : Runnable {
            override fun run() {
                if (!dialog.isShowing) return
                setIme(readIme())
                decor.postDelayed(this, 80L)
            }
        }
        decor.postDelayed(poll, 120L)
        // Move with the keyboard itself instead of trailing it: every animation frame places the popup directly
        // (no separate glide), so it rises and falls in step with the keyboard.
        ViewCompat.setWindowInsetsAnimationCallback(
            decor,
            object : androidx.core.view.WindowInsetsAnimationCompat.Callback(
                androidx.core.view.WindowInsetsAnimationCompat.Callback.DISPATCH_MODE_CONTINUE_ON_SUBTREE
            ) {
                override fun onPrepare(animation: androidx.core.view.WindowInsetsAnimationCompat) {
                    if (animation.typeMask and WindowInsetsCompat.Type.ime() != 0) imeFollowing = true
                }

                override fun onProgress(
                    insets: WindowInsetsCompat,
                    runningAnimations: MutableList<androidx.core.view.WindowInsetsAnimationCompat>
                ): WindowInsetsCompat {
                    val fit = refit
                    if (imeFollowing && !fitState.hintActive && fit != null && dialog.isShowing &&
                        decor.width > 0 && decor.height > 0
                    ) {
                        // never lower than the height the popup is already heading for, so it does not step back down
                        imeH = maxOf(insets.getInsets(WindowInsetsCompat.Type.ime()).bottom, imeBottomNow, fitState.imeHint)
                        val ph = if (fitState.hintH > 0) fitState.hintH else decor.height
                        moveAnim?.cancel()
                        fit(decor.width, ph)
                        lastTargetY = lp.y
                        w.attributes = lp
                    }
                    return insets
                }

                override fun onEnd(animation: androidx.core.view.WindowInsetsAnimationCompat) {
                    if (animation.typeMask and WindowInsetsCompat.Type.ime() != 0) {
                        imeFollowing = false
                        fitState.imeHint = 0
                        fitState.hintActive = false
                        setIme(readIme())
                    }
                }
            }
        )
        ViewCompat.setOnApplyWindowInsetsListener(decor) { _, insets ->
            // Use the same combined reading as the poll. Reading only the insets here made the two disagree on builds
            // that report 0 to a popup, and they overwrote each other's value (the popup bobbed up and down).
            val fromInsets = insets.getInsets(WindowInsetsCompat.Type.ime()).bottom
            decor.getWindowVisibleDisplayFrame(visible)
            val lost = displayH - visible.bottom
            setIme(if (fromInsets > 0) fromInsets else if (lost > dp(120)) lost else 0)
            insets
        }
    }
}

/** Per-popup fit state: [hintH] is the height the popup is animating to (0 = use its real height). */
private class PopupFitState {
    var hintH = 0
    var refit: (() -> Unit)? = null
    /** Keyboard height the popup is already heading for (0 = none), set before the keyboard actually starts. */
    var imeHint = 0
    var applyIme: ((Int) -> Unit)? = null
    /** True from a keyboard hint until the keyboard animation has finished: the glide owns the position meanwhile. */
    var hintActive = false
    var settle: (() -> Unit)? = null
}

private val fitStates = java.util.WeakHashMap<AlertDialog, PopupFitState>()

/** Tells the popup the height it is about to animate to, so it is positioned for that size at once. */
internal fun setPopupHeightHint(dialog: AlertDialog?, h: Int) {
    val st = fitStates[dialog ?: return] ?: return
    st.hintH = h
    st.refit?.invoke()
}

/**
 * Starts moving the popup out of the keyboard's way *now*, in one glide, instead of waiting for the keyboard to start
 * and then trailing it. Call with [show] = true right before a text field in the popup asks for the keyboard and with
 * false when the keyboard is dismissed.
 */
internal fun MainActivity.setPopupKeyboardHint(dialog: AlertDialog?, show: Boolean) {
    val st = fitStates[dialog ?: return] ?: return
    val h = if (show) {
        if (lastImeHeight > 0) lastImeHeight else (resources.displayMetrics.heightPixels * 0.42f).toInt()
    } else {
        0
    }
    st.imeHint = h
    st.hintActive = true
    st.applyIme?.invoke(h)
    // Safety: if no keyboard animation follows, hand the position back after a moment.
    dialog?.window?.decorView?.postDelayed({
        if (st.hintActive) {
            st.hintActive = false
            st.settle?.invoke()
        }
    }, 900L)
}

internal fun MainActivity.showCalendarPopup() {
    dismissActivePopup()
    val p = pal
    val loc = Locale.getDefault()
    val today = LocalDate.now()
    val wf = WeekFields.of(loc)
    var shown = YearMonth.from(today)

    val root = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(18), dp(16), dp(18), dp(12))
        background = box(p.cBg or (0xFF shl 24), p.cBlue)
    }

    // Big "November 22" header with the calendar icon (display only).
    val head = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER
    }
    head.addView(CalendarIconView(this, p.cBlue), LinearLayout.LayoutParams(dp(34), dp(34)).apply { marginEnd = dp(12) })
    head.addView(
        txt(32f, p.cBlue, today.month.getDisplayName(TextStyle.FULL, loc) + " " + today.dayOfMonth)
            .apply { setTypeface(typeface, Typeface.BOLD) }
    )
    root.addView(head, LinearLayout.LayoutParams(-1, -2))

    // Year progress bar.
    val pct = yearProgressPercent(today)
    val prog = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(0, dp(12), 0, dp(10))
    }
    prog.addView(txt(11f, p.cDim, today.year.toString()).apply { setPadding(0, 0, dp(12), 0) })
    val bar = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
    bar.addView(View(this).apply { setBackgroundColor(p.cBlue) }, LinearLayout.LayoutParams(0, dp(5), pct.toFloat()))
    bar.addView(
        View(this).apply { setBackgroundColor(p.cDim and 0x00FFFFFF or (0x55 shl 24)) },
        LinearLayout.LayoutParams(0, dp(5), (100 - pct).toFloat())
    )
    prog.addView(bar, LinearLayout.LayoutParams(0, dp(5), 1f))
    prog.addView(txt(11f, p.cDim, "$pct%").apply { setPadding(dp(12), 0, 0, 0) })
    root.addView(prog, LinearLayout.LayoutParams(-1, -2))

    // Month grid.
    val grid = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    root.addView(grid, LinearLayout.LayoutParams(-1, -2))
    val monthLabel = txt(11f, p.cDim, "").apply { gravity = Gravity.CENTER }

    fun cell(text: String, color: Int, size: Float, weight: Float, h: Int = 38): TextView =
        txt(size, color, text).apply {
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(0, dp(h), weight)
        }

    fun render(dir: Int = 0) {
        grid.removeAllViews()
        monthLabel.text = (shown.month.getDisplayName(TextStyle.FULL, loc) + " " + shown.year).uppercase(loc)
        val hdr = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        hdr.addView(cell("W", p.cDim, 11f, 0.8f, 26))
        hdr.addView(View(this), LinearLayout.LayoutParams(dp(1), dp(26)))
        for (i in 0..6) {
            val name = wf.firstDayOfWeek.plus(i.toLong()).getDisplayName(TextStyle.SHORT, loc).uppercase(loc).take(3)
            hdr.addView(cell(name, p.cDim, 11f, 1f, 26))
        }
        grid.addView(hdr, LinearLayout.LayoutParams(-1, -2))
        val start = calendarGridStart(shown, wf.firstDayOfWeek)
        for (r in 0 until 6) {
            val rowStart = start.plusDays(r * 7L)
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            row.addView(cell(rowStart.get(wf.weekOfYear()).toString(), p.cDim and 0x00FFFFFF or (0xAA shl 24), 11f, 0.8f))
            // thin divider between the week numbers and the dates
            row.addView(
                View(this).apply { setBackgroundColor(p.cDim and 0x00FFFFFF or (0x55 shl 24)) },
                LinearLayout.LayoutParams(dp(1), dp(24)).apply { gravity = Gravity.CENTER_VERTICAL }
            )
            for (c in 0 until 7) {
                val d = rowStart.plusDays(c.toLong())
                val inMonth = YearMonth.from(d) == shown
                val weekend = d.dayOfWeek == DayOfWeek.SATURDAY || d.dayOfWeek == DayOfWeek.SUNDAY
                val color = when {
                    !inMonth -> p.cDim and 0x00FFFFFF or (0x80 shl 24)
                    weekend -> p.cFg and 0x00FFFFFF or (0xB4 shl 24)
                    else -> p.cFg
                }
                row.addView(cell(d.dayOfMonth.toString(), color, 16f, 1f).apply {
                    if (d == today) background = box(Color.TRANSPARENT, p.cBlue)
                })
            }
            grid.addView(row, LinearLayout.LayoutParams(-1, -2))
        }
        if (dir != 0) {
            grid.alpha = 0f
            grid.translationX = dir * dp(24).toFloat()
            grid.animate().alpha(1f).translationX(0f).setDuration(180).start()
        }
    }

    val footer = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(0, dp(6), 0, 0)
    }
    val prev = txt(20f, p.cDim, "\u2039").apply {
        setPadding(dp(14), dp(4), dp(14), dp(4))
        setOnClickListener { shown = shown.minusMonths(1); render(-1) }
    }
    val next = txt(20f, p.cDim, "\u203A").apply {
        setPadding(dp(14), dp(4), dp(14), dp(4))
        setOnClickListener { shown = shown.plusMonths(1); render(1) }
    }
    monthLabel.setOnClickListener { shown = YearMonth.from(today); render(0) }
    footer.addView(prev)
    footer.addView(monthLabel, LinearLayout.LayoutParams(0, -2, 1f))
    footer.addView(next)
    root.addView(footer, LinearLayout.LayoutParams(-1, -2))
    render()

    val dialog = AlertDialog.Builder(this).create().apply {
        setView(root)
        // Activity handles outside taps so tapping the clock once closes this popup.
        setCanceledOnTouchOutside(false)
        setOnDismissListener {
            (clock as? ClockView)?.setActive(false)
            if (activePopup === this) {
                activePopup = null
                activePopupKind = null
            }
        }
        show()
        window?.setBackgroundDrawableResource(android.R.color.transparent)
        window?.setLayout(minOf(resources.displayMetrics.widthPixels - dp(40), dp(480)), -2)
    }
    activePopup = dialog
    activePopupKind = BarKind.CALENDAR
    (clock as? ClockView)?.setActive(true)
    anchorDialogToTop(dialog, Gravity.CENTER_HORIZONTAL)
    installOutsideTapRouter(dialog, null)
}
