package app.syncdeck.ui

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.os.Bundle
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import app.syncdeck.BuildConfig
import app.syncdeck.core.Engine
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

/**
 * Shows another device's live screen. On a phone it also controls it: tap, hold (right click),
 * drag, two-finger scroll, typing and the system buttons. A TV only watches.
 */
class ScreenViewActivity : Activity() {
    private lateinit var engine: Engine
    private lateinit var image: ImageView
    private lateinit var note: TextView
    private val sender = Executors.newSingleThreadExecutor() // keeps actions in the order they were made
    @Volatile private var running = false
    private var devId = ""
    private var bw = 0
    private var bh = 0
    @Volatile private var muted = false
    @Volatile private var soundLink: HttpURLConnection? = null

    private var downX = 0f
    private var downY = 0f
    private var downAt = 0L
    private var lastY = 0f
    private var twoFingers = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        engine = Engine.get(this)
        Theme.load(this)
        val kit = Kit.of(this)
        devId = intent.getStringExtra("id") ?: ""
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(0xFF000000.toInt()) }
        val stage = FrameLayout(this)
        image = ImageView(this).apply { scaleType = ImageView.ScaleType.FIT_CENTER }
        stage.addView(image, FrameLayout.LayoutParams(-1, -1))
        note = kit.text("Connecting...", 15f, Theme.MUTED)
        note.gravity = Gravity.CENTER
        stage.addView(note, FrameLayout.LayoutParams(-2, -2, Gravity.CENTER))
        root.addView(stage, LinearLayout.LayoutParams(-1, 0, 1f))
        if (!BuildConfig.TV) {
            image.setOnTouchListener { v, e -> onTouch(v, e) }
            root.addView(bar(kit))
        }
        setContentView(root)
    }

    private fun bar(kit: Kit): View {
        val row = LinearLayout(this).apply { setPadding(kit.dp(6), kit.dp(6), kit.dp(6), kit.dp(6)) }
        fun add(label: String, run: () -> Unit) {
            row.addView(kit.button(label) { run() }.apply { setPadding(kit.dp(14), kit.dp(8), kit.dp(14), kit.dp(8)) },
                LinearLayout.LayoutParams(-2, -2).apply { setMargins(kit.dp(3), 0, kit.dp(3), 0) })
        }
        val pc = engine.discovery.find(devId)?.type == "pc"
        fun key(label: String, k: String) = add(label) { send(JSONObject().put("a", "key").put("k", k)) }
        if (pc) {
            add("Keyboard") { typeText() }
            key("Enter", "enter"); key("Backspace", "backspace"); key("Esc", "esc"); key("Start", "win"); key("Switch", "alt+tab")
        } else {
            key("Back", "back"); key("Home", "home"); key("Recent", "recents")
            add("Keyboard") { typeText() }
            key("Backspace", "backspace"); key("Notifications", "notifications")
        }
        lateinit var sound: TextView
        sound = kit.button("Mute") {
            muted = !muted
            sound.text = if (muted) "Unmute" else "Mute"
        }
        row.addView(sound, LinearLayout.LayoutParams(-2, -2).apply { setMargins(kit.dp(3), 0, kit.dp(3), 0) })
        add("Send file") { startActivity(Intent(this, DeviceActivity::class.java).putExtra("id", devId)) }
        return HorizontalScrollView(this).apply { setBackgroundColor(Theme.CARD); addView(row) }
    }

    private fun typeText() {
        val box = EditText(this)
        AlertDialog.Builder(this).setTitle("Type on that device").setView(box)
            .setPositiveButton("Send") { _, _ -> send(JSONObject().put("a", "text").put("s", box.text.toString())) }
            .setNegativeButton("Cancel", null).show()
    }

    private fun send(o: JSONObject) {
        val d = engine.discovery.find(devId) ?: return
        sender.execute {
            val err = try {
                val r = engine.ctl(d, o)
                if (r.optBoolean("ok", true)) null else r.optString("error", "That did not work")
            } catch (_: Exception) {
                "No answer from that device"
            }
            if (err != null) runOnUiThread { Toast.makeText(this, err, Toast.LENGTH_SHORT).show() }
        }
    }

    /** A point on this view as 0..1 of the other screen. */
    private fun map(v: View, x: Float, y: Float): Pair<Double, Double> {
        val s = Math.min(v.width.toFloat() / bw, v.height.toFloat() / bh)
        val dw = bw * s
        val dh = bh * s
        return Pair(((x - (v.width - dw) / 2) / dw).coerceIn(0f, 1f).toDouble(), ((y - (v.height - dh) / 2) / dh).coerceIn(0f, 1f).toDouble())
    }

    private fun onTouch(v: View, e: MotionEvent): Boolean {
        if (bw == 0) return true
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { downX = e.x; downY = e.y; lastY = e.y; downAt = e.eventTime; twoFingers = false }
            MotionEvent.ACTION_POINTER_DOWN -> { twoFingers = true; lastY = e.getY(0) }
            MotionEvent.ACTION_MOVE -> if (twoFingers && e.pointerCount >= 2) {
                val step = 40 * resources.displayMetrics.density
                val dy = e.getY(0) - lastY
                if (Math.abs(dy) >= step) {
                    lastY = e.getY(0)
                    scroll(v, e.getX(0), e.getY(0), dy > 0)
                }
            }
            MotionEvent.ACTION_UP -> {
                if (twoFingers) return true
                val slop = ViewConfiguration.get(this).scaledTouchSlop
                val from = map(v, downX, downY)
                val held = e.eventTime - downAt
                val o = JSONObject().put("x", from.first).put("y", from.second)
                if (Math.hypot((e.x - downX).toDouble(), (e.y - downY).toDouble()) > slop) {
                    val to = map(v, e.x, e.y)
                    o.put("a", "swipe").put("x2", to.first).put("y2", to.second).put("n", held.coerceIn(120L, 1500L))
                } else {
                    o.put("a", if (held >= ViewConfiguration.getLongPressTimeout()) "long" else "tap")
                }
                send(o)
            }
        }
        return true
    }

    /** Two fingers moved: scroll a PC with its wheel, a phone or TV with a short swipe. */
    private fun scroll(v: View, x: Float, y: Float, down: Boolean) {
        if (engine.discovery.find(devId)?.type == "pc") {
            send(JSONObject().put("a", "scroll").put("dy", if (down) -1 else 1))
        } else {
            val p = map(v, x, y)
            val to = (p.second + if (down) 0.2 else -0.2).coerceIn(0.05, 0.95)
            send(JSONObject().put("a", "swipe").put("x", p.first).put("y", p.second).put("x2", p.first).put("y2", to).put("n", 180))
        }
    }

    override fun onStart() {
        super.onStart()
        running = true
        Thread { stream() }.start()
        Thread { playSound() }.start()
    }

    override fun onStop() {
        super.onStop()
        running = false
        soundLink?.let { c -> Thread { c.disconnect() }.start() }
    }

    /** Plays the other device's sound while its screen is shown. Quietly does nothing if it sends none. */
    @Suppress("DEPRECATION")
    private fun playSound() {
        val d = engine.discovery.find(devId) ?: return
        var track: AudioTrack? = null
        var tries = 0
        while (running && tries++ < 5) {
            try {
                val c = URL(engine.screenUrl(d).replace("/api/screen", "/api/audio")).openConnection() as HttpURLConnection
                c.connectTimeout = 5000
                c.readTimeout = 0 // silence sends nothing
                soundLink = c
                if (c.responseCode != 200) {
                    Thread.sleep(1500) // sharing may still be starting
                    continue
                }
                val rate = c.getHeaderField("X-Audio-Rate")?.toIntOrNull() ?: 48000
                val size = maxOf(AudioTrack.getMinBufferSize(rate, AudioFormat.CHANNEL_OUT_STEREO, AudioFormat.ENCODING_PCM_16BIT), rate / 2)
                val t = AudioTrack(AudioManager.STREAM_MUSIC, rate, AudioFormat.CHANNEL_OUT_STEREO, AudioFormat.ENCODING_PCM_16BIT, size, AudioTrack.MODE_STREAM)
                track = t
                t.play()
                val input = c.inputStream
                val buf = ByteArray(8192)
                var keep = 0 // bytes of a half sample pair carried over
                while (running) {
                    val n = input.read(buf, keep, buf.size - keep)
                    if (n < 0) break
                    val have = keep + n
                    val whole = have - have % 4
                    if (whole > 0 && !muted) t.write(buf, 0, whole)
                    keep = have - whole
                    System.arraycopy(buf, whole, buf, 0, keep)
                }
                break
            } catch (_: Exception) {
                break
            }
        }
        soundLink?.disconnect()
        try { track?.release() } catch (_: Exception) {}
    }

    override fun onResume() {
        super.onResume()
        engine.touch()
    }

    override fun onDestroy() {
        sender.shutdown()
        super.onDestroy()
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
