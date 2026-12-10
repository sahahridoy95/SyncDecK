package app.syncdeck.ui

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import app.syncdeck.core.Engine
import org.json.JSONObject

/** Everything one device can do, in one place: big icon buttons. */
class DeviceActivity : Activity() {
    private lateinit var kit: Kit
    private lateinit var engine: Engine
    private var devId = ""
    private var devName = "Device"
    private var devType = "pc"
    private lateinit var warn: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        kit = Kit.of(this)
        engine = Engine.get(this)
        devId = intent.getStringExtra("id") ?: ""
        val d = engine.discovery.find(devId)
        val peer = engine.config.peers()[devId]
        devName = d?.name ?: peer?.name ?: "Device"
        devType = d?.type ?: peer?.type ?: "pc"

        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(kit.dp(18), kit.dp(20), kit.dp(18), kit.dp(24)) }
        val head = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        head.addView(kit.icon("back", 28, Theme.TEXT).also { kit.clickable(it, 14) { finish() }; it.setPadding(kit.dp(10), kit.dp(10), kit.dp(10), kit.dp(10)) },
            LinearLayout.LayoutParams(kit.dp(48), kit.dp(48)))
        head.addView(kit.badge(devType), LinearLayout.LayoutParams(kit.dp(46), kit.dp(46)).apply { leftMargin = kit.dp(10) })
        val nm = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(kit.dp(12), 0, 0, 0) }
        nm.addView(kit.text(devName, 20f, bold = true))
        nm.addView(kit.text(if (d != null) "Connected" else "Offline", 12f, if (d != null) Theme.OK else Theme.MUTED))
        head.addView(nm)
        col.addView(head)

        warn = kit.text("", 13f, Theme.BAD).apply { visibility = View.GONE }
        col.addView(warn, kit.lp(top = 12))

        val tiles = ArrayList<Triple<String, String, () -> Unit>>()
        fun add(i: String, l: String, g: () -> Unit) { tiles.add(Triple(i, l, g)) }
        add("folder", "Files") {
            startActivity(Intent(this, BrowserActivity::class.java).putExtra("id", devId).putExtra("name", devName))
        }
        add("remote", "Remote") { startActivity(Intent(this, RemoteActivity::class.java).putExtra("id", devId)) }
        add("screen", "Watch screen") { startActivity(Intent(this, ScreenViewActivity::class.java).putExtra("id", devId)) }
        if (devType == "pc" && !Kit.isTv) add("pad", "Game pad") { startActivity(Intent(this, GamepadActivity::class.java).putExtra("id", devId)) }
        if (devType != "pc") add("bell", "Ring") { send(JSONObject().put("a", "ring")) }
        for (pair in tiles.chunked(2)) {
            val row = LinearLayout(this)
            for ((icon, label, go) in pair) row.addView(tile(icon, label, go), LinearLayout.LayoutParams(0, kit.dp(120), 1f).apply { setMargins(kit.dp(6), kit.dp(6), kit.dp(6), kit.dp(6)) })
            if (pair.size == 1) row.addView(View(this), LinearLayout.LayoutParams(0, kit.dp(120), 1f))
            col.addView(row, kit.lp(top = 8))
        }
        setContentView(ScrollView(this).apply { setBackgroundColor(Theme.BG); isFillViewport = true; addView(col) })
        checkState()
    }

    private fun tile(icon: String, label: String, go: () -> Unit): View {
        val c = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER }
        c.addView(kit.icon(icon, 34))
        c.addView(kit.text(label, 15f, Theme.TEXT, true).apply { gravity = Gravity.CENTER }, kit.lp(top = 8))
        kit.clickable(c, 18, false) { go() }
        return c
    }

    private fun send(b: JSONObject) {
        val d = engine.discovery.find(devId) ?: return
        Thread { try { engine.ctl(d, b) } catch (_: Exception) {} }.start()
    }

    /** Asks the device what it currently allows, and warns if a TV has its remote service off. */
    private fun checkState() {
        val d = engine.discovery.find(devId) ?: return
        Thread {
            try {
                val r = engine.ctl(d, JSONObject().put("a", "state"))
                if (devType == "tv" && r.optBoolean("ok", false) && !r.optBoolean("canInject", true)) {
                    runOnUiThread {
                        warn.text = "TV keys are off. On the TV open SyncDecK, Settings, then turn on TV remote service."
                        warn.visibility = View.VISIBLE
                    }
                }
            } catch (_: Exception) {
            }
        }.start()
    }

    override fun onResume() { super.onResume(); engine.touch() }
}
