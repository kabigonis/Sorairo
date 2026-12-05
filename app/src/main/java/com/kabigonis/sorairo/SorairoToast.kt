package com.kabigonis.sorairo

import android.content.Context
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.TextView
import android.widget.Toast

/** The launcher activity while it is on screen, so messages from services can use the themed popup too. */
internal var liveActivity: MainActivity? = null

private val toastHandler = Handler(Looper.getMainLooper())
private var currentToast: TextView? = null
private var hideToast: Runnable? = null

/**
 * Themed replacement for Toast.makeText(...).show(): a small square box in the theme colours and font, at the bottom
 * centre where the system toast used to be. The timing uses plain timers (not animator delays), so it still shows for
 * the full time when the device has animations turned off. Falls back to the system toast when the launcher is not
 * on screen. Safe to call from any thread.
 */
internal fun sorairoToast(context: Context, message: CharSequence, length: Int = Toast.LENGTH_SHORT) {
    toastHandler.post {
        val activity = (context as? MainActivity)?.takeIf { !it.isFinishing && !it.isDestroyed } ?: liveActivity
        if (activity == null) Toast.makeText(context.applicationContext, message, length).show()
        else activity.showThemedToast(message, length)
    }
}

private fun removeToast(view: TextView) {
    view.animate().cancel()
    (view.parent as? ViewGroup)?.removeView(view)
    if (currentToast === view) currentToast = null
}

internal fun MainActivity.showThemedToast(message: CharSequence, length: Int) {
    val host = findViewById<ViewGroup>(android.R.id.content) ?: return
    val p = pal
    hideToast?.let { toastHandler.removeCallbacks(it) }
    hideToast = null
    currentToast?.let { removeToast(it) }
    val view = txt(12f, p.cFg, message).apply {
        setPadding(dp(14), dp(9), dp(14), dp(9))
        maxWidth = (resources.displayMetrics.widthPixels * 0.7f).toInt()
        background = GradientDrawable().apply {
            setColor(p.cBg)
            setStroke(dp(1), p.cAccent)
            cornerRadius = 0f
        }
        elevation = dp(8).toFloat()
        alpha = 0f
    }
    host.addView(view, FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply {
        bottomMargin = dp(64)
    })
    view.bringToFront()
    currentToast = view
    view.animate().alpha(1f).setDuration(160L).start()
    val hide = Runnable {
        view.animate().alpha(0f).setDuration(240L).start()
        toastHandler.postDelayed({ removeToast(view) }, 300L)
    }
    hideToast = hide
    toastHandler.postDelayed(hide, if (length == Toast.LENGTH_LONG) 3500L else 2200L)
}
