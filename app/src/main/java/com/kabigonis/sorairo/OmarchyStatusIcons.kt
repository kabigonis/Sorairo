package com.kabigonis.sorairo

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.view.View
import kotlin.math.min

/**
 * The four status glyphs on the right of the bar (Wi-Fi, audio, display, battery), drawn exactly like the action
 * tray glyphs on the left ([OmarchyActionIconView]): a 24-unit box, a thin 1.65 stroke with square caps and mitred
 * joins, the same muted tint and the same soft outline over see-through bars.
 */
internal abstract class OmarchyStatusIconView(context: Context) : View(context) {
    protected var tint: Int = Color.WHITE
    private var halo: Int = 0

    /** True while the soft outline under the glyph is being drawn (glyphs skip their own cut-outs then). */
    protected var haloPass = false
        private set

    protected val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.65f
        strokeCap = Paint.Cap.SQUARE
        strokeJoin = Paint.Join.MITER
    }
    protected val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }

    /** Same colours as the tray: [color] for the glyph, [haloColor] for the outline (0 = none, solid bar). */
    open fun setStyle(color: Int, haloColor: Int, punchColor: Int = 0) {
        tint = color
        halo = haloColor
        invalidate()
    }

    protected abstract fun drawGlyph(c: Canvas)

    override fun onDraw(canvas: Canvas) {
        val scale = min(width, height).toFloat() / 24f
        if (scale <= 0f) return
        canvas.save()
        canvas.translate((width - 24f * scale) / 2f, (height - 24f * scale) / 2f)
        canvas.scale(scale, scale)
        if (halo != 0) {
            haloPass = true
            stroke.color = halo
            stroke.strokeWidth = 1.65f + 2.6f
            fill.color = halo
            fill.style = Paint.Style.FILL_AND_STROKE
            fill.strokeWidth = 2.6f
            drawGlyph(canvas)
            stroke.strokeWidth = 1.65f
            fill.style = Paint.Style.FILL
            fill.strokeWidth = 0f
            haloPass = false
        }
        stroke.color = tint
        fill.color = tint
        drawGlyph(canvas)
        canvas.restore()
    }
}

/** The theme's own yellow, kept readable on its background: used for "getting full / getting low" warnings. */
internal fun MainActivity.Pal.warnColor(): Int =
    Contrast.ensure(cAnsi[3], cBg or (0xFF shl 24), 3.0)

/** The theme's own red, kept readable on its background: used for "full / nearly empty" warnings. */
internal fun MainActivity.Pal.critColor(): Int =
    Contrast.ensure(cAnsi[1], cBg or (0xFF shl 24), 3.0)

/** Monitor: a thin screen on a short stand. */
internal class OmarchyDisplayIconView(context: Context) : OmarchyStatusIconView(context) {
    override fun drawGlyph(c: Canvas) {
        c.drawRect(RectF(3f, 4.5f, 21f, 16.5f), stroke)
        c.drawLine(12f, 16.5f, 12f, 19.8f, stroke)
        c.drawLine(7.5f, 19.8f, 16.5f, 19.8f, stroke)
    }
}

/** Speaker: a cone with two waves, or a cross when muted. */
internal class OmarchyAudioIconView(context: Context) : OmarchyStatusIconView(context) {
    private var muted = false

    fun set(muted: Boolean) {
        if (this.muted != muted) {
            this.muted = muted
            invalidate()
        }
    }

    override fun drawGlyph(c: Canvas) {
        val cone = Path().apply {
            moveTo(3.2f, 9.6f)
            lineTo(7.4f, 9.6f)
            lineTo(12.2f, 5.4f)
            lineTo(12.2f, 18.6f)
            lineTo(7.4f, 14.4f)
            lineTo(3.2f, 14.4f)
            close()
        }
        c.drawPath(cone, stroke)
        if (muted) {
            c.drawLine(15.4f, 9.4f, 20.6f, 14.6f, stroke)
            c.drawLine(20.6f, 9.4f, 15.4f, 14.6f, stroke)
        } else {
            c.drawArc(RectF(8.6f, 8.2f, 17.4f, 15.8f), -55f, 110f, false, stroke)
            c.drawArc(RectF(6.2f, 4.6f, 21.8f, 19.4f), -55f, 110f, false, stroke)
        }
    }
}

/** Wi-Fi: up to three arcs for the signal strength, a slash when there is no connection. */
internal class OmarchyWifiIconView(context: Context) : OmarchyStatusIconView(context) {
    private var connected = true
    private var arcs = 3

    fun set(connected: Boolean, arcs: Int) {
        val a = arcs.coerceIn(0, 3)
        if (this.connected != connected || this.arcs != a) {
            this.connected = connected
            this.arcs = a
            invalidate()
        }
    }

    override fun drawGlyph(c: Canvas) {
        val cx = 12f
        val cy = 18.6f
        val radii = floatArrayOf(4.4f, 8.4f, 12.4f)
        val baseStroke = stroke.alpha
        val baseFill = fill.alpha
        for (i in 0..2) {
            stroke.alpha = if (connected && i < arcs) baseStroke else (baseStroke * 0.32f).toInt()
            val r = radii[i]
            c.drawArc(RectF(cx - r, cy - r, cx + r, cy + r), -135f, 90f, false, stroke)
        }
        stroke.alpha = baseStroke
        fill.alpha = if (connected) baseFill else (baseFill * 0.32f).toInt()
        c.drawCircle(cx, cy, 1.5f, fill)
        fill.alpha = baseFill
        if (!connected) c.drawLine(4f, 3.8f, 20f, 20f, stroke)
    }
}

/** Battery (upright): an outline with a terminal, a level fill, and a bolt while charging. */
internal class OmarchyBatteryIconView(context: Context) : OmarchyStatusIconView(context) {
    private var level = 0f
    private var charging = false
    private var punch = Color.BLACK
    private var warn = WARN_AMBER
    private var crit = LOW_RED
    private val bolt = Path().apply {
        moveTo(13.4f, 7.2f)
        lineTo(9.2f, 13.6f)
        lineTo(11.8f, 13.6f)
        lineTo(10.7f, 18.6f)
        lineTo(14.9f, 12.1f)
        lineTo(12.3f, 12.1f)
        close()
    }

    fun update(level: Float, charging: Boolean) {
        val l = level.coerceIn(0f, 1f)
        if (this.level != l || this.charging != charging) {
            this.level = l
            this.charging = charging
            invalidate()
        }
    }

    /** The theme's own warning colours (see [warnColor] / [critColor]). */
    fun setWarnColors(warnColor: Int, critColor: Int) {
        warn = warnColor
        crit = critColor
        invalidate()
    }

    override fun setStyle(color: Int, haloColor: Int, punchColor: Int) {
        if (punchColor != 0) punch = punchColor
        super.setStyle(color, haloColor, punchColor)
    }

    override fun drawGlyph(c: Canvas) {
        val body = RectF(6.6f, 4.8f, 17.4f, 21.6f)
        c.drawRect(RectF(10f, 2.4f, 14f, 4.8f), fill) // terminal
        c.drawRect(body, stroke)
        val inL = body.left + 2.3f
        val inR = body.right - 2.3f
        val inT = body.top + 2.3f
        val inB = body.bottom - 2.3f
        if (level > 0.02f) {
            val saved = fill.color
            // a running-down battery warns in the theme's yellow, then red (not while charging)
            if (!haloPass && !charging) {
                if (level <= 0.15f) fill.color = crit else if (level <= 0.30f) fill.color = warn
            }
            c.drawRect(RectF(inL, inB - (inB - inT) * level, inR, inB), fill)
            fill.color = saved
        }
        if (charging && !haloPass) {
            // cut a gap around the bolt so it reads on the level fill as well as on the empty part
            val savedColor = fill.color
            val savedStyle = fill.style
            val savedWidth = fill.strokeWidth
            fill.style = Paint.Style.FILL_AND_STROKE
            fill.strokeWidth = 1.9f
            fill.color = punch
            c.drawPath(bolt, fill)
            fill.style = savedStyle
            fill.strokeWidth = savedWidth
            fill.color = savedColor
            c.drawPath(bolt, fill)
        }
    }

    private companion object {
        const val LOW_RED = 0xFFE5534B.toInt()
        const val WARN_AMBER = 0xFFFFBF00.toInt()
    }
}
