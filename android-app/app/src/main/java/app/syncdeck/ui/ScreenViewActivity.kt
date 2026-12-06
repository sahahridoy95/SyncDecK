package app.syncdeck.ui

import android.app.Activity
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Bundle
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.TextView
import app.syncdeck.core.Engine
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL

/** Shows another device's live screen. Touch sends a tap there (PC, or a TV with its remote service on). */
class ScreenViewActivity : Activity() {
    private lateinit var engine: Engine
    private lateinit var image: ImageView
    private lateinit var note: TextView
    @Volatile private var running = false
    private var devId = ""
    private var bw = 0
    private var bh = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        engine = Engine.get(this)
        val kit = Kit.of(this)
        devId = intent.getStringExtra("id") ?: ""
        val root = FrameLayout(this).apply { setBackgroundColor(0xFF000000.toInt()) }
        image = ImageView(this).apply { scaleType = ImageView.ScaleType.FIT_CENTER }
        root.addView(image, FrameLayout.LayoutParams(-1, -1))
        note = kit.text("Connecting...", 15f, Theme.MUTED)
        root.addView(note, FrameLayout.LayoutParams(-2, -2, android.view.Gravity.CENTER))
        setContentView(root)
        image.setOnTouchListener { v, e -> onTouch(v, e) }
    }

    private fun onTouch(v: View, e: MotionEvent): Boolean {
        if (e.action != MotionEvent.ACTION_UP || bw == 0) return true
        val vw = v.width.toFloat()
        val vh = v.height.toFloat()
        val s = Math.min(vw / bw, vh / bh)
        val dw = bw * s
        val dh = bh * s
        val ox = (vw - dw) / 2
        val oy = (vh - dh) / 2
        val x = ((e.x - ox) / dw).coerceIn(0f, 1f)
        val y = ((e.y - oy) / dh).coerceIn(0f, 1f)
        val d = engine.discovery.find(devId) ?: return true
        Thread {
            try { engine.ctl(d, JSONObject().put("a", "tap").put("x", x.toDouble()).put("y", y.toDouble())) } catch (_: Exception) {}
        }.start()
        return true
    }

    override fun onStart() {
        super.onStart()
        running = true
        Thread { stream() }.start()
    }

    override fun onStop() {
        super.onStop()
        running = false
    }

    override fun onResume() {
        super.onResume()
        engine.touch()
    }

    private fun readLine(i: InputStream): String? {
        val sb = StringBuilder()
        while (true) {
            val c = i.read()
            if (c < 0) return if (sb.isEmpty()) null else sb.toString()
            if (c == '\n'.code) return sb.toString().trimEnd('\r')
            sb.append(c.toChar())
        }
    }

    private fun stream() {
        val d = engine.discovery.find(devId)
        if (d == null) { runOnUiThread { note.text = "Device is offline" }; return }
        var c: HttpURLConnection? = null
        try {
            c = URL(engine.screenUrl(d)).openConnection() as HttpURLConnection
            c.connectTimeout = 5000
            c.readTimeout = 15000
            if (c.responseCode != 200) {
                runOnUiThread { note.text = if (c.responseCode == 404) "That device is not sharing its screen" else "Cannot watch (${c.responseCode})" }
                return
            }
            val inp = BufferedInputStream(c.inputStream, 1 shl 16)
            var len = 0
            while (running) {
                val line = readLine(inp) ?: break
                if (line.startsWith("Content-Length", true)) {
                    len = line.substringAfter(':').trim().toIntOrNull() ?: 0
                } else if (line.isEmpty() && len > 0) {
                    val buf = ByteArray(len)
                    var got = 0
                    while (got < len) {
                        val n = inp.read(buf, got, len - got)
                        if (n < 0) return
                        got += n
                    }
                    len = 0
                    val bmp: Bitmap? = BitmapFactory.decodeByteArray(buf, 0, buf.size)
                    if (bmp != null) {
                        runOnUiThread {
                            bw = bmp.width; bh = bmp.height
                            note.visibility = View.GONE
                            image.setImageBitmap(bmp)
                        }
                    }
                }
            }
        } catch (e: Exception) {
            if (running) runOnUiThread { note.visibility = View.VISIBLE; note.text = "Connection lost" }
        } finally {
            c?.disconnect()
        }
    }
}
