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
 * Home. Three tabs:
 *  Home      - devices on the Wi-Fi and quick actions. Tap a device to open everything it can do.
 *  Transfers - file transfers in progress and done
 *  Settings  - look, power, speed, permissions, about
 */
class MainActivity : Activity() {
    private var statNums: List<android.widget.TextView> = emptyList()
    private val handler = Handler(Looper.getMainLooper())
    private lateinit var engine: Engine
    private lateinit var kit: Kit
    private lateinit var content: FrameLayout
    private lateinit var tabBar: LinearLayout
    private var tab = 0
    private var banner: TextView? = null
    private var offCard: LinearLayout? = null
    private var tvCard: LinearLayout? = null
    private var devicesBox: LinearLayout? = null
    private var transfersBox: LinearLayout? = null
    private var dashBox: LinearLayout? = null
    private var lastDash = 0L
    private var healthText: String? = null
    private var transfersSig = ""
    private val trViews = HashMap<Int, Pair<View, TextView>>()
    private var shareBtn: TextView? = null
    private var lastSig = ""
    private var themeSig = ""
    private var updateBox: LinearLayout? = null
    private var heroTitle: TextView? = null
    private var heroSub: TextView? = null
    private var updateInfo: Updater.Info? = null

    private val tick = object : Runnable {
        override fun run() {
            engine.touch()
            refresh()
            handler.postDelayed(this, 1000)
        }
    }

    private fun sigOfTheme() = engine.config.mode + engine.config.accent + engine.config.lang

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        engine = Engine.get(this)
        kit = Kit.of(this)
        themeSig = sigOfTheme()
        tab = (if (intent.hasExtra("tab")) intent.getIntExtra("tab", 0) else lastTab).coerceIn(0, 4)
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
        app.syncdeck.core.Diag.installCrashHandler(this)
        showTab(tab)
        welcome()
        handler.postDelayed({ app.syncdeck.core.Diag.markHealthy(this) }, 30000)
        app.syncdeck.core.Diag.takeCrash(this)?.let { rep ->
            android.app.AlertDialog.Builder(this).setTitle("SyncDecK closed by itself last time")
                .setMessage("Send a short report so it can be fixed?")
                .setPositiveButton("Send") { _, _ -> app.syncdeck.core.Diag.shareText(this, rep) }
                .setNegativeButton("No", null).show()
        }
    }

    private fun addByAddress() {
        val et = android.widget.EditText(this).apply { hint = "192.168.0.5"; inputType = android.text.InputType.TYPE_CLASS_PHONE }
        android.app.AlertDialog.Builder(this).setTitle("Device address").setView(et)
            .setPositiveButton("Find") { _, _ -> engine.discovery.probe(et.text.toString()) }
            .setNegativeButton("Cancel", null).show()
    }

    private fun accessEnabled(): Boolean = try {
        (android.provider.Settings.Secure.getString(contentResolver, android.provider.Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES) ?: "").contains(packageName)
    } catch (_: Exception) { false }

    /** Shown once, the first time the app opens. */
    private fun welcome() {
        val sp = getSharedPreferences("welcome", MODE_PRIVATE)
        if (sp.getBoolean("done", false)) return
        sp.edit().putBoolean("done", true).apply()
        val tv = Kit.isTv
        val msg = if (tv) "1. Install SyncDecK on your phone and PC.\n2. Open this app on the TV, then tap the TV on your phone.\n3. Type the code shown here. Done."
        else "1. Install SyncDecK on your other devices and connect all to the same Wi-Fi.\n2. Tap a device here, then type the 6-digit code it shows.\n3. Then use Files, Remote, Watch screen and games."
        android.app.AlertDialog.Builder(this).setTitle("Welcome to SyncDecK").setMessage(msg)
            .setPositiveButton("Allow things") { _, _ -> showTab(4) }
            .setNegativeButton("Later", null).show()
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
        box.addView(kit.text("New version ready", 16f, bold = true))
        if (i.notes.isNotEmpty()) box.addView(kit.text(i.notes, 12f, Theme.MUTED), kit.lp(top = 6))
        val b = kit.button("Update now", true) {}
        val bar = android.widget.ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            visibility = View.GONE
            progressTintList = android.content.res.ColorStateList.valueOf(Theme.ACCENT)
        }
        b.setOnClickListener {
            bar.visibility = View.VISIBLE
            Updater.run(this, i, { p -> bar.progress = p }) { b.text = it }
        }
        box.addView(bar, kit.lp(top = 10))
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
        dashBox = null; banner = null; updateBox = null; heroTitle = null; heroSub = null; offCard = null; tvCard = null; devicesBox = null; transfersBox = null; shareBtn = null
        tabBar.removeAllViews()
        val names = listOf("Devices", "Files", "Play", "Control", "Settings")
        for ((n, label) in names.withIndex()) {
            val col = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                setPadding(0, kit.dp(8), 0, kit.dp(8))
            }
            val tint = if (n == i) Theme.ACCENT else Theme.MUTED
            col.addView(IconView(this, listOf("home", "folder", "play", "remote", "gear")[n], tint), LinearLayout.LayoutParams(kit.dp(22), kit.dp(22)))
            col.addView(kit.text(label, 11f, tint, true).apply { gravity = Gravity.CENTER })
            kit.clickable(col, 12) { showTab(n) }
            col.background = if (n == i) kit.shape(Theme.CARD2, Theme.ACCENT, 1, 12) else kit.shape(Theme.CARD, Theme.CARD, 0, 12)
            tabBar.addView(col, kit.weight(2, 2))
        }
        content.removeAllViews()
        content.addView(when (i) {
            0 -> devicesPage()
            1 -> filesPage()
            2 -> groupPage("Play", "Watch a screen or play a game") { d ->
                val l = ArrayList<Pair<String, () -> Unit>>()
                l.add("Watch screen" to { startActivity(Intent(this, ScreenViewActivity::class.java).putExtra("id", d.id)) })
                if (d.type == "pc" && !Kit.isTv) {
                    if (app.syncdeck.core.GameStream.canDecode()) l.add("Games" to { startActivity(Intent(this, GamesActivity::class.java).putExtra("id", d.id).putExtra("name", d.name)) })
                    l.add("Game pad" to { startActivity(Intent(this, GamepadActivity::class.java).putExtra("id", d.id)) })
                }
                l
            }
            3 -> groupPage("Control", "Remote, keyboard, mouse and tests") { d ->
                val l = ArrayList<Pair<String, () -> Unit>>()
                l.add("Remote" to { startActivity(Intent(this, RemoteActivity::class.java).putExtra("id", d.id)) })
                l.add("Test controls" to { startActivity(Intent(this, DeviceActivity::class.java).putExtra("id", d.id).putExtra("do", "test")) })
                if (d.type != "pc") l.add("Ring" to { startActivity(Intent(this, DeviceActivity::class.java).putExtra("id", d.id).putExtra("do", "ring")) })
                l
            }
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
        val (scroll, root) = page("SyncDecK", engine.self.name)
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
        if (Kit.isTv) {
            tvCard = kit.card().apply { visibility = View.GONE }
            tvCard!!.addView(kit.text("Phone remote is off", 16f, bold = true))
            tvCard!!.addView(kit.text("Turn on SyncDecK in Accessibility so a phone can press keys on this TV.", 13f, Theme.MUTED))
            tvCard!!.addView(kit.button("Open Accessibility", true) {
                try { startActivity(Intent(android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS)) } catch (_: Exception) {}
            }, kit.lp(top = 10))
            root.addView(tvCard, kit.lp(top = 14))
        }
        val hero = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(kit.dp(18), kit.dp(16), kit.dp(18), kit.dp(16))
            background = kit.shape(Theme.ACCENT, Theme.ACCENT, 0, 18)
        }
        heroTitle = kit.text("Looking for devices", 20f, Theme.BG, true)
        heroSub = kit.text("Everything stays on your Wi-Fi", 13f, Theme.BG)
        hero.addView(heroTitle!!)
        hero.addView(heroSub!!, kit.lp(top = 2))
        root.addView(hero, kit.lp(top = 16))
        val hr = java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY)
        val mood = android.graphics.Color.parseColor(if (hr < 5) "#6366F1" else if (hr < 12) "#FFB000" else if (hr < 17) "#22D3EE" else if (hr < 21) "#FF6A00" else "#6366F1")
        root.addView(View(this).apply { background = kit.shape(mood, mood, 0, 3) }, LinearLayout.LayoutParams(-1, kit.dp(5)).apply { topMargin = kit.dp(6) })
        val stats = LinearLayout(this)
        statNums = listOf("Online", "Linked", "Offline", "Moving").map { label ->
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                setPadding(0, kit.dp(10), 0, kit.dp(10))
                background = kit.shape(Theme.CARD, Theme.LINE, 1, 16)
            }
            val num = kit.text("0", 24f, Theme.TEXT, true).apply { gravity = Gravity.CENTER }
            card.addView(num)
            card.addView(kit.text(label, 11f, Theme.MUTED).apply { gravity = Gravity.CENTER })
            stats.addView(card, kit.weight(3, 3))
            num
        }
        root.addView(stats, kit.lp(top = 12))
        root.addView(quickRow(), kit.lp(top = 12))
        if (app.syncdeck.core.Diag.safeMode(this)) {
            val sc = kit.card()
            sc.addView(kit.text("Safe mode", 15f, Theme.BAD, true))
            sc.addView(kit.text("The app closed by itself twice, so charts and the health card are off. Everything else works.", 13f, Theme.MUTED))
            sc.addView(kit.button("Turn extras back on") {
                app.syncdeck.core.Diag.markHealthy(this)
                showTab(tab)
            }, kit.lp(top = 10))
            root.addView(sc, kit.lp(top = 12))
        } else {
            dashBox = kit.card()
            root.addView(dashBox, kit.lp(top = 12))
        }
        lastDash = 0L
        root.addView(kit.section("On this Wi-Fi"), kit.lp(top = 20, bottom = 8))
        devicesBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(devicesBox)
        root.addView(kit.text("Cannot see a device? Add it by its Wi-Fi address", 13f, Theme.ACCENT).also {
            kit.clickable(it, 10) { addByAddress() }
            it.setPadding(kit.dp(4), kit.dp(14), kit.dp(4), kit.dp(14))
        }, kit.lp(top = 6))
        return scroll
    }

    private fun filesPage(): View {
        val (scroll, root) = page("Files", "Browse, send and follow transfers")
        paired().forEach { d ->
            val card = kit.card()
            card.addView(kit.text(nameOf(d), 16f, Theme.TEXT, true))
            card.addView(kit.button("Browse files") {
                startActivity(Intent(this, BrowserActivity::class.java).putExtra("id", d.id).putExtra("name", d.name))
            }, kit.lp(top = 8))
            root.addView(card, kit.lp(top = 12))
        }
        root.addView(kit.section("Transfers"), kit.lp(top = 20, bottom = 8))
        transfersBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(transfersBox)
        return scroll
    }

    private fun paired() = engine.discovery.online().filter { engine.config.isPaired(it.id) }

    private fun nameOf(d: Device) = engine.config.nick(d.id).ifEmpty { d.name }

    /** One card per connected device with the actions of this group. */
    private fun groupPage(title: String, sub: String, actions: (Device) -> List<Pair<String, () -> Unit>>): View {
        val (scroll, root) = page(title, sub)
        val list = paired()
        if (list.isEmpty()) root.addView(kit.card().also {
            it.addView(kit.text("No connected device yet. Pair one on the Devices tab.", 14f, Theme.MUTED))
        }, kit.lp(top = 14))
        for (d in list) {
            val card = kit.card()
            card.addView(kit.text(nameOf(d), 16f, Theme.TEXT, true))
            for ((label, go) in actions(d)) card.addView(kit.button(label) { go() }, kit.lp(top = 8))
            root.addView(card, kit.lp(top = 12))
        }
        return scroll
    }

    /** Round icon buttons for things that act on every connected device at once. */
    private fun quickRow(): View {
        val row = LinearLayout(this)
        if (!Kit.isTv) {
            val t = kit.tile("screen", "Share screen") { toggleShare() }
            row.addView(t, kit.weight(4, 4))
        }
        row.addView(kit.tile("play", "Pause all") { everyone(JSONObject().put("a", "media").put("k", "playpause")) }, kit.weight(4, 4))
        row.addView(kit.tile("volume", "Mute all") { everyone(JSONObject().put("a", "vol").put("d", 0)) }, kit.weight(4, 4))
        return row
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

    private var groupSig = "\u0000"

    private fun refresh() {
        if (tab in 1..3) {
            val s = paired().joinToString { it.id + engine.config.nick(it.id) }
            if (s != groupSig) { groupSig = s; showTab(tab); return }
        }
        offCard?.visibility = if (engine.config.active()) View.GONE else View.VISIBLE
        tvCard?.visibility = if (app.syncdeck.core.Inject.impl == null && !accessEnabled()) View.VISIBLE else View.GONE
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
        dashBox?.let { if (System.currentTimeMillis() - lastDash > 4000) { lastDash = System.currentTimeMillis(); showDash(it) } }
        val box = devicesBox ?: return
        val online = engine.discovery.online()
        val ids = online.map { it.id }.toSet()
        val offline = engine.config.peers().values.filter { it.id !in ids }
        val conn = online.count { engine.config.isPaired(it.id) }
        heroTitle?.text = if (online.isEmpty()) "Looking for devices" else "${online.size} device(s) here"
        heroSub?.text = if (online.isEmpty()) "Open SyncDecK on another device on this Wi-Fi" else "$conn connected, ${online.size - conn} new"
        statNums.takeIf { it.size == 4 }?.let { n ->
            n[0].text = online.size.toString()
            n[1].text = conn.toString()
            n[2].text = offline.size.toString()
            n[3].text = engine.transfers.toList().count { it.live() }.toString()
        }
        val sig = tab.toString() + online.joinToString { it.id + engine.config.isPaired(it.id) } + "|" + offline.joinToString { it.id }
        if (sig == lastSig) return
        lastSig = sig
        box.removeAllViews()
        for (d in online) box.addView(deviceView(d.name, d.type, engine.config.isPaired(d.id), true, d))
        for (o in offline) box.addView(deviceView(o.name, o.type, true, false, null))
        if (box.childCount == 0) box.addView(kit.text("Open SyncDecK on another device on this Wi-Fi.", 14f, Theme.MUTED))
        if (offline.isNotEmpty()) box.addView(kit.text("Clear ${offline.size} offline device(s) from the list", 13f, Theme.ACCENT).also {
            it.setPadding(kit.dp(4), kit.dp(12), kit.dp(4), kit.dp(12))
            kit.clickable(it, 10) { confirmForget("all offline devices", offline.map { o -> o.id }) }
        })
    }

    private fun showDash(box: LinearLayout) {
        box.removeAllViews()
        val si = app.syncdeck.core.SysInfo.read(this)
        val sm = engine.stats.summary()
        box.addView(kit.section("This device"))
        val rings = LinearLayout(this).apply { weightSum = 4f }
        fun ring(pct: Int, label: String, color: Int) {
            rings.addView(RingView(this, pct, label, color), LinearLayout.LayoutParams(0, kit.dp(96), 1f))
        }
        ring(si.battery, if (si.charging) "Charging" else "Battery", Theme.OK)
        ring(si.ramUsedPct, "Memory", Theme.ACCENT)
        ring(if (si.storageTotal > 0) ((si.storageTotal - si.storageFree) * 100 / si.storageTotal).toInt() else -1, "Storage", Theme.accent2())
        ring(if (si.tempC >= 0) (si.tempC * 100 / 60).coerceIn(0, 100) else -1, if (si.tempC >= 0) "${si.tempC} C" else "Heat", if (si.tempC >= 45) Theme.BAD else Theme.OK)
        box.addView(rings, kit.lp(top = 8))
        box.addView(kit.text("Today: got ${Kit.size(sm.todayIn)}, sent ${Kit.size(sm.todayOut)}  -  average ${Kit.size(sm.avgSpeed)}/s", 12f, Theme.MUTED), kit.lp(top = 10))
        box.addView(WeekBars(this, sm.week), LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, kit.dp(80)).apply { topMargin = kit.dp(6) })
        val wIn = sm.week.sumOf { it.inB }
        val wOut = sm.week.sumOf { it.outB }
        val best = sm.week.maxByOrNull { it.inB + it.outB }
        box.addView(kit.text("This week: got ${Kit.size(wIn)}, sent ${Kit.size(wOut)}" + (if (best != null && best.inB + best.outB > 0) ". Busiest day: ${best.label}." else ""), 12f, Theme.MUTED), kit.lp(top = 6))
        val up = (System.currentTimeMillis() - engine.stats.bootAt) / 60000
        box.addView(kit.text("App running for ${if (up >= 60) "${up / 60}h ${up % 60}m" else "${up}m"}", 12f, Theme.MUTED), kit.lp(top = 6))
        val h = healthText
        if (h != null) box.addView(kit.text(h, 12f, Theme.TEXT), kit.lp(top = 8))
        val row = LinearLayout(this)
        row.addView(kit.button("Check health") {
            val r = app.syncdeck.core.Health.run(this, engine)
            healthText = "Health ${r.first}/100\n" + r.second.joinToString("\n") { (if (it.ok) "OK   " else "Check   ") + it.name + " - " + it.note }
            lastDash = 0L
            refresh()
        }, kit.weight(0, 4))
        row.addView(kit.button("Clean cache") {
            val n = app.syncdeck.core.Health.clearCache(this)
            healthText = "Cleaned ${app.syncdeck.core.Health.fmt(n)} of temporary files. Your own files were not touched."
            lastDash = 0L
            refresh()
        }, kit.weight(4, 0))
        box.addView(row, kit.lp(top = 10))
        box.addView(kit.button("Free memory") {
            val n = app.syncdeck.core.Health.freeMemory()
            healthText = "Freed about ${app.syncdeck.core.Health.fmt(n)} of SyncDecK's own memory. Other apps were not touched."
            lastDash = 0L
            refresh()
        }, kit.lp(top = 8))
    }

    private fun showTransfers(box: LinearLayout) {
        val list = engine.transfers.toList().asReversed()
        list.forEach { it.sample() }
        val sig = list.joinToString { "${it.id}${it.status}" }
        if (sig != transfersSig) {
            transfersSig = sig
            box.removeAllViews()
            trViews.clear()
            if (list.isEmpty()) {
                box.addView(kit.text("No transfers yet.", 14f, Theme.MUTED))
                return
            }
            if (list.any { !it.live() }) box.addView(kit.text("Clear finished", 13f, Theme.ACCENT).also {
                it.setPadding(kit.dp(4), kit.dp(6), kit.dp(4), kit.dp(10))
                kit.clickable(it, 10) { engine.clearFinished(); refresh() }
            })
            for (t in list.take(12)) {
                val card = kit.card()
                val title = kit.text((if (t.dir == "down") "Receiving  " else "Sending  ") + t.name, 14f, Theme.TEXT, true)
                val info = kit.text("", 12f, Theme.MUTED)
                val bar = object : View(this) {
                    override fun onDraw(c: android.graphics.Canvas) {
                        val p = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
                        val r = height / 2f
                        p.color = Theme.CARD2
                        c.drawRoundRect(0f, 0f, width.toFloat(), height.toFloat(), r, r, p)
                        val pc = if (t.total > 0) (t.done.toFloat() / t.total).coerceIn(0f, 1f) else if (t.status == "done") 1f else 0f
                        p.color = if (t.status == "error" || t.status == "cancelled") Theme.BAD else if (t.status == "done") Theme.OK else Theme.ACCENT
                        c.drawRoundRect(0f, 0f, width * pc, height.toFloat(), r, r, p)
                    }
                }
                card.addView(title)
                card.addView(info, kit.lp(top = 2))
                card.addView(bar, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, kit.dp(8)).apply { topMargin = kit.dp(8) })
                val acts = LinearLayout(this)
                if (t.live()) {
                    acts.addView(kit.button(if (t.status == "paused") "Resume" else "Pause") {
                        engine.control(t.id, if (t.status == "paused") "resume" else "pause"); refresh()
                    }, kit.weight(0, 4))
                    acts.addView(kit.button("Cancel") { engine.control(t.id, "cancel"); refresh() }, kit.weight(4, 0))
                } else {
                    acts.addView(kit.button("Remove") { engine.control(t.id, "clear"); refresh() }, kit.weight(0, 0))
                }
                card.addView(acts, kit.lp(top = 10))
                box.addView(card, kit.lp(bottom = 10))
                trViews[t.id] = Pair(bar, info)
            }
        }
        for (t in list) {
            val v = trViews[t.id] ?: continue
            v.second.text = t.peer + "  -  " + when {
                t.status == "error" -> "failed: ${t.err}"
                t.status == "cancelled" -> "cancelled"
                t.status == "done" -> "done, ${Kit.size(t.done)}"
                t.status == "paused" -> "paused at ${Kit.size(t.done)}"
                else -> (if (t.total > 0) "${Kit.size(t.done)} of ${Kit.size(t.total)}" else Kit.size(t.done)) +
                    (if (t.speed > 0) "  -  ${Kit.size(t.speed)}/s" else "") +
                    (if (t.speed > 0 && t.total > t.done) "  -  about ${(t.total - t.done) / t.speed}s left" else "")
            }
            v.first.invalidate()
        }
    }

    private fun iconOf(t: String) = when (t) { "tv" -> "tv"; "pc" -> "pc"; else -> "phone" }

    private fun typeName(t: String) = when (t) { "tv" -> "TV"; "pc" -> "PC"; else -> "Phone" }

    private fun deviceView(name: String, type: String, paired: Boolean, online: Boolean, dev: Device?): View {
        val status = when { paired && online -> "Connected"; paired -> "Offline"; else -> "Tap to pair" }
        val v = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(kit.dp(14), kit.dp(12), kit.dp(14), kit.dp(12))
        }
        val idForColor = dev?.id ?: engine.config.peers().values.firstOrNull { it.name == name && it.type == type }?.id
        val picked = idForColor?.let { engine.config.color(it) } ?: 0
        v.addView(kit.badge(iconOf(type), 46, if (picked != 0) picked else null))
        val info = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(kit.dp(14), 0, 0, 0) }
        val devId0 = dev?.id ?: engine.config.peers().values.firstOrNull { it.name == name && it.type == type }?.id
        val shown = (devId0?.let { engine.config.nick(it) } ?: "").ifEmpty { name }
        info.addView(kit.text(shown, 17f, bold = true))
        info.addView(kit.text("${typeName(type)}  -  $status", 13f, if (paired && online) Theme.OK else if (paired) Theme.MUTED else Theme.ACCENT))
        v.addView(info, LinearLayout.LayoutParams(0, -2, 1f))
        if (paired) {
            val id = dev?.id ?: engine.config.peers().values.firstOrNull { it.name == name && it.type == type }?.id
            v.addView(kit.text("Manage", 13f, Theme.MUTED).also {
                it.setPadding(kit.dp(12), kit.dp(10), kit.dp(12), kit.dp(10))
                kit.clickable(it, 10) { if (id != null) manageDevice(id, shown, name) }
            })
        }
        kit.clickable(v, 16) {
            if (dev == null) return@clickable
            if (!paired) startPair(dev)
            else startActivity(Intent(this, DeviceActivity::class.java).putExtra("id", dev.id))
        }
        v.layoutParams = kit.lp(top = 4, bottom = 4)
        return v
    }

    private fun renameDevice(id: String, current: String, original: String) {
        val et = android.widget.EditText(this).apply { setText(current); setSelectAllOnFocus(true) }
        android.app.AlertDialog.Builder(this).setTitle("Nickname").setView(et)
            .setMessage("Leave empty to use the original name.")
            .setPositiveButton("Save") { _, _ ->
                val t = et.text.toString().trim()
                engine.config.setNick(id, if (t == original) "" else t)
                lastSig = ""
                refresh()
            }
            .setNeutralButton("Colour") { _, _ ->
                val cols = intArrayOf(0, 0xFF22C55E.toInt(), 0xFF3B82F6.toInt(), 0xFFF59E0B.toInt(), 0xFF8B5CF6.toInt(), 0xFFEF4444.toInt())
                val i = cols.indexOf(engine.config.color(id)).coerceAtLeast(0)
                engine.config.setColor(id, cols[(i + 1) % cols.size])
                lastSig = ""
                refresh()
            }
            .setNegativeButton("Cancel", null).show()
    }

    /** One place for everything about a paired device: name, colour, access and forgetting it. */
    private fun manageDevice(id: String, shown: String, original: String) {
        val items = arrayOf("Name and colour", "What it can do here", "Forget this device")
        android.app.AlertDialog.Builder(this).setTitle(shown)
            .setItems(items) { _, i ->
                when (i) {
                    0 -> renameDevice(id, shown, original)
                    1 -> accessDialog(id, shown)
                    else -> confirmForget(original, listOf(id))
                }
            }
            .setNegativeButton("Cancel", null).show()
    }

    private fun accessDialog(id: String, label: String) {
        val names = arrayOf("Full: files and control", "Files only", "View only: browse and download")
        val keys = arrayOf("all", "files", "view")
        val cur = keys.indexOf(engine.config.level(id)).coerceAtLeast(0)
        android.app.AlertDialog.Builder(this).setTitle("What can $label do here?")
            .setSingleChoiceItems(names, cur) { d, i ->
                engine.config.setLevel(id, keys[i])
                d.dismiss()
            }
            .setNegativeButton("Cancel", null).show()
    }

    private fun confirmForget(label: String, ids: List<String>) {
        android.app.AlertDialog.Builder(this).setTitle("Forget $label?")
            .setMessage("It will not be connected any more. You can pair again anytime.")
            .setPositiveButton("Forget") { _, _ -> engine.forget(ids); lastSig = ""; refresh() }
            .setNegativeButton("Cancel", null).show()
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
