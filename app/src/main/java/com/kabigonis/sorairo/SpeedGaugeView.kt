package com.kabigonis.sorairo

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.view.View
import kotlin.math.cos
import kotlin.math.sin

private fun gaugeAlpha(color: Int, a: Int) = (color and 0x00FFFFFF) or (a shl 24)

/**
 * Omarchy-style arc gauge: pale thin track, ticks on the INSIDE of the track, a short mint
 * sweep that is always visible at the start, a long tapered white needle, small value text.
 * [cTrack] is only the base colour of the track and ticks; pass the theme foreground.
 */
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
    private val track = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; color = gaugeAlpha(cTrack, 0x88) }
    private val arc = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; color = cArc }
    private val glow = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; color = gaugeAlpha(cArc, 0x40) }
    private val tickLong = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; color = gaugeAlpha(cTrack, 0xE0) }
    private val tickShort = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; color = gaugeAlpha(cTrack, 0x50) }
    private val needle = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
    private val big = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = cText; textAlign = Paint.Align.CENTER; typeface = Typeface.create(face, Typeface.BOLD) }
    private val small = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = gaugeAlpha(cText, 0xB0); textAlign = Paint.Align.CENTER; typeface = face }
    private val cap = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = gaugeAlpha(cText, 0xCC); textAlign = Paint.Align.CENTER; typeface = Typeface.create(face, Typeface.BOLD); letterSpacing = 0.2f }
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
        setMeasuredDimension(w, (w * 0.80f).toInt())
    }

    override fun onDraw(canvas: Canvas) {
        val size = width.toFloat()
        val cx = size / 2f
        val cy = size * 0.46f
        val r = size * 0.36f
        val u = size * 0.014f // base stroke unit
        track.strokeWidth = u * 0.5f
        arc.strokeWidth = u * 1.2f
        glow.strokeWidth = u * 3f
        tickLong.strokeWidth = u * 0.5f
        tickShort.strokeWidth = u * 0.4f
        rect.set(cx - r, cy - r, cx + r, cy + r)
        canvas.drawArc(rect, GAUGE_START_DEG, GAUGE_SWEEP_DEG, false, track)

        // the mint sweep is always at least a small stub, like the reference at 0.0
        val sweep = maxOf(gaugeSweepDeg(shown), 7f)
        canvas.drawArc(rect, GAUGE_START_DEG, sweep, false, glow)
        canvas.drawArc(rect, GAUGE_START_DEG, sweep, false, arc)

        // ticks on the inside of the track, every 5th one long and bright
        val n = 45
        for (i in 0..n) {
            val a = Math.toRadians((GAUGE_START_DEG + GAUGE_SWEEP_DEG * i / n).toDouble())
            val long = i % 5 == 0
            val r1 = r * if (long) 0.84f else 0.89f
            val r2 = r * 0.94f
            canvas.drawLine(
                cx + (r1 * cos(a)).toFloat(), cy + (r1 * sin(a)).toFloat(),
                cx + (r2 * cos(a)).toFloat(), cy + (r2 * sin(a)).toFloat(),
                if (long) tickLong else tickShort
            )
        }

        // needle: long, fades toward the centre, points at the current value
        val na = Math.toRadians((GAUGE_START_DEG + sweep).toDouble())
        val n1 = r * 0.24f
        val n2 = r * 0.78f
        val x1 = cx + (n1 * cos(na)).toFloat()
        val y1 = cy + (n1 * sin(na)).toFloat()
        val x2 = cx + (n2 * cos(na)).toFloat()
        val y2 = cy + (n2 * sin(na)).toFloat()
        needle.strokeWidth = u * 0.9f
        needle.shader = LinearGradient(x1, y1, x2, y2, gaugeAlpha(cText, 0x10), cText, Shader.TileMode.CLAMP)
        canvas.drawLine(x1, y1, x2, y2, needle)

        big.textSize = size * 0.09f
        small.textSize = size * 0.036f
        cap.textSize = size * 0.036f
        canvas.drawText(formatMbps(shown), cx, cy + size * 0.075f, big)
        canvas.drawText("Mbps", cx, cy + size * 0.135f, small)
        canvas.drawText(label, cx, cy + size * 0.27f, cap)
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
