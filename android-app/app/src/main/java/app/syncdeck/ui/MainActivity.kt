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
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import app.syncdeck.R
import app.syncdeck.core.Device
import app.syncdeck.core.Engine
import app.syncdeck.core.ScreenFeed
import app.syncdeck.core.ScreenService
import app.syncdeck.core.Updater
import app.syncdeck.core.SyncService
import org.json.JSONObject

/**
 * Home. Four tabs:
 *  Devices  - who is on the Wi-Fi, pair with them
 *  Library  - browse and play files, photos and music on a device; transfers
 *  Control  - remote, screen, game pad, quick actions
 *  Settings - look, power, speed, about
 */
class MainActivity : Activity() {
    private val handler = Handler(Looper.getMainLooper())
    private lateinit var engine: Engine
    private lateinit var kit: Kit
    private lateinit var content: FrameLayout
    private lateinit var tabBar: LinearLayout
    private var tab = 0
    private var banner: TextView? = null
    private var offCard: LinearLayout? = null
    private var devicesBox: LinearLayout? = null
    private var transfersBox: LinearLayout? = null
    private var shareBtn: TextView? = null
    private var lastSig = ""
    private var themeSig = ""
    private var updateBox: LinearLayout? = null
    private var updateInfo: Updater.Info? = null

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
        tab = if (intent.hasExtra("tab")) intent.getIntExtra("tab", 0) else lastTab
        askPermissions()
        SyncService.start(this)

        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(Theme.BG) }
        content = FrameLayout(this)
        root.addView(content, LinearLayout.LayoutParams(-1, 0, 1f))
        tabBar = LinearLayout(this).apply {
            setBackgroundColor(Theme.CARD)
            setPadding(kit.dp(6), kit.dp(6), kit.dp(6), kit.dp(6))
        }
        root.addView(tabBar, LinearLayout.LayoutParams(-1, -2))
        setContentView(root)
        showTab(tab)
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
        checkForUpdate()
    }

    /** Looks for a newer version at most every 6 hours, quietly in the background. */
    private fun checkForUpdate() {
        val prefs = getSharedPreferences("upd", MODE_PRIVATE)
        if (System.currentTimeMillis() - prefs.getLong("last", 0L) < 6 * 3600_000L && updateInfo == null) return
        if (updateInfo != null) { showUpdate(); return }
        prefs.edit().putLong("last", System.currentTimeMillis()).apply()
        Thread {
            val i = Updater.fetch()
            if (Updater.isNewer(i)) runOnUiThread { updateInfo = i; showUpdate() }
        }.start()
    }

    private fun showUpdate() {
        val box = updateBox ?: return
        val i = updateInfo ?: return
        box.removeAllViews()
        box.visibility = View.VISIBLE
        box.addView(kit.text("A new version is ready", 16f, bold = true))
        box.addView(kit.text("Update takes a few seconds. Your pairings stay.", 13f, Theme.MUTED))
        val b = kit.button("Update now", true) {}
        b.setOnClickListener {
            b.text = "Downloading..."
            b.isEnabled = false
            Thread {
                val f = Updater.download(this, i)
                runOnUiThread {
                    b.isEnabled = true
                    if (f == null) { b.text = "Failed. Tap to try again"; return@runOnUiThread }
                    b.text = "Install"
                    if (!Updater.install(this, f)) Toast.makeText(this, "Allow installs from SyncDecK, then tap Install again", Toast.LENGTH_LONG).show()
                }
            }.start()
        }
        box.addView(b, kit.lp(top = 10))
    }

    override fun onPause() {
        handler.removeCallbacks(tick)
        super.onPause()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (tab != 0) showTab(0) else super.onBackPressed()
    }

    // ---------- tabs ----------

    private fun showTab(i: Int) {
        tab = i
        lastTab = i
        lastSig = ""
        banner = null; updateBox = null; offCard = null; devicesBox = null; transfersBox = null; shareBtn = null
        tabBar.removeAllViews()
        val names = listOf("Devices", "Library", "Control", "Settings")
        for ((n, label) in names.withIndex()) {
            val col = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                setPadding(0, kit.dp(8), 0, kit.dp(8))
            }
            val tint = if (n == i) Theme.ACCENT else Theme.MUTED
            col.addView(IconView(this, listOf("pc", "folder", "pad", "gear")[n], tint), LinearLayout.LayoutParams(kit.dp(22), kit.dp(22)))
            col.addView(kit.text(label, 11f, tint, true).apply { gravity = Gravity.CENTER })
            kit.clickable(col, 12) { showTab(n) }
            col.background = if (n == i) kit.shape(Theme.CARD2, Theme.ACCENT, 1, 12) else kit.shape(Theme.CARD, Theme.CARD, 0, 12)
            tabBar.addView(col, kit.weight(3, 3))
        }
        content.removeAllViews()
        content.addView(when (i) {
            0 -> devicesPage()
            1 -> libraryPage()
            2 -> controlPage()
            else -> SettingsPage(this, kit, engine) { recreate() }.build()
        }, FrameLayout.LayoutParams(-1, -1))
        refresh()
    }

    private fun header(root: LinearLayout, title: String, sub: String) {
        val head = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        head.addView(ImageView(this).apply { setImageResource(R.drawable.ic_logo) }, LinearLayout.LayoutParams(kit.dp(40), kit.dp(40)))
        val titles = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(kit.dp(12), 0, 0, 0) }
        titles.addView(kit.text(title, 22f, bold = true))
        titles.addView(kit.text(sub, 12f, Theme.MUTED))
        head.addView(titles, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        root.addView(head)
    }

    private fun page(title: String, sub: String): Pair<View, LinearLayout> {
        val (scroll, root) = kit.page(title, sub)
        root.removeAllViews()
        header(root, title, sub)
        return Pair(scroll, root)
    }

    private fun devicesPage(): View {
        val (scroll, root) = page("Devices", engine.self.name)
        updateBox = kit.card().apply { visibility = View.GONE }
        root.addView(updateBox, kit.lp(top = 14))
        banner = kit.text("", 16f, Theme.ACCENT, true).apply {
            gravity = Gravity.CENTER
            setPadding(kit.dp(14), kit.dp(14), kit.dp(14), kit.dp(14))
            background = kit.shape(Theme.CARD, Theme.ACCENT, 2, 16)
            visibility = View.GONE
        }
        root.addView(banner, kit.lp(top = 16))
        offCard = kit.card().apply { visibility = View.GONE }
        offCard!!.addView(kit.text("SyncDecK is switched off", 16f, bold = true))
        offCard!!.addView(kit.text("Other devices cannot see this one.", 13f, Theme.MUTED))
        offCard!!.addView(kit.button("Turn on", true) {
            engine.config.paused = false
            SyncService.start(this)
            refresh()
        }, kit.lp(top = 10))
        root.addView(offCard, kit.lp(top = 14))
        root.addView(kit.section("On this Wi-Fi"), kit.lp(top = 20, bottom = 8))
        devicesBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(devicesBox)
        return scroll
    }

    private fun libraryPage(): View {
        val (scroll, root) = page("Library", "Videos, music, photos and files")
        root.addView(kit.section("Open files on"), kit.lp(top = 16, bottom = 8))
        devicesBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(devicesBox)
        root.addView(kit.section("Transfers"), kit.lp(top = 22, bottom = 8))
        transfersBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(transfersBox)
        return scroll
    }

    private fun controlPage(): View {
        val (scroll, root) = page("Control", "Remote, screen and game pad")
        root.addView(kit.section("Quick actions"), kit.lp(top = 16, bottom = 8))
        val row = LinearLayout(this)
        if (!Kit.isTv) {
            val b = kit.button("Share my screen") { toggleShare() }
            shareBtn = b
            row.addView(b, kit.weight())
        }
        row.addView(kit.button("Pause all") { everyone(JSONObject().put("a", "media").put("k", "playpause")) }, kit.weight())
        row.addView(kit.button("Mute all") { everyone(JSONObject().put("a", "vol").put("d", 0)) }, kit.weight())
        root.addView(row)
        root.addView(kit.section("Control a device"), kit.lp(top = 22, bottom = 8))
        devicesBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(devicesBox)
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
        offCard?.visibility = if (engine.config.active()) View.GONE else View.VISIBLE
        shareBtn?.text = if (ScreenFeed.running) "Stop sharing" else "Share my screen"
        banner?.let { b ->
            val p = engine.pendingCode()
            if (p != null) {
                val c = p.first
                b.text = "${p.second} wants to pair\nType this code on it: ${c.substring(0, 3)} ${c.substring(3)}"
                b.visibility = View.VISIBLE
            } else {
                b.visibility = View.GONE
            }
        }
        transfersBox?.let { showTransfers(it) }
        val box = devicesBox ?: return
        val online = engine.discovery.online()
        val ids = online.map { it.id }.toSet()
        val offline = engine.config.peers().values.filter { it.id !in ids }
        val sig = tab.toString() + online.joinToString { it.id + engine.config.isPaired(it.id) } + "|" + offline.joinToString { it.id }
        if (sig == lastSig) return
        lastSig = sig
        box.removeAllViews()
        when (tab) {
            0 -> {
                for (d in online) box.addView(deviceView(d.name, d.type, engine.config.isPaired(d.id), true, d))
                for (o in offline) box.addView(deviceView(o.name, o.type, true, false, null))
                if (box.childCount == 0) box.addView(kit.text("Looking for devices. Open SyncDecK on another device on this Wi-Fi.", 14f, Theme.MUTED))
            }
            else -> {
                val ready = online.filter { engine.config.isPaired(it.id) }
                for (d in ready) box.addView(actionCard(d))
                if (ready.isEmpty()) box.addView(kit.text("No connected device yet. Go to Devices and pair one.", 14f, Theme.MUTED))
            }
        }
    }

    private fun showTransfers(box: LinearLayout) {
        box.removeAllViews()
        val list = engine.transfers.toList().asReversed()
        if (list.isEmpty()) {
            box.addView(kit.text("No transfers yet.", 14f, Theme.MUTED))
            return
        }
        for (t in list.take(8)) {
            val arrow = if (t.dir == "down") "Down" else "Up"
            val state = when {
                t.status == "error" -> "failed: ${t.err}"
                t.status == "done" -> "done"
                t.total > 0 -> "${Kit.size(t.done)} / ${Kit.size(t.total)}"
                else -> Kit.size(t.done)
            }
            val col = if (t.status == "error") Theme.BAD else if (t.status == "done") Theme.OK else Theme.TEXT
            box.addView(kit.text("$arrow  ${t.name}  -  ${t.peer}  -  $state", 13f, col).apply {
                setPadding(0, kit.dp(4), 0, kit.dp(4))
            })
        }
    }

    private fun iconOf(t: String) = when (t) { "tv" -> "tv"; "pc" -> "pc"; else -> "phone" }

    private fun typeName(t: String) = when (t) { "tv" -> "TV"; "pc" -> "PC"; else -> "Phone" }

    /** A card for Library or Control: the device and the things you can do with it. */
    private fun actionCard(dev: Device): View {
        val c = kit.card()
        val top = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        top.addView(kit.badge(iconOf(dev.type), 42))
        val nm = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(kit.dp(12), 0, 0, 0) }
        nm.addView(kit.text(dev.name, 17f, bold = true))
        nm.addView(kit.text(typeName(dev.type) + "  -  connected", 12f, Theme.OK))
        top.addView(nm)
        c.addView(top)
        val row = LinearLayout(this)
        if (tab == 1) {
            row.addView(kit.button("Browse files", true) {
                startActivity(Intent(this, BrowserActivity::class.java).putExtra("id", dev.id).putExtra("name", dev.name))
            }, kit.weight())
        } else {
            row.addView(kit.button("Remote", true) {
                startActivity(Intent(this, RemoteActivity::class.java).putExtra("id", dev.id))
            }, kit.weight())
            row.addView(kit.button("Screen") {
                startActivity(Intent(this, ScreenViewActivity::class.java).putExtra("id", dev.id))
            }, kit.weight())
            if (dev.type == "pc" && !Kit.isTv) row.addView(kit.button("Game pad") {
                startActivity(Intent(this, GamepadActivity::class.java).putExtra("id", dev.id))
            }, kit.weight())
        }
        c.addView(row, kit.lp(top = 10))
        c.layoutParams = kit.lp(top = 4, bottom = 6)
        return c
    }

    private fun deviceView(name: String, type: String, paired: Boolean, online: Boolean, dev: Device?): View {
        val status = when { paired && online -> "Connected"; paired -> "Offline"; else -> "Tap to pair" }
        val v = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(kit.dp(14), kit.dp(12), kit.dp(14), kit.dp(12))
        }
        v.addView(kit.badge(iconOf(type)))
        val info = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(kit.dp(14), 0, 0, 0) }
        info.addView(kit.text(name, 17f, bold = true))
        info.addView(kit.text("${typeName(type)}  -  $status", 13f, if (paired && online) Theme.OK else if (paired) Theme.MUTED else Theme.ACCENT))
        v.addView(info, LinearLayout.LayoutParams(0, -2, 1f))
        kit.clickable(v, 16) {
            if (dev == null) return@clickable
            if (!paired) startPair(dev) else showTab(1)
        }
        v.layoutParams = kit.lp(top = 4, bottom = 4)
        return v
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

    companion object { var lastTab = 0 }
}
