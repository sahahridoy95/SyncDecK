package app.syncdeck.ui

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.widget.TextView
import app.syncdeck.core.GameStream
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import app.syncdeck.core.Engine

/** Touch game pad that drives a PC (keys and mouse). Six layouts; tap Edit, then a control, to change its key. */
class GamepadActivity : Activity() {
    private class Ctl(val id: String, val label: String, val cx: Float, val cy: Float, val r: Float, val def: String)
    private class Lay(val ctls: List<Ctl>, val ls: Pair<Float, Float>?, val rs: Pair<Float, Float>?)

    private lateinit var engine: Engine
    private lateinit var kit: Kit
    private lateinit var pad: PadView
    private var devId = ""
    private var layout = "xbox"
    private var edit = false
    private var video = false
    private var lastHeld = 0
    private var tilt = false
    @Volatile private var tiltX = 0f
    @Volatile private var tiltY = 0f
    private var sm: android.hardware.SensorManager? = null
    private val gyro = object : android.hardware.SensorEventListener {
        override fun onSensorChanged(e: android.hardware.SensorEvent) {
            // phone held sideways: turning the phone left/right and up/down moves the aim
            tiltX = (-e.values[0] * 22f).coerceIn(-24f, 24f)
            tiltY = (-e.values[1] * 22f).coerceIn(-24f, 24f)
        }
        override fun onAccuracyChanged(s: android.hardware.Sensor?, a: Int) {}
    }

    @Suppress("DEPRECATION")
    private fun buzz() {
        try { (getSystemService(VIBRATOR_SERVICE) as? android.os.Vibrator)?.vibrate(12) } catch (_: Exception) {}
    }
    // a real gamepad (Bluetooth, USB or TV remote pad) feeds the same path as the touch controls
    private val extHeld = java.util.Collections.synchronizedSet(HashSet<String>())
    @Volatile private var exLx = 0f
    @Volatile private var exLy = 0f
    @Volatile private var exRx = 0f
    @Volatile private var exRy = 0f
    private var stream: GameStream? = null
    private lateinit var hud: TextView
    private lateinit var status: TextView
    private val net = HandlerThread("pad-send").also { it.start() }
    private val sender = Handler(net.looper)
    private val ui = Handler(Looper.getMainLooper())
    private val logicals = listOf("a", "b", "x", "y", "lb", "rb", "lt", "rt", "back", "start", "ls", "rs",
        "up", "down", "left", "right", "lu", "ld", "ll", "lr")
    private val layouts = listOf("xbox", "ps", "nintendo", "shooter", "racing", "action")

    private fun face(a: String, b: String, x: String, y: String, cx: Float, cy: Float, r: Float = 0.1f, d: Float = 0.13f) = listOf(
        Ctl("fa", a, cx, cy + d * 1.6f, r, "a"), Ctl("fb", b, cx + d, cy, r, "b"),
        Ctl("fx", x, cx - d, cy, r, "x"), Ctl("fy", y, cx, cy - d * 1.6f, r, "y"))

    private fun dpad(cx: Float, cy: Float, r: Float = 0.085f, d: Float = 0.12f) = listOf(
        Ctl("du", "^", cx, cy - d * 1.5f, r, "up"), Ctl("dd", "v", cx, cy + d * 1.5f, r, "down"),
        Ctl("dl", "<", cx - d, cy, r, "left"), Ctl("dr", ">", cx + d, cy, r, "right"))

    private fun shoulders(l1: String, l2: String, r1: String, r2: String) = listOf(
        Ctl("lb", l1, 0.07f, 0.2f, 0.07f, "lb"), Ctl("lt", l2, 0.07f, 0.38f, 0.07f, "lt"),
        Ctl("rb", r1, 0.93f, 0.2f, 0.07f, "rb"), Ctl("rt", r2, 0.93f, 0.38f, 0.07f, "rt"),
        Ctl("bk", "Back", 0.42f, 0.14f, 0.055f, "back"), Ctl("st", "Start", 0.58f, 0.14f, 0.055f, "start"))

    private fun lay(name: String): Lay = when (name) {
        "ps" -> Lay(shoulders("L1", "L2", "R1", "R2") + dpad(0.2f, 0.45f) + face("X", "O", "[]", "^", 0.8f, 0.5f), 0.38f to 0.78f, 0.62f to 0.78f)
        "nintendo" -> Lay(shoulders("L", "ZL", "R", "ZR") + dpad(0.2f, 0.7f) + face("B", "A", "Y", "X", 0.8f, 0.5f), 0.2f to 0.38f, 0.62f to 0.78f)
        "shooter" -> Lay(listOf(
            Ctl("fire", "Fire", 0.9f, 0.5f, 0.15f, "rt"), Ctl("aim", "Aim", 0.76f, 0.28f, 0.09f, "lt"),
            Ctl("jump", "Jump", 0.76f, 0.72f, 0.09f, "a"), Ctl("rel", "Reload", 0.9f, 0.18f, 0.08f, "x"),
            Ctl("cr", "Crouch", 0.4f, 0.8f, 0.08f, "ls"), Ctl("pr", "Prone", 0.4f, 0.55f, 0.08f, "rs"),
            Ctl("use", "Use", 0.55f, 0.8f, 0.08f, "rb"), Ctl("swap", "Swap", 0.55f, 0.55f, 0.08f, "y"),
            Ctl("map", "Map", 0.5f, 0.15f, 0.07f, "back"), Ctl("menu", "Menu", 0.62f, 0.15f, 0.07f, "start")), 0.16f to 0.62f, 0.64f to 0.62f)
        "racing" -> Lay(listOf(
            Ctl("sl", "<", 0.1f, 0.6f, 0.13f, "ll"), Ctl("sr", ">", 0.3f, 0.6f, 0.13f, "lr"),
            Ctl("gas", "Gas", 0.9f, 0.62f, 0.15f, "lu"), Ctl("brk", "Brake", 0.72f, 0.7f, 0.12f, "ld"),
            Ctl("hb", "Handbrake", 0.5f, 0.78f, 0.1f, "a"), Ctl("nos", "Boost", 0.72f, 0.38f, 0.09f, "b"),
            Ctl("cam", "Camera", 0.5f, 0.45f, 0.08f, "y"), Ctl("hn", "Horn", 0.9f, 0.28f, 0.08f, "x"),
            Ctl("pa", "Pause", 0.5f, 0.15f, 0.07f, "start")), null, null)
        "action" -> Lay(shoulders("LB", "LT", "RB", "RT") + dpad(0.2f, 0.72f) + face("A", "B", "X", "Y", 0.8f, 0.55f, 0.11f, 0.15f), 0.2f to 0.4f, null)
        else -> Lay(shoulders("LB", "LT", "RB", "RT") + dpad(0.36f, 0.78f) + face("A", "B", "X", "Y", 0.84f, 0.5f), 0.16f to 0.55f, 0.62f to 0.78f)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        @Suppress("DEPRECATION")
        window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_FULLSCREEN or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or
            View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or View.SYSTEM_UI_FLAG_LAYOUT_STABLE
        engine = Engine.get(this)
        kit = Kit.of(this)
        devId = intent.getStringExtra("id") ?: ""
        layout = engine.config.padLayout.takeIf { it in layouts } ?: "xbox"
        val root = FrameLayout(this)
        video = intent.getBooleanExtra("video", false)
        if (video) {
            root.setBackgroundColor(0xFF000000.toInt())
            val sv = SurfaceView(this)
            root.addView(sv, FrameLayout.LayoutParams(-1, -1, android.view.Gravity.CENTER))
            sv.holder.addCallback(object : SurfaceHolder.Callback {
                override fun surfaceCreated(h: SurfaceHolder) { startStream(h) }
                override fun surfaceChanged(h: SurfaceHolder, f: Int, w: Int, hh: Int) {}
                override fun surfaceDestroyed(h: SurfaceHolder) { stream?.stop(); stream = null }
            })
        }
        pad = PadView(this)
        root.addView(pad, FrameLayout.LayoutParams(-1, -1))
        if (Kit.isTv) pad.visibility = View.INVISIBLE
        val bar = LinearLayout(this)
        val name = kit.button(layout.uppercase()) {}
        name.setOnClickListener {
            layout = layouts[(layouts.indexOf(layout) + 1) % layouts.size]
            engine.config.padLayout = layout
            name.text = layout.uppercase()
            pad.reload()
        }
        val editBtn = kit.button("Edit keys") {}
        editBtn.setOnClickListener {
            edit = !edit
            editBtn.text = if (edit) "Done" else "Edit keys"
            pad.invalidate()
        }
        if (!Kit.isTv) {
            bar.addView(name, kit.weight(6, 6))
            bar.addView(editBtn, kit.weight(6, 6))
            sm = getSystemService(SENSOR_SERVICE) as? android.hardware.SensorManager
            if (sm?.getDefaultSensor(android.hardware.Sensor.TYPE_GYROSCOPE) != null) {
                val tiltBtn = kit.button("Tilt aim") {}
                tiltBtn.setOnClickListener {
                    tilt = !tilt
                    tiltBtn.text = if (tilt) "Tilt: on" else "Tilt aim"
                    if (tilt) sm?.registerListener(gyro, sm?.getDefaultSensor(android.hardware.Sensor.TYPE_GYROSCOPE), android.hardware.SensorManager.SENSOR_DELAY_GAME)
                    else { sm?.unregisterListener(gyro); tiltX = 0f; tiltY = 0f }
                }
                bar.addView(tiltBtn, kit.weight(6, 6))
            }
        }
        bar.addView(kit.button("Exit") { finish() }, kit.weight(6, 6))
        root.addView(bar, FrameLayout.LayoutParams(kit.dp(560), -2, android.view.Gravity.TOP or android.view.Gravity.CENTER_HORIZONTAL).apply { topMargin = kit.dp(4) })
        hud = kit.text("", 11f, 0xFFFFFFFF.toInt()).apply { setShadowLayer(4f, 0f, 0f, 0xFF000000.toInt()) }
        status = kit.text(if (video) "Starting the game picture..." else "", 15f, 0xFFFFFFFF.toInt(), true).apply { setShadowLayer(6f, 0f, 0f, 0xFF000000.toInt()); gravity = android.view.Gravity.CENTER }
        root.addView(hud, FrameLayout.LayoutParams(-2, -2, android.view.Gravity.BOTTOM or android.view.Gravity.CENTER_HORIZONTAL).apply { bottomMargin = kit.dp(4) })
        root.addView(status, FrameLayout.LayoutParams(-2, -2, android.view.Gravity.CENTER))
        setContentView(root)
    }

    override fun onResume() {
        super.onResume()
        engine.touch()
    }

    private fun keyLogical(code: Int): String? = when (code) {
        KeyEvent.KEYCODE_BUTTON_A -> "a"; KeyEvent.KEYCODE_BUTTON_B -> "b"
        KeyEvent.KEYCODE_BUTTON_X -> "x"; KeyEvent.KEYCODE_BUTTON_Y -> "y"
        KeyEvent.KEYCODE_BUTTON_L1 -> "lb"; KeyEvent.KEYCODE_BUTTON_R1 -> "rb"
        KeyEvent.KEYCODE_BUTTON_L2 -> "lt"; KeyEvent.KEYCODE_BUTTON_R2 -> "rt"
        KeyEvent.KEYCODE_BUTTON_SELECT -> "back"; KeyEvent.KEYCODE_BUTTON_START -> "start"
        KeyEvent.KEYCODE_BUTTON_THUMBL -> "ls"; KeyEvent.KEYCODE_BUTTON_THUMBR -> "rs"
        KeyEvent.KEYCODE_DPAD_UP -> "up"; KeyEvent.KEYCODE_DPAD_DOWN -> "down"
        KeyEvent.KEYCODE_DPAD_LEFT -> "left"; KeyEvent.KEYCODE_DPAD_RIGHT -> "right"
        else -> null
    }

    override fun dispatchKeyEvent(e: KeyEvent): Boolean {
        val isPad = (e.source and InputDevice.SOURCE_GAMEPAD) == InputDevice.SOURCE_GAMEPAD ||
            (e.source and InputDevice.SOURCE_DPAD) == InputDevice.SOURCE_DPAD || (e.source and InputDevice.SOURCE_JOYSTICK) != 0
        val l = keyLogical(e.keyCode)
        if (video && isPad && l != null) {
            if (e.action == KeyEvent.ACTION_DOWN) extHeld.add(l) else if (e.action == KeyEvent.ACTION_UP) extHeld.remove(l)
            return true
        }
        return super.dispatchKeyEvent(e)
    }

    override fun dispatchGenericMotionEvent(e: MotionEvent): Boolean {
        if (video && (e.source and InputDevice.SOURCE_JOYSTICK) == InputDevice.SOURCE_JOYSTICK && e.action == MotionEvent.ACTION_MOVE) {
            fun ax(a: Int): Float { val v = e.getAxisValue(a); return if (Math.abs(v) < 0.15f) 0f else v }
            exLx = ax(MotionEvent.AXIS_X); exLy = ax(MotionEvent.AXIS_Y)
            exRx = ax(MotionEvent.AXIS_Z); exRy = ax(MotionEvent.AXIS_RZ)
            fun set(k: String, on: Boolean) { if (on) extHeld.add(k) else extHeld.remove(k) }
            set("left", e.getAxisValue(MotionEvent.AXIS_HAT_X) < -0.5f); set("right", e.getAxisValue(MotionEvent.AXIS_HAT_X) > 0.5f)
            set("up", e.getAxisValue(MotionEvent.AXIS_HAT_Y) < -0.5f); set("down", e.getAxisValue(MotionEvent.AXIS_HAT_Y) > 0.5f)
            set("lt", e.getAxisValue(MotionEvent.AXIS_LTRIGGER) > 0.5f || e.getAxisValue(MotionEvent.AXIS_BRAKE) > 0.5f)
            set("rt", e.getAxisValue(MotionEvent.AXIS_RTRIGGER) > 0.5f || e.getAxisValue(MotionEvent.AXIS_GAS) > 0.5f)
            return true
        }
        return super.dispatchGenericMotionEvent(e)
    }

    private fun startStream(h: SurfaceHolder) {
        val d = engine.discovery.find(devId)
        if (d == null) { status.text = "The PC is not reachable"; return }
        val q = intent.getStringExtra("q") ?: "balanced"
        val w = intent.getIntExtra("w", 1280)
        val ht = intent.getIntExtra("h", 720)
        val fps = intent.getIntExtra("fps", 60)
        stream = GameStream(engine, d, h.surface, w, ht, fps, q,
            onInfo = { t -> ui.post { hud.text = t } },
            onError = { t -> ui.post { status.text = t } },
            onFirstFrame = { ui.post { status.text = "" } })
        stream?.start()
    }

    override fun onDestroy() {
        try { sm?.unregisterListener(gyro) } catch (_: Exception) {}
        stream?.stop()
        super.onDestroy()
        send("", 0, 0, true)
        net.quitSafely()
    }

    private var lastBtns = "x"
    private fun send(btns: String, dx: Int, dy: Int, force: Boolean = false) {
        val d = engine.discovery.find(devId) ?: return
        if (!force && btns == lastBtns && dx == 0 && dy == 0) return
        lastBtns = btns
        sender.post { engine.udp(d, "pad", btns, dx, dy) }
    }

    private inner class PadView(c: Context) : View(c) {
        private var cur = lay(layout)
        private var map = engine.config.padMap(layout)
        private val owner = HashMap<Int, String>() // pointer id -> control id, "ls" or "rs"
        private val pos = HashMap<Int, Pair<Float, Float>>()
        private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
        private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = kit.dp(2).toFloat() }
        private val txt = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER; typeface = Typeface.DEFAULT_BOLD }
        private val tick = object : Runnable {
            override fun run() { push(); ui.postDelayed(this, 33) }
        }

        init {
            if (!video) setBackgroundColor(Theme.BG)
            ui.post(tick)
        }

        override fun onDetachedFromWindow() {
            super.onDetachedFromWindow()
            ui.removeCallbacks(tick)
        }

        fun reload() {
            cur = lay(layout)
            map = engine.config.padMap(layout)
            owner.clear(); pos.clear()
            invalidate()
        }

        /** Over live video the buttons let the picture show through. */
        private fun see(col: Int) = if (video) (col and 0x00FFFFFF) or (0x70 shl 24) else col

        private fun logical(c: Ctl) = map[c.id] ?: c.def
        private fun stickR() = height * 0.17f

        private fun center(p: Pair<Float, Float>) = Pair(p.first * width, p.second * height)

        private fun push() {
            val held = LinkedHashSet<String>()
            var dx = 0
            var dy = 0
            for ((pid, who) in owner) {
                val p = pos[pid] ?: continue
                when (who) {
                    "ls", "rs" -> {
                        val s = (if (who == "ls") cur.ls else cur.rs) ?: continue
                        val (cx, cy) = center(s)
                        var vx = (p.first - cx) / stickR()
                        var vy = (p.second - cy) / stickR()
                        val m = Math.hypot(vx.toDouble(), vy.toDouble()).toFloat()
                        if (m > 1f) { vx /= m; vy /= m }
                        if (who == "ls") {
                            if (vx < -0.4f) held.add("ll"); if (vx > 0.4f) held.add("lr")
                            if (vy < -0.4f) held.add("lu"); if (vy > 0.4f) held.add("ld")
                        } else {
                            dx = (vx * 16).toInt(); dy = (vy * 16).toInt()
                        }
                    }
                    else -> cur.ctls.firstOrNull { it.id == who }?.let { held.add(logical(it)) }
                }
            }
            held.addAll(extHeld)
            if (exLx < -0.4f) held.add("ll"); if (exLx > 0.4f) held.add("lr")
            if (exLy < -0.4f) held.add("lu"); if (exLy > 0.4f) held.add("ld")
            if (dx == 0 && dy == 0) { dx = (exRx * 16).toInt(); dy = (exRy * 16).toInt() }
            if (tilt && dx == 0 && dy == 0) { dx = tiltX.toInt(); dy = tiltY.toInt() }
            if (held.size > lastHeld) buzz()
            lastHeld = held.size
            send(held.joinToString(","), dx, dy)
            invalidate()
        }

        private fun hitCtl(x: Float, y: Float): Ctl? =
            cur.ctls.firstOrNull { Math.hypot((x - it.cx * width).toDouble(), (y - it.cy * height).toDouble()) <= it.r * height * 1.15 }

        private fun hitStick(x: Float, y: Float): String? {
            val r = stickR() * 1.5
            cur.ls?.let { val (cx, cy) = center(it); if (Math.hypot((x - cx).toDouble(), (y - cy).toDouble()) <= r) return "ls" }
            cur.rs?.let { val (cx, cy) = center(it); if (Math.hypot((x - cx).toDouble(), (y - cy).toDouble()) <= r) return "rs" }
            return null
        }

        override fun onTouchEvent(e: MotionEvent): Boolean {
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                    val i = e.actionIndex
                    val id = e.getPointerId(i)
                    val x = e.getX(i)
                    val y = e.getY(i)
                    val c = hitCtl(x, y)
                    if (edit) {
                        if (c != null) chooseKey(c)
                    } else {
                        val who = c?.id ?: hitStick(x, y)
                        if (who != null) { owner[id] = who; pos[id] = x to y }
                    }
                }
                MotionEvent.ACTION_MOVE -> for (i in 0 until e.pointerCount) pos[e.getPointerId(i)] = e.getX(i) to e.getY(i)
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> { owner.clear(); pos.clear() }
                MotionEvent.ACTION_POINTER_UP -> { val id = e.getPointerId(e.actionIndex); owner.remove(id); pos.remove(id) }
            }
            push()
            return true
        }

        private fun chooseKey(c: Ctl) {
            val names = logicals.map { keyName(it) }.toTypedArray()
            AlertDialog.Builder(this@GamepadActivity)
                .setTitle("Key for " + c.label)
                .setItems(names) { _, i ->
                    val m = HashMap(map)
                    m[c.id] = logicals[i]
                    engine.config.setPadMap(layout, m)
                    map = m
                    invalidate()
                }.show()
        }

        private fun keyName(l: String) = when (l) {
            "lu" -> "Left stick up"; "ld" -> "Left stick down"; "ll" -> "Left stick left"; "lr" -> "Left stick right"
            "ls" -> "Left stick press"; "rs" -> "Right stick press"; "lt" -> "Left trigger"; "rt" -> "Right trigger"
            "lb" -> "Left bumper"; "rb" -> "Right bumper"; "up", "down", "left", "right" -> "D-pad $l"
            else -> l.replaceFirstChar { it.uppercase() }
        }

        override fun onDraw(c: Canvas) {
            val held = owner.values.toSet()
            for (ctl in cur.ctls) {
                val on = ctl.id in held
                val x = ctl.cx * width
                val y = ctl.cy * height
                val r = ctl.r * height
                fill.color = if (on) Theme.ACCENT else see(Theme.CARD)
                c.drawCircle(x, y, r, fill)
                line.color = if (edit) Theme.OK else if (on) Theme.ACCENT else Theme.LINE
                c.drawCircle(x, y, r, line)
                txt.color = if (on) Theme.ON else Theme.TEXT
                txt.textSize = Math.min(r * 0.55f, kit.dp(15).toFloat() * 1.3f)
                c.drawText(ctl.label, x, y + txt.textSize / 3, txt)
                if (edit) {
                    txt.color = Theme.MUTED
                    txt.textSize = kit.dp(10).toFloat()
                    c.drawText(logical(ctl), x, y + r + txt.textSize + 2, txt)
                }
            }
            for ((who, s) in listOf("ls" to cur.ls, "rs" to cur.rs)) {
                if (s == null) continue
                val (cx, cy) = center(s)
                fill.color = see(Theme.CARD)
                c.drawCircle(cx, cy, stickR(), fill)
                line.color = Theme.LINE
                c.drawCircle(cx, cy, stickR(), line)
                var tx = cx
                var ty = cy
                for ((pid, w) in owner) if (w == who) pos[pid]?.let {
                    var vx = it.first - cx
                    var vy = it.second - cy
                    val m = Math.hypot(vx.toDouble(), vy.toDouble()).toFloat()
                    if (m > stickR()) { vx = vx / m * stickR(); vy = vy / m * stickR() }
                    tx = cx + vx; ty = cy + vy
                }
                fill.color = Theme.ACCENT
                c.drawCircle(tx, ty, stickR() * 0.45f, fill)
            }
            if (cur.rs != null && !edit) {
                txt.color = Theme.MUTED
                txt.textSize = kit.dp(10).toFloat()
                val (cx, cy) = center(cur.rs!!)
                c.drawText("mouse look", cx, cy + stickR() + txt.textSize + 4, txt)
            }
        }
    }
}
