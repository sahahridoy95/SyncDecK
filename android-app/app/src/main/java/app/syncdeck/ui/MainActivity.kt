package app.syncdeck.ui

import android.app.Activity
import android.app.Dialog
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import app.syncdeck.R
import app.syncdeck.core.Device
import app.syncdeck.core.Engine
import app.syncdeck.core.ScreenFeed
import app.syncdeck.core.ScreenService
import app.syncdeck.core.SyncService
import org.json.JSONObject

/** Home screen. Phone: touch cards. TV: bigger cards that work with the remote's D-pad. */
class MainActivity : Activity() {
    private val handler = Handler(Looper.getMainLooper())
    private lateinit var engine: Engine
    private lateinit var kit: Kit
    private lateinit var devicesBox: LinearLayout
    private lateinit var banner: TextView
    private lateinit var transfersBox: LinearLayout
    private lateinit var offCard: LinearLayout
    private var shareBtn: TextView? = null
    private var lastSig = ""
    private var themeSig = ""

    private val tick = object : Runnable {
        override fun run() {
            engine.touch()
            refresh()
            handler.postDelayed(this, 1000)
        }
    }

    private fun sigOfTheme() = engine.config.mode + engine.config.accent

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        engine = Engine.get(this)
        kit = Kit.of(this)
        themeSig = sigOfTheme()
        askPermissions()
        SyncService.start(this)
        setContentView(build())
    }

    private fun askPermissions() {
        if (Build.VERSION.SDK_INT < 23) return
        val want = ArrayList<String>()
        if (Build.VERSION.SDK_INT >= 33) {
            want += listOf("android.permission.POST_NOTIFICATIONS", "android.permission.READ_MEDIA_VIDEO",
                "android.permission.READ_MEDIA_AUDIO", "android.permission.READ_MEDIA_IMAGES")
        } else {
            want += "android.permission.READ_EXTERNAL_STORAGE"
            if (Build.VERSION.SDK_INT <= 28) want += "android.permission.WRITE_EXTERNAL_STORAGE"
        }
        val missing = want.filter { checkSelfPermission(it) != 0 }
        if (missing.isNotEmpty()) requestPermissions(missing.toTypedArray(), 1)
    }

    override fun onResume() {
        super.onResume()
        if (themeSig != sigOfTheme()) { recreate(); return }
        engine.touch()
        SyncService.start(this)
        lastSig = ""
        handler.post(tick)
    }

    override fun onPause() {
        handler.removeCallbacks(tick)
        super.onPause()
    }

    // ---------- screen ----------

    private fun build(): View {
        val (scroll, root) = kit.page("SyncDecK", engine.self.name)
        root.removeAllViews()
        val head = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        head.addView(ImageView(this).apply { setImageResource(R.drawable.ic_logo) }, LinearLayout.LayoutParams(kit.dp(46), kit.dp(46)))
        val titles = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(kit.dp(12), 0, 0, 0) }
        titles.addView(kit.text("SyncDecK", 24f, bold = true))
        titles.addView(kit.text(engine.self.name, 13f, Theme.MUTED))
        head.addView(titles, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        head.addView(kit.button("Settings") { startActivity(Intent(this, SettingsActivity::class.java)) })
        root.addView(head)

        banner = kit.text("", 16f, Theme.ACCENT, true).apply {
            gravity = Gravity.CENTER
            setPadding(kit.dp(14), kit.dp(14), kit.dp(14), kit.dp(14))
            background = kit.shape(Theme.CARD, Theme.ACCENT, 2, 16)
            visibility = View.GONE
        }
        root.addView(banner, kit.lp(top = 16))

        offCard = kit.card().apply { visibility = View.GONE }
        offCard.addView(kit.text("SyncDecK is switched off", 16f, bold = true))
        offCard.addView(kit.text("Other devices cannot see this one.", 13f, Theme.MUTED))
        offCard.addView(kit.button("Turn on", true) {
            engine.config.paused = false
            SyncService.start(this)
            refresh()
        }, kit.lp(top = 10))
        root.addView(offCard, kit.lp(top = 14))

        root.addView(kit.section("Devices on this Wi-Fi"), kit.lp(top = 22, bottom = 8))
        devicesBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(devicesBox)

        root.addView(kit.section("Quick actions"), kit.lp(top = 22, bottom = 8))
        val row = LinearLayout(this)
        if (!Kit.isTv) {
            val b = kit.button("Share my screen") { toggleShare() }
            shareBtn = b
            row.addView(b, kit.weight())
        }
        row.addView(kit.button("Pause all") { everyone(JSONObject().put("a", "media").put("k", "playpause")) }, kit.weight())
        row.addView(kit.button("Mute all") { everyone(JSONObject().put("a", "vol").put("d", 0)) }, kit.weight())
        root.addView(row)

        root.addView(kit.section("Transfers"), kit.lp(top = 22, bottom = 8))
        transfersBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(transfersBox)

        val quit = kit.button("Quit SyncDecK") {
            stopService(Intent(this, SyncService::class.java))
            ScreenService.stop(this)
            finishAndRemoveTask()
        }
        quit.setTextColor(Theme.BAD)
        root.addView(quit, kit.lp(top = 26))
        return scroll
    }

    private fun toggleShare() {
        if (ScreenFeed.running) {
            ScreenService.stop(this)
            Toast.makeText(this, "Screen sharing stopped", Toast.LENGTH_SHORT).show()
        } else {
            startActivity(Intent(this, ScreenShareActivity::class.java))
        }
    }

    private fun everyone(body: JSONObject) {
        val list = engine.discovery.online().filter { engine.config.isPaired(it.id) }
        if (list.isEmpty()) {
            Toast.makeText(this, "No connected devices", Toast.LENGTH_SHORT).show()
            return
        }
        for (d in list) Thread { try { engine.ctl(d, body) } catch (_: Exception) {} }.start()
        Toast.makeText(this, "Sent to ${list.size} device(s)", Toast.LENGTH_SHORT).show()
    }

    // ---------- live refresh ----------

    private fun refresh() {
        offCard.visibility = if (engine.config.active()) View.GONE else View.VISIBLE
        shareBtn?.text = if (ScreenFeed.running) "Stop sharing" else "Share my screen"
        val p = engine.pendingCode()
        if (p != null) {
            val c = p.first
            banner.text = "${p.second} wants to pair\nType this code on it: ${c.substring(0, 3)} ${c.substring(3)}"
            banner.visibility = View.VISIBLE
        } else {
            banner.visibility = View.GONE
        }
        showTransfers()
        val online = engine.discovery.online()
        val ids = online.map { it.id }.toSet()
        val offline = engine.config.peers().values.filter { it.id !in ids }
        val sig = online.joinToString { it.id + engine.config.isPaired(it.id) } + "|" + offline.joinToString { it.id }
        if (sig == lastSig) return
        lastSig = sig
        devicesBox.removeAllViews()
        for (d in online) devicesBox.addView(deviceView(d.name, d.type, engine.config.isPaired(d.id), true, d))
        for (o in offline) devicesBox.addView(deviceView(o.name, o.type, true, false, null))
        if (devicesBox.childCount == 0) {
            devicesBox.addView(kit.text("Looking for devices. Open SyncDecK on another device on this Wi-Fi.", 14f, Theme.MUTED))
        }
    }

    private fun showTransfers() {
        transfersBox.removeAllViews()
        val list = engine.transfers.toList().asReversed()
        if (list.isEmpty()) {
            transfersBox.addView(kit.text("No transfers yet.", 14f, Theme.MUTED))
            return
        }
        for (t in list.take(6)) {
            val arrow = if (t.dir == "down") "Down" else "Up"
            val state = when {
                t.status == "error" -> "failed: ${t.err}"
                t.status == "done" -> "done"
                t.total > 0 -> "${Kit.size(t.done)} / ${Kit.size(t.total)}"
                else -> Kit.size(t.done)
            }
            val col = if (t.status == "error") Theme.BAD else if (t.status == "done") Theme.OK else Theme.TEXT
            transfersBox.addView(kit.text("$arrow  ${t.name}  -  ${t.peer}  -  $state", 13f, col).apply {
                setPadding(0, kit.dp(4), 0, kit.dp(4))
            })
        }
    }

    private fun typeName(t: String) = when (t) { "tv" -> "TV"; "pc" -> "PC"; else -> "Phone" }

    private fun deviceView(name: String, type: String, paired: Boolean, online: Boolean, dev: Device?): View {
        val status = when { paired && online -> "Connected - tap to open"; paired -> "Offline"; else -> "Tap to pair" }
        val v = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(kit.dp(16), kit.dp(14), kit.dp(16), kit.dp(14))
        }
        v.addView(kit.text(name, 17f, bold = true))
        v.addView(kit.text("${typeName(type)}  -  $status", 13f, if (paired && online) Theme.OK else if (paired) Theme.MUTED else Theme.ACCENT))
        kit.clickable(v, 16) {
            if (dev == null) return@clickable
            if (!paired) startPair(dev) else actions(dev)
        }
        v.layoutParams = kit.lp(top = 4, bottom = 4)
        return v
    }

    /** What to do with a connected device. */
    private fun actions(dev: Device) {
        val dialog = Dialog(this)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(kit.dp(22), kit.dp(20), kit.dp(22), kit.dp(20))
            setBackgroundColor(Theme.BG)
        }
        col.addView(kit.text(dev.name, 18f, bold = true))
        col.addView(kit.text(typeName(dev.type), 13f, Theme.MUTED))
        fun add(label: String, primary: Boolean = false, go: () -> Unit) {
            col.addView(kit.button(label, primary) { dialog.dismiss(); go() }, kit.lp(top = 10, w = kit.dp(280)))
        }
        add("Files, videos and photos", true) {
            startActivity(Intent(this, BrowserActivity::class.java).putExtra("id", dev.id).putExtra("name", dev.name))
        }
        add("Remote control") {
            startActivity(Intent(this, RemoteActivity::class.java).putExtra("id", dev.id))
        }
        add("Watch its screen") {
            startActivity(Intent(this, ScreenViewActivity::class.java).putExtra("id", dev.id))
        }
        if (dev.type == "pc" && !Kit.isTv) add("Use phone as game pad") {
            startActivity(Intent(this, GamepadActivity::class.java).putExtra("id", dev.id))
        }
        add("Close") {}
        dialog.setContentView(col)
        dialog.show()
    }

    // ---------- pairing ----------

    private fun startPair(dev: Device) {
        Toast.makeText(this, "Asking ${dev.name}...", Toast.LENGTH_SHORT).show()
        Thread {
            val err = engine.requestPair(dev)
            runOnUiThread {
                if (err != null) Toast.makeText(this, err, Toast.LENGTH_LONG).show() else showPinPad(dev)
            }
        }.start()
    }

    /** Big on-screen number pad: works with a touch screen and with a TV remote. */
    private fun showPinPad(dev: Device) {
        val dialog = Dialog(this)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        var digits = ""
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(kit.dp(24), kit.dp(20), kit.dp(24), kit.dp(20))
            setBackgroundColor(Theme.BG)
        }
        col.addView(kit.text("Type the code shown on ${dev.name}", 16f, Theme.TEXT, true).apply { gravity = Gravity.CENTER })
        val display = kit.text("", 30f, Theme.ACCENT, true).apply { gravity = Gravity.CENTER }
        val msg = kit.text("", 13f, Theme.BAD).apply { gravity = Gravity.CENTER }
        fun redraw() { display.text = digits.padEnd(6, '-').toList().joinToString(" ") }
        redraw()
        col.addView(display, kit.lp(top = 12, bottom = 4))
        col.addView(msg)

        fun key(label: String, action: () -> Unit): View =
            kit.button(label) { action() }.also {
                it.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 22f * kit.scale)
                it.layoutParams = LinearLayout.LayoutParams(kit.dp(76), kit.dp(60)).apply { setMargins(kit.dp(4), kit.dp(4), kit.dp(4), kit.dp(4)) }
            }

        fun submit() {
            if (digits.length != 6) { msg.text = "Enter all 6 digits"; return }
            msg.setTextColor(Theme.MUTED); msg.text = "Checking..."
            Thread {
                val err = engine.confirmPair(dev, digits)
                runOnUiThread {
                    if (err == null) {
                        dialog.dismiss()
                        Toast.makeText(this, "Paired with ${dev.name}", Toast.LENGTH_SHORT).show()
                        lastSig = ""
                    } else {
                        msg.setTextColor(Theme.BAD); msg.text = err
                        digits = ""; redraw()
                    }
                }
            }.start()
        }

        val layout = listOf(listOf("1", "2", "3"), listOf("4", "5", "6"), listOf("7", "8", "9"), listOf("DEL", "0", "OK"))
        for (r in layout) {
            val row = LinearLayout(this)
            for (k in r) {
                row.addView(key(k) {
                    when (k) {
                        "DEL" -> if (digits.isNotEmpty()) digits = digits.dropLast(1)
                        "OK" -> submit()
                        else -> if (digits.length < 6) digits += k
                    }
                    redraw()
                })
            }
            col.addView(row)
        }
        dialog.setContentView(col)
        dialog.show()
    }
}
