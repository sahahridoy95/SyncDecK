package app.syncdeck.ui

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.text.InputType
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import app.syncdeck.core.Device
import app.syncdeck.core.Engine
import org.json.JSONObject

/** Controls another device. Five groups: Touchpad, Keys, Media, Apps, Power. */
class RemoteActivity : Activity() {
    private lateinit var kit: Kit
    private lateinit var engine: Engine
    private lateinit var status: TextView
    private lateinit var body: FrameLayout
    private lateinit var tabs: LinearLayout
    private var devId = ""
    private var devName = ""
    private var devType = "pc"
    private var group = 0
    private val net = HandlerThread("remote-send").also { it.start() }
    private val sender = Handler(net.looper)
    private val ui = Handler(Looper.getMainLooper())
    private val isPc get() = devType == "pc"

    private fun dev(): Device? = engine.discovery.find(devId)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        engine = Engine.get(this)
        kit = Kit.of(this)
        devId = intent.getStringExtra("id") ?: ""
        val d = dev()
        devName = d?.name ?: engine.config.peers()[devId]?.name ?: "Device"
        devType = d?.type ?: engine.config.peers()[devId]?.type ?: "pc"
        group = if (isPc && !Kit.isTv) 0 else 1

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Theme.BG)
            setPadding(kit.dp(14), kit.dp(16), kit.dp(14), kit.dp(10))
        }
        val head = LinearLayout(this).apply { gravity = android.view.Gravity.CENTER_VERTICAL }
        head.addView(kit.button("Back") { finish() }, LinearLayout.LayoutParams(-2, -2))
        val tt = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(kit.dp(12), 0, 0, 0) }
        tt.addView(kit.text(devName, 18f, bold = true))
        status = kit.text("Remote control", 12f, Theme.MUTED)
        tt.addView(status)
        head.addView(tt, LinearLayout.LayoutParams(0, -2, 1f))
        root.addView(head)
        tabs = LinearLayout(this)
        root.addView(tabs, kit.lp(top = 10, bottom = 8))
        body = FrameLayout(this)
        root.addView(body, LinearLayout.LayoutParams(-1, 0, 1f))
        setContentView(root)
        show(group)
    }

    override fun onResume() {
        super.onResume()
        engine.touch()
    }

    override fun onDestroy() {
        super.onDestroy()
        net.quitSafely()
    }

    private fun show(g: Int) {
        group = g
        tabs.removeAllViews()
        val names = listOf("Touchpad", "Keys", "Media", "Apps", "Power")
        for ((i, n) in names.withIndex()) {
            if (i == 0 && !(isPc && !Kit.isTv)) continue
            tabs.addView(kit.chip(n, i == g) { show(i) }, kit.weight(2, 2))
        }
        body.removeAllViews()
        body.addView(when (g) {
            0 -> touchpad()
            1 -> keys()
            2 -> media()
            3 -> apps()
            else -> power()
        }, FrameLayout.LayoutParams(-1, -1))
    }

    // ---------- sending ----------

    private fun say(s: String, bad: Boolean = false) {
        status.text = s
        status.setTextColor(if (bad) Theme.BAD else Theme.MUTED)
    }

    private fun send(body: JSONObject, onDone: ((JSONObject) -> Unit)? = null) {
        val d = dev() ?: run { say("Device is offline", true); return }
        sender.post {
            val r = try { engine.ctl(d, body) } catch (e: Exception) { JSONObject().put("ok", false).put("error", "Cannot reach $devName") }
            ui.post {
                if (r.optBoolean("ok", true)) say("Remote control") else say(r.optString("error", "Failed"), true)
                onDone?.invoke(r)
            }
        }
    }

    private fun act(a: String, vararg kv: Pair<String, Any>): JSONObject {
        val o = JSONObject().put("a", a)
        for ((k, v) in kv) o.put(k, v)
        return o
    }

    private fun key(k: String) = send(act("key", "k" to k))

    private fun row(vararg views: View): LinearLayout {
        val r = LinearLayout(this)
        for (v in views) r.addView(v, kit.weight(3, 3))
        return r
    }

    private fun page(): Pair<ScrollView, LinearLayout> {
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(0, kit.dp(4), 0, kit.dp(20)) }
        return Pair(ScrollView(this).apply { addView(col) }, col)
    }

    // ---------- groups ----------

    private fun touchpad(): View {
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        col.addView(Pad(), LinearLayout.LayoutParams(-1, 0, 1f))
        col.addView(row(
            kit.button("Left click") { send(act("click", "k" to "l")) },
            kit.button("Right click") { send(act("click", "k" to "r")) },
            kit.button("Keyboard") { typeDialog() }
        ), kit.lp(top = 8))
        col.addView(kit.text("One finger moves. Two fingers scroll. Tap to click. Tap then hold and drag to drag. The right edge strip scrolls.", 11f, Theme.MUTED), kit.lp(top = 6))
        return col
    }

    private fun keys(): View {
        val (sv, c) = page()
        c.addView(kit.section("Arrows"), kit.lp(bottom = 6))
        c.addView(row(kit.button("Up") { key("up") }), kit.lp(bottom = 6))
        c.addView(row(kit.button("Left") { key("left") }, kit.button("OK", true) { key("enter") }, kit.button("Right") { key("right") }), kit.lp(bottom = 6))
        c.addView(row(kit.button("Down") { key("down") }), kit.lp(bottom = 6))
        c.addView(row(kit.button("Back") { key(if (isPc) "esc" else "back") }, kit.button("Home") { key(if (isPc) "win" else "home") }, kit.button("Menu") { key(if (isPc) "tab" else "recents") }))
        if (isPc) {
            c.addView(kit.section("Shortcuts"), kit.lp(top = 18, bottom = 6))
            val sc = listOf("Alt+Tab" to "alt+tab", "Copy" to "ctrl+c", "Paste" to "ctrl+v", "Select all" to "ctrl+a", "Undo" to "ctrl+z",
                "Save" to "ctrl+s", "Refresh" to "f5", "Full screen" to "f11", "Close window" to "alt+f4", "Desktop" to "win+d",
                "Task Manager" to "ctrl+shift+esc", "Tab" to "tab", "Backspace" to "backspace", "Delete" to "delete", "Enter" to "enter")
            for (chunk in sc.chunked(3)) {
                c.addView(row(*chunk.map { (l, k) -> kit.button(l) { key(k) } as View }.toTypedArray()), kit.lp(bottom = 6))
            }
        }
        c.addView(kit.section("Type"), kit.lp(top = 18, bottom = 6))
        c.addView(kit.button("Type text on " + devName, true) { typeDialog() })
        return sv
    }

    private fun media(): View {
        val (sv, c) = page()
        c.addView(kit.section("Playback"), kit.lp(bottom = 6))
        c.addView(row(kit.button("Previous") { send(act("media", "k" to "prev")) },
            kit.button("Play / Pause", true) { send(act("media", "k" to "playpause")) },
            kit.button("Next") { send(act("media", "k" to "next")) }))
        c.addView(kit.section("Volume"), kit.lp(top = 18, bottom = 6))
        val step = if (isPc) 2 else 1
        c.addView(row(kit.button("Volume -") { send(act("vol", "d" to -step)) }, kit.button("Mute") { send(act("vol", "d" to 0)) },
            kit.button("Volume +") { send(act("vol", "d" to step)) }))
        c.addView(kit.section("Brightness"), kit.lp(top = 18, bottom = 6))
        c.addView(row(kit.button("Dimmer") { send(act("bright", "d" to -10)) }, kit.button("Brighter") { send(act("bright", "d" to 10)) }))
        c.addView(kit.section("Clipboard"), kit.lp(top = 18, bottom = 6))
        val clipText = kit.text("", 12f, Theme.MUTED)
        c.addView(row(kit.button("Get clipboard") { send(act("clip.get")) { r -> clipText.text = r.optString("text", "(empty)") } },
            kit.button("Send mine") { inputDialog("Send to clipboard of $devName") { send(act("clip.set", "s" to it)) } }))
        c.addView(clipText, kit.lp(top = 6))
        return sv
    }

    private fun apps(): View {
        val (sv, c) = page()
        c.addView(kit.section("Open an app"), kit.lp(bottom = 6))
        val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        c.addView(list)
        send(act("apps")) { r ->
            val arr = r.optJSONArray("apps")
            if (arr == null || arr.length() == 0) { list.addView(kit.text("No app list from this device.", 13f, Theme.MUTED)); return@send }
            for (i in 0 until arr.length()) {
                val a = arr.getJSONObject(i)
                list.addView(kit.button(a.optString("name")) { send(act("launch", "id" to a.optString("id"))) }, kit.lp(bottom = 6))
            }
        }
        if (isPc) {
            c.addView(kit.section("Running programs"), kit.lp(top = 18, bottom = 6))
            val tasks = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            c.addView(tasks)
            fun load() {
                tasks.removeAllViews()
                send(act("tasks")) { r ->
                    val arr = r.optJSONArray("tasks") ?: return@send
                    if (arr.length() == 0) tasks.addView(kit.text("Nothing open.", 13f, Theme.MUTED))
                    for (i in 0 until arr.length()) {
                        val t = arr.getJSONObject(i)
                        val line = LinearLayout(this).apply { gravity = android.view.Gravity.CENTER_VERTICAL }
                        line.addView(kit.text(t.optString("title"), 13f), LinearLayout.LayoutParams(0, -2, 1f))
                        line.addView(kit.button("Close") {
                            send(act("kill", "id" to t.optString("id"))) { ui.postDelayed({ load() }, 800) }
                        })
                        tasks.addView(line, kit.lp(bottom = 6))
                    }
                }
            }
            load()
            c.addView(kit.button("Refresh list") { load() }, kit.lp(top = 6))
        }
        return sv
    }

    private fun power(): View {
        val (sv, c) = page()
        c.addView(kit.section("Screen"), kit.lp(bottom = 6))
        c.addView(kit.button("Watch screen live", true) {
            startActivity(Intent(this, ScreenViewActivity::class.java).putExtra("id", devId))
        })
        c.addView(kit.section("Power"), kit.lp(top = 18, bottom = 6))
        c.addView(row(kit.button("Lock") { send(act("power", "k" to "lock")) }, kit.button("Sleep") { send(act("power", "k" to "sleep")) },
            kit.button("Screen off") { send(act("power", "k" to "screenoff")) }))
        if (!isPc) {
            c.addView(kit.section("Find"), kit.lp(top = 18, bottom = 6))
            c.addView(kit.button("Ring this device (15 s)") { send(act("ring")) })
        }
        if (isPc) {
            c.addView(row(
                kit.button("Restart") { confirm("Restart $devName in 10 seconds?") { send(act("power", "k" to "restart")) } },
                kit.button("Shut down") { confirm("Shut down $devName in 10 seconds?") { send(act("power", "k" to "shutdown")) } },
                kit.button("Cancel") { send(act("power", "k" to "cancel")) }
            ), kit.lp(top = 6))
        }
        return sv
    }

    // ---------- small dialogs ----------

    private fun confirm(msg: String, go: () -> Unit) {
        AlertDialog.Builder(this).setMessage(msg).setPositiveButton("Yes") { _, _ -> go() }.setNegativeButton("No", null).show()
    }

    private fun inputDialog(title: String, go: (String) -> Unit) {
        val et = EditText(this).apply { inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE }
        AlertDialog.Builder(this).setTitle(title).setView(et)
            .setPositiveButton("Send") { _, _ -> go(et.text.toString()) }.setNegativeButton("Cancel", null).show()
    }

    private fun typeDialog() = inputDialog("Type on $devName") { send(act("text", "s" to it)) }

    // ---------- touchpad ----------

    /** One finger moves the pointer (smoothed and accelerated). Two fingers or the right strip scroll. */
    private inner class Pad : View(this@RemoteActivity) {
        private var lx = 0f
        private var ly = 0f
        private var sx = 0f
        private var sy = 0f
        private var downAt = 0L
        private var lastTapAt = 0L
        private var moved = false
        private var two = false
        private var strip = false
        private var dragging = false
        private var accX = 0f
        private var accY = 0f
        private var scrollAcc = 0f

        init { background = kit.shape(Theme.CARD2, Theme.LINE, 1, 16) }

        private fun udp(kind: String, a: Int, b: Int = 0) {
            val d = dev() ?: return
            sender.post { if (kind == "s") engine.udp(d, "s", a) else engine.udp(d, kind, a, b) }
        }

        override fun onDraw(c: android.graphics.Canvas) {
            super.onDraw(c)
            val p = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { color = Theme.LINE }
            c.drawRect(width * 0.88f, kit.dp(12).toFloat(), width * 0.88f + 2, height - kit.dp(12).toFloat(), p)
        }

        override fun onTouchEvent(e: MotionEvent): Boolean {
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    parent.requestDisallowInterceptTouchEvent(true)
                    lx = e.x; ly = e.y; sx = e.x; sy = e.y
                    downAt = System.currentTimeMillis()
                    moved = false; two = false; accX = 0f; accY = 0f; scrollAcc = 0f
                    strip = e.x > width * 0.88f
                    dragging = false
                    if (!strip && downAt - lastTapAt < 300) {
                        dragging = true
                        send(act("mdown", "k" to "l"))
                    }
                }
                MotionEvent.ACTION_POINTER_DOWN -> { two = true; ly = e.y; scrollAcc = 0f }
                MotionEvent.ACTION_MOVE -> {
                    if (e.pointerCount >= 2 || strip) {
                        val y = if (e.pointerCount >= 2) (e.getY(0) + e.getY(1)) / 2 else e.y
                        if (!moved && Math.abs(y - ly) < kit.dp(3)) return true
                        scrollAcc += (y - ly) / kit.dp(10)
                        ly = y
                        val n = scrollAcc.toInt()
                        if (n != 0) { moved = true; scrollAcc -= n; udp("s", n) }
                    } else if (!two) {
                        val dx = e.x - lx
                        val dy = e.y - ly
                        if (!moved && Math.hypot((e.x - sx).toDouble(), (e.y - sy).toDouble()) < kit.dp(5)) return true
                        moved = true
                        lx = e.x; ly = e.y
                        val speed = Math.hypot(dx.toDouble(), dy.toDouble()).toFloat()
                        val gain = 1.3f + Math.min(speed, 40f) / 40f * 1.7f
                        accX += dx * gain; accY += dy * gain
                        val ix = accX.toInt()
                        val iy = accY.toInt()
                        if (ix != 0 || iy != 0) { accX -= ix; accY -= iy; udp("m", ix, iy) }
                    }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    val now = System.currentTimeMillis()
                    if (dragging) send(act("mup", "k" to "l"))
                    else if (!moved && !strip && now - downAt < 250 && e.actionMasked == MotionEvent.ACTION_UP) {
                        send(act("click", "k" to if (two) "r" else "l"))
                        if (!two) lastTapAt = now
                    }
                    dragging = false
                }
            }
            return true
        }
    }
}
