package app.syncdeck.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.view.View
import app.syncdeck.core.Stats

/** A round gauge: [pct] 0..100, or negative when the device cannot report the value. */
class RingView(ctx: Context, private val pct: Int, private val label: String, private val color: Int) : View(ctx) {
    private val track = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; color = Theme.CARD2 }
    private val arc = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
    private val tx = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER; isFakeBoldText = true }
    private val sub = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }

    override fun onDraw(c: Canvas) {
        val d = resources.displayMetrics.density
        val s = minOf(width.toFloat(), height - 16 * d)
        val sw = s * 0.12f
        track.strokeWidth = sw
        arc.strokeWidth = sw
        arc.color = color
        val r = RectF(sw, sw, s - sw, s - sw)
        r.offset((width - s) / 2, 0f)
        c.drawArc(r, 0f, 360f, false, track)
        if (pct >= 0) c.drawArc(r, -90f, 360f * pct.coerceAtMost(100) / 100f, false, arc)
        tx.color = Theme.TEXT
        tx.textSize = s * 0.24f
        c.drawText(if (pct < 0) "n/a" else "$pct%", width / 2f, s / 2f + tx.textSize / 3, tx)
        sub.color = Theme.MUTED
        sub.textSize = 11f * d
        c.drawText(label, width / 2f, s + 13 * d, sub)
    }
}

/** Seven small bars, dark for received and light for sent. */
class WeekBars(ctx: Context, private val days: List<Stats.Day>) : View(ctx) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val t = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }

    override fun onDraw(c: Canvas) {
        val d = resources.displayMetrics.density
        val mx = Math.max(1L, days.maxOf { it.inB + it.outB }).toFloat()
        val colW = width / days.size.toFloat()
        val chartH = height - 18 * d
        t.color = Theme.MUTED
        t.textSize = 10f * d
        for ((i, day) in days.withIndex()) {
            val cx = colW * i + colW / 2
            val bw = colW * 0.5f
            val hIn = chartH * day.inB / mx
            val hOut = chartH * day.outB / mx
            p.color = Theme.ACCENT
            c.drawRoundRect(RectF(cx - bw / 2, chartH - hIn, cx, chartH), 3 * d, 3 * d, p)
            p.color = Theme.accent2()
            c.drawRoundRect(RectF(cx, chartH - hOut, cx + bw / 2, chartH), 3 * d, 3 * d, p)
            c.drawText(day.label, cx, height - 3 * d, t)
        }
    }
}
