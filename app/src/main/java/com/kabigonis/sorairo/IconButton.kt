package com.kabigonis.sorairo

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.view.View
import android.view.animation.LinearInterpolator

/** Shuffle, refresh and close, drawn so they are the same size whatever the chosen font has. */
internal class IconButton(context: Context, private val kind: Kind, color: Int) : View(context) {
    enum class Kind { SHUFFLE, REFRESH, CLOSE }

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.SQUARE
        this.color = color
    }
    private var angle = 0f
    private var spinner: ValueAnimator? = null
    private var stopping = false

    /** Stopping waits for the turn in progress, so even an instant refresh is seen to spin. */
    fun spin(on: Boolean) {
        stopping = !on
        if (!on || spinner != null) return
        spinner = ValueAnimator.ofFloat(0f, 360f).apply {
            duration = 600L
            repeatCount = ValueAnimator.INFINITE
            interpolator = LinearInterpolator()
            addUpdateListener { angle = it.animatedValue as Float; invalidate() }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationRepeat(animation: Animator) {
                    if (stopping) halt()
                }
            })
            start()
        }
    }

    private fun halt() {
        spinner?.cancel()
        spinner = null
        angle = 0f
        invalidate()
    }

    override fun onDetachedFromWindow() {
        halt()
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        val s = minOf(width, height) * 0.42f
        paint.strokeWidth = s * 0.09f
        canvas.translate((width - s) / 2f, (height - s) / 2f)
        fun line(x1: Float, y1: Float, x2: Float, y2: Float) =
            canvas.drawLine(x1 * s, y1 * s, x2 * s, y2 * s, paint)
        when (kind) {
            Kind.CLOSE -> {
                line(0.1f, 0.1f, 0.9f, 0.9f)
                line(0.9f, 0.1f, 0.1f, 0.9f)
            }
            Kind.REFRESH -> {
                canvas.rotate(angle, s / 2f, s / 2f)
                canvas.drawArc(0.08f * s, 0.08f * s, 0.92f * s, 0.92f * s, 20f, 300f, false, paint)
                line(0.86f, 0.24f, 0.86f, 0.02f)
                line(0.86f, 0.24f, 0.64f, 0.24f)
            }
            Kind.SHUFFLE -> {
                for (up in listOf(false, true)) {
                    val from = if (up) 0.78f else 0.22f
                    val to = 1f - from
                    val path = Path().apply {
                        moveTo(0f, from * s)
                        lineTo(0.25f * s, from * s)
                        lineTo(0.65f * s, to * s)
                        lineTo(s, to * s)
                    }
                    canvas.drawPath(path, paint)
                    line(1f, to, 0.82f, to - 0.16f)
                    line(1f, to, 0.82f, to + 0.16f)
                }
            }
        }
    }
}
