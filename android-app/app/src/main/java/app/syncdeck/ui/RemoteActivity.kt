package app.syncdeck.ui

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.os.Bundle
import android.text.InputType
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import app.syncdeck.core.Device
import app.syncdeck.core.Engine
import org.json.JSONObject

/** Controls another device: trackpad (PC), arrows/OK/Back, media, volume, brightness, text, apps, power. */
class RemoteActivity : Activity() {
    private lateinit var kit: Kit
    private lateinit var engine: Engine
    private lateinit var status: TextView
    private var devId = ""
    private var devName = ""
    private var devType = ""

    private fun dev(): Device? = engine.discovery.find(devId)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        engine = Engine.get(this)
        kit = Kit.of(this)
        devId = intent.getStringExtra("id") ?: ""
        val d = dev()
        devName = d?.name ?: engine.config.peers()[devId]?.name ?: "Device"
        devType = d?.type ?: engine.config.peers()[devId]?.type ?: "pc"
        setContentView(build())
    }

    override fun onResume() {
        super.onResume()
        engine.touch()
    }

    /** Sends one action on a background thread and shows a short error if it fails. */
    private fun send(body: JSONObject, onDone: ((JSONObject) -> Unit)? = null) {
        val d = dev() ?: run { status.text = "Device is offline"; return }
        Thread {
            val r = try { engine.ctl(d, body) } catch (e: Exception) { JSONObject().put("ok", false).put("error", "Cannot reach $devName") }
            runOnUiThread {
                status.text = if (r.optBoolean("ok", true)) "" else r.optString("error", "Failed")
                onDone?.invoke(r)
            }
        }.start()
    }

    private fun act(a: String, vararg kv: Pair<String, Any>): JSONObject {
        val o = JSONObject().put("a", a)
        for ((k, v) in kv) o.put(k, v)
        return o
    }

    private fun row(vararg views: View): LinearLayout {
        val r = LinearLayout(this)
        for (v in views) r.addView(v, kit.weight(3, 3))
        return r
    }

    private fun btn(label: String, primary: Boolean = false, go: () -> Unit) = kit.button(label, primary, go)

    private fun build(): View {
        val (scroll, root) = kit.page("Remote", devName)
        status = kit.text("", 13f, Theme.BAD)
        root.addView(status)
        root.addView(btn("Back to home") { finish() }, kit.lp(top = 8, bottom = 6))

        val isPc = devType == "pc"

        if (isPc && !Kit.isTv) {
            root.addView(kit.section("Trackpad"), kit.lp(top = 14, bottom = 8))
            root.addView(TrackPad(), LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, kit.dp(190)))
            root.addView(row(
                btn("Left click") { send(act("click", "k" to "l")) },
                btn("Right click") { send(act("click", "k" to "r")) }
            ), kit.lp(top = 8))
        }

        root.addView(kit.section("Navigate"), kit.lp(top = 18, bottom = 8))
        val key = { k: String -> send(act("key", "k" to k)) }
        root.addView(row(btn("Up") { key("up") }), kit.lp(bottom = 6))
        root.addView(row(btn("Left") { key("left") }, btn("OK", true) { key("enter") }, btn("Right") { key("right") }), kit.lp(bottom = 6))
        root.addView(row(btn("Down") { key("down") }), kit.lp(bottom = 6))
        root.addView(row(btn("Back") { key(if (isPc) "esc" else "back") }, btn("Home") { key("home") }))

        root.addView(kit.section("Media and sound"), kit.lp(top = 18, bottom = 8))
        root.addView(row(
            btn("Previous") { send(act("media", "k" to "prev")) },
            btn("Play / Pause", true) { send(act("media", "k" to "playpause")) },
            btn("Next") { send(act("media", "k" to "next")) }
        ), kit.lp(bottom = 6))
        val step = if (isPc) 2 else 1
        root.addView(row(
            btn("Volume -") { send(act("vol", "d" to -step)) },
            btn("Mute") { send(act("vol", "d" to 0)) },
            btn("Volume +") { send(act("vol", "d" to step)) }
        ), kit.lp(bottom = 6))
        root.addView(row(
            btn("Dimmer") { send(act("bright", "d" to -10)) },
            btn("Brighter") { send(act("bright", "d" to 10)) }
        ))

        root.addView(kit.section("Type and clipboard"), kit.lp(top = 18, bottom = 8))
        val input = EditText(this).apply {
            setTextColor(Theme.TEXT)
            setHintTextColor(Theme.MUTED)
            hint = "Type here"
            inputType = InputType.TYPE_CLASS_TEXT
            setPadding(kit.dp(14), kit.dp(12), kit.dp(14), kit.dp(12))
            background = kit.shape(Theme.CARD2, Theme.LINE, 1, 12)
            setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 16f * kit.scale)
        }
        root.addView(input)
        root.addView(row(
            btn("Type on device") { send(act("text", "s" to input.text.toString())) },
            btn("Send clipboard") { send(act("clip.set", "s" to input.text.toString())) },
            btn("Get clipboard") { send(act("clip.get")) { r -> if (r.has("text")) input.setText(r.optString("text")) } }
        ), kit.lp(top = 8))

        root.addView(kit.section("Apps and screen"), kit.lp(top = 18, bottom = 8))
        root.addView(row(
            btn("Open an app") { showApps() },
            btn("Watch screen") { startActivity(Intent(this, ScreenViewActivity::class.java).putExtra("id", devId)) }
        ), kit.lp(bottom = 6))
        root.addView(row(
            btn("Lock") { send(act("power", "k" to "lock")) },
            btn("Sleep") { send(act("power", "k" to "sleep")) },
            btn("Screen off") { send(act("power", "k" to "screenoff")) }
        ))
        return scroll
    }

    private fun showApps() {
        send(act("apps")) { r ->
            val arr = r.optJSONArray("apps")
            if (arr == null || arr.length() == 0) {
                Toast.makeText(this, "No app list from that device", Toast.LENGTH_SHORT).show()
                return@send
            }
            val names = Array(arr.length()) { arr.getJSONObject(it).optString("name") }
            AlertDialog.Builder(this)
                .setTitle("Open on $devName")
                .setItems(names) { _, i -> send(act("launch", "id" to arr.getJSONObject(i).optString("id"))) }
                .show()
        }
    }

    /** Move a finger to move the PC mouse. Two fingers scroll. A short tap clicks. */
    private inner class TrackPad : View(this@RemoteActivity) {
        private var lx = 0f
        private var ly = 0f
        private var downAt = 0L
        private var moved = false
        private var two = false
        private var scrollAcc = 0f

        init {
            background = kit.shape(Theme.CARD2, Theme.LINE, 1, 16)
        }

        override fun onTouchEvent(e: MotionEvent): Boolean {
            val d = dev() ?: return true
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    lx = e.x; ly = e.y; downAt = System.currentTimeMillis(); moved = false; two = false; scrollAcc = 0f
                }
                MotionEvent.ACTION_POINTER_DOWN -> { two = true; ly = e.y }
                MotionEvent.ACTION_MOVE -> {
                    if (e.pointerCount >= 2) {
                        scrollAcc += (e.y - ly) / 14f
                        ly = e.y
                        val n = scrollAcc.toInt()
                        if (n != 0) { moved = true; scrollAcc -= n; Thread { engine.udp(d, "s", n) }.start() }
                    } else if (!two) {
                        val dx = ((e.x - lx) * 1.8f).toInt()
                        val dy = ((e.y - ly) * 1.8f).toInt()
                        if (dx != 0 || dy != 0) {
                            if (Math.abs(e.x - lx) + Math.abs(e.y - ly) > 6) moved = true
                            lx = e.x; ly = e.y
                            Thread { engine.udp(d, "m", dx, dy) }.start()
                        }
                    }
                }
                MotionEvent.ACTION_UP -> {
                    if (!moved && System.currentTimeMillis() - downAt < 250) {
                        send(act("click", "k" to if (two) "r" else "l"))
                    }
                }
            }
            return true
        }
    }
}
