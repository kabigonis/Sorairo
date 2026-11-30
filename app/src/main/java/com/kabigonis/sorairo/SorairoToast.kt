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

/** The launcher activity while it is on screen, so messages from services can use the themed toast too. */
internal var liveActivity: MainActivity? = null

private var currentToast: TextView? = null

/**
 * Themed replacement for Toast.makeText(...).show(): a small square box in the theme colours and font that fades in
 * and out above everything else. Falls back to the system toast when the launcher is not on screen.
 */
internal fun sorairoToast(context: Context, message: CharSequence, length: Int = Toast.LENGTH_SHORT) {
    Handler(Looper.getMainLooper()).post {
        val activity = (context as? MainActivity)?.takeIf { !it.isFinishing && !it.isDestroyed } ?: liveActivity
        if (activity == null) Toast.makeText(context.applicationContext, message, length).show()
        else activity.showThemedToast(message, length)
    }
}

internal fun MainActivity.showThemedToast(message: CharSequence, length: Int) {
    val host = findViewById<ViewGroup>(android.R.id.content) ?: return
    val p = pal
    currentToast?.let { old ->
        old.animate().cancel()
        (old.parent as? ViewGroup)?.removeView(old)
    }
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
        bottomMargin = dp(56)
    })
    currentToast = view
    val hold = if (length == Toast.LENGTH_LONG) 3500L else 2000L
    view.animate().alpha(1f).setDuration(160L).withEndAction {
        view.animate().alpha(0f).setStartDelay(hold).setDuration(240L).withEndAction {
            (view.parent as? ViewGroup)?.removeView(view)
            if (currentToast === view) currentToast = null
        }.start()
    }.start()
}
