package com.kabigonis.sorairo

import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.drawable.Drawable

/**
 * Workspace layout marker, drawn by hand so every shape has the same visual weight in any font:
 * square = dwindle, circle = columns, triangle (pointing up) = rows.
 */
internal class LayoutShapeDrawable(private val mode: String, color: Int, private val box: Int) : Drawable() {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        this.color = color
        style = Paint.Style.FILL
    }
    private val path = Path()

    init {
        setBounds(0, 0, box, box)
    }

    override fun getIntrinsicWidth() = box
    override fun getIntrinsicHeight() = box

    override fun draw(canvas: Canvas) {
        val b = bounds
        val s = b.width().toFloat()
        val cx = b.exactCenterX()
        val cy = b.exactCenterY()
        when (mode) {
            "columns" -> canvas.drawCircle(cx, cy, s * 0.45f, paint)
            "rows" -> {
                val half = s * 0.5f
                val h = s * 0.92f
                path.reset()
                path.moveTo(cx, cy - h / 2f)
                path.lineTo(cx + half, cy + h / 2f)
                path.lineTo(cx - half, cy + h / 2f)
                path.close()
                canvas.drawPath(path, paint)
            }
            else -> {
                val side = s * 0.80f
                canvas.drawRect(cx - side / 2f, cy - side / 2f, cx + side / 2f, cy + side / 2f, paint)
            }
        }
    }

    override fun setAlpha(alpha: Int) {
        paint.alpha = alpha
    }

    override fun setColorFilter(colorFilter: ColorFilter?) {
        paint.colorFilter = colorFilter
    }

    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
}
