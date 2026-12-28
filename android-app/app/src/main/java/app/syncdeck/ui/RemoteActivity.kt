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
        head.addView(kit.icon("back", 28, Theme.TEXT).also { kit.clickable(it, 14) { finish() }; it.setPadding(kit.dp(10), kit.dp(10), kit.dp(10), kit.dp(10)) }, LinearLayout.LayoutParams(kit.dp(48), kit.dp(48)))
        val tt = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(kit.dp(12), 0, 0, 0) }
        tt.addView(kit.text(devName, 18f, bold = true))
        status = kit.text("", 12f, Theme.MUTED)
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
        val names = listOf("Pad", "Keys", "Media", "Apps", "Power")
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
                if (r.optBoolean("ok", true)) say("") else say(r.optString("error", "Failed"), true)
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
        // shaped like a mouse: two wide buttons, the keyboard between them
        val keys = LinearLayout(this)
        keys.addView(kit.tile("mouse", "Left") { send(act("click", "k" to "l")) }, LinearLayout.LayoutParams(0, -2, 2f).apply { marginEnd = kit.dp(4) })
        keys.addView(kit.tile("keys", "Type") { typeDialog() }, LinearLayout.LayoutParams(0, -2, 1f))
        keys.addView(kit.tile("mouse", "Right") { send(act("click", "k" to "r")) }, LinearLayout.LayoutParams(0, -2, 2f).apply { marginStart = kit.dp(4) })
        col.addView(keys, kit.lp(top = 8))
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
            c.addView(kit.section("Full keyboard"), kit.lp(top = 18, bottom = 6))
            val mods = LinkedHashSet<String>()
            val modRow = LinearLayout(this)
            fun drawMods() {
                modRow.removeAllViews()
                for ((l, k) in listOf("Ctrl" to "ctrl", "Alt" to "alt", "Shift" to "shift", "Win" to "win"))
                    modRow.addView(kit.chip(l, k in mods) { if (!mods.add(k)) mods.remove(k); drawMods() }, kit.weight(3, 3))
            }
            drawMods()
            c.addView(modRow, kit.lp(bottom = 6))
            fun press(k: String) { send(act("key", "k" to (mods.toList() + k).joinToString("+"))); mods.clear(); drawMods() }
            val ks = listOf("Esc" to "esc", "Tab" to "tab", "Home" to "home", "End" to "end", "PgUp" to "pgup", "PgDn" to "pgdn", "Ins" to "insert", "Del" to "delete", "Space" to "space")
            for (chunk in ks.chunked(3)) c.addView(row(*chunk.map { (l, k) -> kit.button(l) { press(k) } as View }.toTypedArray()), kit.lp(bottom = 6))
            for (chunk in (1..12).map { "F$it" }.chunked(4)) c.addView(row(*chunk.map { f -> kit.button(f) { press(f.lowercase()) } as View }.toTypedArray()), kit.lp(bottom = 6))
            val one = EditText(this).apply {
                hint = "A-Z, 0-9"; filters = arrayOf(android.text.InputFilter.LengthFilter(1)); setTextColor(Theme.TEXT); setHintTextColor(Theme.MUTED)
                inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS; gravity = android.view.Gravity.CENTER
            }
            val r1 = LinearLayout(this)
            r1.addView(one, LinearLayout.LayoutParams(0, -2, 1f).apply { setMargins(kit.dp(3), 0, kit.dp(3), 0) })
            r1.addView(kit.button("Press key", true) { val t = one.text.toString(); if (t.isNotEmpty()) { press(t.lowercase()); one.setText("") } }, kit.weight(3, 3))
            c.addView(r1, kit.lp(bottom = 4))
            c.addView(kit.section("Shortcuts"), kit.lp(top = 18, bottom = 6))
            val sc = listOf("Alt+Tab" to "alt+tab", "Copy" to "ctrl+c", "Paste" to "ctrl+v", "Select all" to "ctrl+a", "Undo" to "ctrl+z",
                "Save" to "ctrl+s", "Refresh" to "f5", "Full screen" to "f11", "Close window" to "alt+f4", "Desktop" to "win+d",
                "Task Manager" to "ctrl+shift+esc", "Tab" to "tab", "Backspace" to "backspace", "Delete" to "delete", "Enter" to "enter")
            for (chunk in sc.chunked(3)) {
                c.addView(row(*chunk.map { (l, k) -> kit.button(l) { key(k) } as View }.toTypedArray()), kit.lp(bottom = 6))
            }
        }
        if (!isPc || Kit.isTv) {
            c.addView(kit.section("Type"), kit.lp(top = 18, bottom = 6))
            c.addView(kit.button("Keyboard", true) { typeDialog() })
        }
        return sv
    }

    private fun media(): View {
        val (sv, c) = page()
        c.addView(kit.section("Playback"), kit.lp(bottom = 6))
        c.addView(row(kit.tile("\u23EE", "Previous") { send(act("media", "k" to "prev")) },
            kit.tile("\u23EF", "Play") { send(act("media", "k" to "playpause")) },
            kit.tile("\u23ED", "Next") { send(act("media", "k" to "next")) }))
        c.addView(kit.tile("\uD83C\uDFA4", "Say a command") { listen() }, kit.lp(top = 10))
        c.addView(kit.tile("play", "Lock-screen buttons") {
            dev()?.let { app.syncdeck.core.MediaCard.show(this, it.id, devName) } ?: say("Device is offline", true)
        }, kit.lp(top = 8))
        if (isPc) {
            c.addView(kit.section("Slides"), kit.lp(top = 18, bottom = 6))
            c.addView(row(kit.tile("\u25C0", "Back") { key("left") }, kit.tile("screen", "Start show") { key("f5") },
                kit.tile("\u25B6", "Forward") { key("right") }))
        }
        c.addView(kit.section("Volume"), kit.lp(top = 18, bottom = 6))
        val step = if (isPc) 2 else 1
        val bar = android.widget.SeekBar(this).apply {
            max = 100
            setOnSeekBarChangeListener(object : android.widget.SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: android.widget.SeekBar, p: Int, user: Boolean) {}
                override fun onStartTrackingTouch(sb: android.widget.SeekBar) {}
                override fun onStopTrackingTouch(sb: android.widget.SeekBar) { send(act("vol", "v" to sb.progress)) }
            })
        }
        c.addView(bar, kit.lp(bottom = 6))
        send(act("state")) { r -> if (r.has("volume")) bar.progress = r.optInt("volume") }
        c.addView(row(kit.tile("\u2212", "Quieter") { send(act("vol", "d" to -step)) }, kit.tile("volume", "Mute") { send(act("vol", "d" to 0)) },
            kit.tile("+", "Louder") { send(act("vol", "d" to step)) }))
        if (devType != "tv") {
            c.addView(kit.section("Brightness"), kit.lp(top = 18, bottom = 6))
            c.addView(row(kit.button("Dimmer") { send(act("bright", "d" to -10)) }, kit.button("Brighter") { send(act("bright", "d" to 10)) }))
            c.addView(kit.section("Clipboard"), kit.lp(top = 18, bottom = 6))
            val clipText = kit.text("", 12f, Theme.MUTED)
            c.addView(row(kit.button("Get") { send(act("clip.get")) { r -> clipText.text = r.optString("text", "(empty)") } },
                kit.button("Send") { inputDialog("Send to clipboard of $devName") { send(act("clip.set", "s" to it)) } }))
            c.addView(clipText, kit.lp(top = 6))
        }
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
                        tasks.addView(line, kit.lp(bottom = 2))
                        fun win(k: String) = send(act("win", "id" to t.optString("id"), "k" to k))
                        tasks.addView(row(kit.tile("\u25B2", "Show") { win("front") }, kit.tile("\u25A2", "Full") { win("max") },
                            kit.tile("\u2581", "Hide") { win("min") }), kit.lp(bottom = 10))
                    }
                }
            }
            load()
            c.addView(kit.button("Refresh list") { load() }, kit.lp(top = 6))
        }
        return sv
    }

    /** Uses the phone's own speech recogniser, offline where the phone can. Only simple media words are obeyed. */
    private fun listen() {
        val i = android.content.Intent(android.speech.RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(android.speech.RecognizerIntent.EXTRA_LANGUAGE_MODEL, android.speech.RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            .putExtra("android.speech.extra.PREFER_OFFLINE", true)
        try {
            startActivityForResult(i, 61)
        } catch (_: android.content.ActivityNotFoundException) {
            android.widget.Toast.makeText(this, "This device has no speech input", android.widget.Toast.LENGTH_LONG).show()
        }
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: android.content.Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != 61 || resultCode != RESULT_OK) return
        val said = data?.getStringArrayListExtra(android.speech.RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()?.lowercase() ?: return
        fun has(vararg w: String) = w.any { said.contains(it) }
        val cmd = when {
            has("next", "পরের") -> act("media", "k" to "next")
            has("previous", "আগের") -> act("media", "k" to "prev")
            has("play", "pause", "চালাও", "থামাও") -> act("media", "k" to "playpause")
            has("louder", "volume up", "জোরে") -> act("vol", "d" to 10)
            has("quieter", "volume down", "আস্তে") -> act("vol", "d" to -10)
            has("mute", "চুপ") -> act("vol", "d" to 0)
            else -> null
        }
        if (cmd != null) send(cmd)
        android.widget.Toast.makeText(this, if (cmd != null) said else "Try: play, next, louder, mute", android.widget.Toast.LENGTH_SHORT).show()
    }

    private fun power(): View {
        val (sv, c) = page()
        c.addView(kit.section("Power"), kit.lp(bottom = 6))
        c.addView(row(kit.tile("check", "Lock") { send(act("power", "k" to "lock")) }, kit.tile("power", "Sleep") { send(act("power", "k" to "sleep")) },
            kit.tile("screen", "Screen off") { send(act("power", "k" to "screenoff")) }))
        if (!isPc) {
            c.addView(kit.button("Ring", true) { send(act("ring")) }, kit.lp(top = 12))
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
                        if (n != 0) { moved = true; scrollAcc -= n; udp("s", if (engine.config.padScrollFlip) -n else n) }
                    } else if (!two) {
                        val dx = e.x - lx
                        val dy = e.y - ly
                        if (!moved && Math.hypot((e.x - sx).toDouble(), (e.y - sy).toDouble()) < kit.dp(5)) return true
                        moved = true
                        lx = e.x; ly = e.y
                        val speed = Math.hypot(dx.toDouble(), dy.toDouble()).toFloat()
                        val gain = (1.3f + Math.min(speed, 40f) / 40f * 1.7f) * engine.config.padSpeed / 100f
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
