package app.syncdeck.ui

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.view.View

/** Small line icons drawn in code, so the apps need no image files. Kinds: pc phone tv folder pad gear play remote screen. */
class IconView(ctx: Context, private val kind: String, private val color: Int) : View(ctx) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND; strokeWidth = 1.9f
    }

    private fun rr(c: Canvas, l: Float, t: Float, r: Float, b: Float, rad: Float) = c.drawRoundRect(RectF(l, t, r, b), rad, rad, p)

    override fun onDraw(c: Canvas) {
        val s = Math.min(width, height).toFloat()
        val u = s / 24f
        c.save()
        c.translate((width - s) / 2, (height - s) / 2)
        c.scale(u, u)
        p.color = color
        p.style = Paint.Style.STROKE
        when (kind) {
            "pc" -> { rr(c, 3f, 4f, 21f, 16f, 2f); c.drawLine(8f, 20f, 16f, 20f, p); c.drawLine(12f, 16f, 12f, 20f, p) }
            "phone" -> { rr(c, 7f, 2.5f, 17f, 21.5f, 2.5f); c.drawLine(10.5f, 18.5f, 13.5f, 18.5f, p) }
            "tv" -> { rr(c, 2f, 5f, 22f, 17f, 2f); c.drawLine(8f, 20.5f, 16f, 20.5f, p) }
            "folder" -> {
                val path = Path().apply {
                    moveTo(3f, 6.5f); lineTo(9.5f, 6.5f); lineTo(11.5f, 9f); lineTo(21f, 9f); lineTo(21f, 19f); lineTo(3f, 19f); close()
                }
                c.drawPath(path, p)
            }
            "pad" -> {
                rr(c, 2f, 7f, 22f, 17f, 5f)
                c.drawLine(7f, 10f, 7f, 14f, p); c.drawLine(5f, 12f, 9f, 12f, p)
                p.style = Paint.Style.FILL
                c.drawCircle(15.5f, 11f, 1.1f, p); c.drawCircle(18f, 13f, 1.1f, p)
            }
            "gear" -> {
                c.drawCircle(12f, 12f, 3f, p); c.drawCircle(12f, 12f, 7f, p)
                for (i in 0 until 8) {
                    val a = Math.toRadians(i * 45.0)
                    c.drawLine(12f + 7f * Math.cos(a).toFloat(), 12f + 7f * Math.sin(a).toFloat(),
                        12f + 9.8f * Math.cos(a).toFloat(), 12f + 9.8f * Math.sin(a).toFloat(), p)
                }
            }
            "play" -> {
                val path = Path().apply { moveTo(8f, 5f); lineTo(19f, 12f); lineTo(8f, 19f); close() }
                c.drawPath(path, p)
            }
            "remote" -> {
                rr(c, 6f, 2f, 18f, 22f, 5f); c.drawCircle(12f, 8.5f, 2.2f, p)
                c.drawLine(9.5f, 15f, 14.5f, 15f, p); c.drawLine(9.5f, 18f, 14.5f, 18f, p)
            }
            "screen" -> {
                rr(c, 2f, 4f, 22f, 17f, 2f)
                val path = Path().apply { moveTo(10f, 8f); lineTo(15f, 10.5f); lineTo(10f, 13f); close() }
                c.drawPath(path, p); c.drawLine(8f, 20.5f, 16f, 20.5f, p)
            }
        }
        c.restore()
    }
}

/** A real toggle: a track with a round knob that slides. Filled with the accent gradient when on. */
class ToggleView(ctx: Context, on: Boolean, private val dpi: Float) : View(ctx) {
    private var pos = if (on) 1f else 0f
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)

    var isOn: Boolean = on
        set(v) {
            field = v
            ValueAnimator.ofFloat(pos, if (v) 1f else 0f).apply {
                duration = 160
                addUpdateListener { pos = it.animatedValue as Float; invalidate() }
                start()
            }
        }

    override fun onMeasure(w: Int, h: Int) = setMeasuredDimension((50 * dpi).toInt(), (30 * dpi).toInt())

    override fun onDraw(c: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (pos > 0.01f) {
            paint.shader = LinearGradient(0f, 0f, w, 0f, Theme.ACCENT, Theme.accent2(), Shader.TileMode.CLAMP)
        } else {
            paint.shader = null
            paint.color = Theme.LINE
        }
        if (pos in 0.01f..0.99f) { paint.shader = null; paint.color = blend(Theme.LINE, Theme.ACCENT, pos) }
        c.drawRoundRect(RectF(0f, 0f, w, h), h / 2, h / 2, paint)
        paint.shader = null
        paint.color = Color.WHITE
        val r = h / 2 - 3 * dpi
        val cx = h / 2 + (w - h) * pos
        c.drawCircle(cx, h / 2, r, paint)
    }

    private fun blend(a: Int, b: Int, t: Float): Int {
        fun m(x: Int, y: Int) = (x + (y - x) * t).toInt()
        return Color.rgb(m(Color.red(a), Color.red(b)), m(Color.green(a), Color.green(b)), m(Color.blue(a), Color.blue(b)))
    }
}
