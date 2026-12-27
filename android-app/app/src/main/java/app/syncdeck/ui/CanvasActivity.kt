package app.syncdeck.ui

import android.app.Activity
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.MotionEvent
import android.view.View
import android.widget.LinearLayout
import app.syncdeck.core.Engine
import org.json.JSONArray
import org.json.JSONObject

/** The shared drawing board: draw with a finger, the PC and TV show it. */
class CanvasActivity : Activity() {
    private lateinit var engine: Engine
    private lateinit var pad: Pad
    private var devId = ""
    private var color = "#111827"
    private var version = -1
    private val handler = Handler(Looper.getMainLooper())
    private val poll = object : Runnable {
        override fun run() {
            call(null)
            handler.postDelayed(this, 1500)
        }
    }

    override fun onCreate(s: Bundle?) {
        super.onCreate(s)
        val kit = Kit.of(this)
        engine = Engine.get(this)
        devId = intent.getStringExtra("id") ?: ""
        pad = Pad(this)
        val bar = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        for ((name, value) in listOf("Black" to "#111827", "Red" to "#ef4444", "Green" to "#22c55e", "Blue" to "#3b82f6", "Rubber" to "#ffffff"))
            bar.addView(kit.button(name) { color = value }, kit.weight())
        val bar2 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        bar2.addView(kit.button("Undo") { call(JSONObject().put("op", "undo")) }, kit.weight())
        bar2.addView(kit.button("Clear") { call(JSONObject().put("op", "clear")) }, kit.weight())
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(Theme.BG) }
        col.addView(pad, LinearLayout.LayoutParams(-1, 0, 1f))
        col.addView(bar)
        col.addView(bar2)
        setContentView(col)
    }

    override fun onResume() { super.onResume(); handler.post(poll) }
    override fun onPause() { handler.removeCallbacks(poll); super.onPause() }

    private fun call(change: JSONObject?) {
        val d = engine.discovery.find(devId) ?: return
        Thread {
            try {
                val r = engine.board(d, change, "/api/canvas")
                runOnUiThread {
                    val v = r.optInt("version")
                    if (v != version) {
                        version = v
                        pad.strokes = r.optJSONArray("strokes") ?: JSONArray()
                        pad.invalidate()
                    }
                }
            } catch (_: Exception) {
            }
        }.start()
    }

    /** A 16:9 white sheet. Points are stored from 0 to 1 so every screen shows the same picture. */
    private inner class Pad(c: Context) : View(c) {
        var strokes = JSONArray()
        private val live = ArrayList<Float>()
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND
        }
        private val sheet = Paint().apply { color = Color.WHITE }

        private fun w() = minOf(width.toFloat(), height * 16f / 9f)
        private fun h() = w() * 9f / 16f

        private fun line(g: Canvas, pts: List<Float>, c: String, wide: Float) {
            if (pts.size < 2) return
            paint.color = try { Color.parseColor(c) } catch (_: Exception) { Color.BLACK }
            paint.strokeWidth = wide * w() / 1280f
            val p = Path()
            p.moveTo(pts[0] * w(), pts[1] * h())
            var i = 0
            while (i + 1 < pts.size) { p.lineTo(pts[i] * w(), pts[i + 1] * h()); i += 2 }
            g.drawPath(p, paint)
        }

        private fun wide() = if (color == "#ffffff") 30f else 5f

        override fun onDraw(g: Canvas) {
            g.drawRect(0f, 0f, w(), h(), sheet)
            for (n in 0 until strokes.length()) {
                val s = strokes.getJSONObject(n)
                val a = s.getJSONArray("p")
                line(g, (0 until a.length()).map { a.getDouble(it).toFloat() }, s.optString("c"), s.optDouble("w", 5.0).toFloat())
            }
            line(g, live, color, wide())
        }

        override fun onTouchEvent(e: MotionEvent): Boolean {
            if (w() <= 0) return true
            if (e.action == MotionEvent.ACTION_DOWN) live.clear()
            if (live.size < 998) {
                live.add((e.x / w()).coerceIn(0f, 1f))
                live.add((e.y / h()).coerceIn(0f, 1f))
            }
            if (e.action == MotionEvent.ACTION_UP && live.size >= 2) {
                val pts = JSONArray()
                for (v in live) pts.put(v.toDouble())
                val s = JSONObject().put("c", color).put("w", wide().toDouble()).put("p", pts)
                strokes.put(s)
                live.clear()
                call(JSONObject().put("op", "add").put("stroke", s))
            }
            invalidate()
            return true
        }
    }
}
