package com.kabigonis.sorairo

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.view.View
import kotlin.math.cos
import kotlin.math.sin

/** Omarchy-style arc gauge: ~270 degree arc, ticks, animated sweep, big value, unit and label. */
class SpeedGaugeView(
    context: Context,
    private val label: String,
    private val cTrack: Int,
    private val cArc: Int,
    private val cText: Int,
    private val cDim: Int,
    private val face: Typeface
) : View(context) {
    private var shown = 0.0
    private var animator: ValueAnimator? = null
    private val density = resources.displayMetrics.density
    private val track = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; color = cTrack }
    private val arc = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; color = cArc }
    private val tick = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; color = cDim }
    private val needle = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; color = cArc }
    private val big = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = cText; textAlign = Paint.Align.CENTER; typeface = Typeface.create(face, Typeface.BOLD) }
    private val small = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = cDim; textAlign = Paint.Align.CENTER; typeface = face }
    private val rect = RectF()

    /** Moves the needle and number to [mbps] with a short animation. */
    fun setSpeed(mbps: Double, animate: Boolean = true) {
        animator?.cancel()
        val from = shown
        if (!animate || from == mbps) {
            shown = mbps
            invalidate()
            return
        }
        animator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 220L
            addUpdateListener {
                val t = it.animatedValue as Float
                shown = from + (mbps - from) * t
                invalidate()
            }
            start()
        }
    }

    override fun onDetachedFromWindow() {
        animator?.cancel()
        super.onDetachedFromWindow()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec)
        setMeasuredDimension(w, (w * 0.92f).toInt())
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val size = minOf(w, height / 0.92f)
        val cx = w / 2f
        val stroke = size * 0.022f
        val r = size * 0.42f
        val cy = r + stroke * 3
        track.strokeWidth = stroke * 0.6f
        arc.strokeWidth = stroke
        tick.strokeWidth = maxOf(1f, density)
        needle.strokeWidth = stroke * 0.8f
        rect.set(cx - r, cy - r, cx + r, cy + r)
        canvas.drawArc(rect, GAUGE_START_DEG, GAUGE_SWEEP_DEG, false, track)
        val sweep = gaugeSweepDeg(shown)
        if (sweep > 0.5f) canvas.drawArc(rect, GAUGE_START_DEG, sweep, false, arc)

        // tick marks just outside the arc, every 5th one longer
        val n = 40
        for (i in 0..n) {
            val a = Math.toRadians((GAUGE_START_DEG + GAUGE_SWEEP_DEG * i / n).toDouble())
            val long = i % 5 == 0
            val r1 = r + stroke * 2.2f
            val r2 = r1 + if (long) stroke * 2.6f else stroke * 1.4f
            canvas.drawLine(
                cx + (r1 * cos(a)).toFloat(), cy + (r1 * sin(a)).toFloat(),
                cx + (r2 * cos(a)).toFloat(), cy + (r2 * sin(a)).toFloat(), tick
            )
        }

        // needle: a short line inside the arc pointing at the current value
        val na = Math.toRadians((GAUGE_START_DEG + sweep).toDouble())
        val n1 = r * 0.62f
        val n2 = r * 0.88f
        canvas.drawLine(
            cx + (n1 * cos(na)).toFloat(), cy + (n1 * sin(na)).toFloat(),
            cx + (n2 * cos(na)).toFloat(), cy + (n2 * sin(na)).toFloat(), needle
        )

        big.textSize = size * 0.14f
        small.textSize = size * 0.058f
        canvas.drawText(formatMbps(shown), cx, cy + big.textSize * 0.35f, big)
        canvas.drawText("Mbps", cx, cy + big.textSize * 0.35f + small.textSize * 1.5f, small)
        canvas.drawText(label, cx, cy + r + stroke * 3f + small.textSize * 1.2f, small)
    }
}

/** Small speedometer glyph for the Wi-Fi panel header. */
class SpeedoIconView(context: Context, color: Int) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        this.color = color
    }
    private val rect = RectF()

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        val s = minOf(w, h)
        paint.strokeWidth = s * 0.09f
        val cx = w / 2f
        val cy = h / 2f
        val r = s * 0.40f
        rect.set(cx - r, cy - r, cx + r, cy + r)
        canvas.drawArc(rect, GAUGE_START_DEG, GAUGE_SWEEP_DEG, false, paint)
        val a = Math.toRadians(-50.0)
        canvas.drawLine(cx, cy, cx + (r * 0.8f * cos(a)).toFloat(), cy + (r * 0.8f * sin(a)).toFloat(), paint)
    }
}
