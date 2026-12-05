package app.syncdeck.ui

import android.app.Activity
import android.app.Dialog
import android.app.UiModeManager
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import app.syncdeck.R
import app.syncdeck.core.Device
import app.syncdeck.core.Engine
import app.syncdeck.core.SyncService
import android.content.Intent

private object C {
    val BG = Color.parseColor("#0B0D11")
    val CARD = Color.parseColor("#12151B")
    val LINE = Color.parseColor("#1E232C")
    val TEXT = Color.parseColor("#E6E9EF")
    val MUTED = Color.parseColor("#8A93A3")
    val CYAN = Color.parseColor("#22D3EE")
    val GREEN = Color.parseColor("#22C55E")
    val OFF = Color.parseColor("#444B57")
}

/** One screen for phone and TV. TV gets bigger text and big focus cards for the remote's D-pad. */
class MainActivity : Activity() {
    private val handler = Handler(Looper.getMainLooper())
    private lateinit var engine: Engine
    private lateinit var devicesBox: LinearLayout
    private lateinit var banner: TextView
    private var isTv = false
    private var scale = 1f
    private var lastSig = ""
    private lateinit var transfersBox: LinearLayout
    private lateinit var speedRow: TextView

    private val tick = object : Runnable {
        override fun run() {
            engine.touch()
            refresh()
            handler.postDelayed(this, 1000)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val um = getSystemService(UI_MODE_SERVICE) as UiModeManager
        isTv = um.currentModeType == Configuration.UI_MODE_TYPE_TELEVISION
        scale = if (isTv) 1.35f else 1f
        engine = Engine.get(this)
        if (Build.VERSION.SDK_INT >= 23) {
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
        SyncService.start(this)
        setContentView(buildUi())
    }

    override fun onResume() {
        super.onResume()
        engine.touch()
        SyncService.start(this)
        handler.post(tick)
    }

    override fun onPause() {
        handler.removeCallbacks(tick)
        super.onPause()
    }

    // ---------- helpers ----------

    private fun dp(v: Int) = (v * resources.displayMetrics.density * scale).toInt()

    private fun text(s: String, sp: Float, color: Int = C.TEXT, bold: Boolean = false) = TextView(this).apply {
        this.text = s
        setTextColor(color)
        setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, sp * scale)
        if (bold) typeface = Typeface.DEFAULT_BOLD
    }

    private fun box(focused: Boolean, radius: Int = 16) = GradientDrawable().apply {
        setColor(C.CARD)
        cornerRadius = dp(radius).toFloat()
        setStroke(dp(if (focused) 3 else 1), if (focused) C.CYAN else C.LINE)
    }

    private fun focusBg(radius: Int = 16) = StateListDrawable().apply {
        addState(intArrayOf(android.R.attr.state_focused), box(true, radius))
        addState(intArrayOf(android.R.attr.state_pressed), box(true, radius))
        addState(intArrayOf(), box(false, radius))
    }

    private fun clickable(v: View, radius: Int = 16, onClick: () -> Unit): View {
        v.isFocusable = true
        v.isClickable = true
        v.background = focusBg(radius)
        v.setOnClickListener { onClick() }
        return v
    }

    private fun soon() = Toast.makeText(this, "Coming in a later update", Toast.LENGTH_SHORT).show()

    // ---------- screen ----------

    private fun buildUi(): View {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(24), dp(20), dp(24))
        }
        // header
        val head = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        head.addView(ImageView(this).apply { setImageResource(R.drawable.ic_logo) }, LinearLayout.LayoutParams(dp(44), dp(44)))
        val titles = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(12), 0, 0, 0) }
        titles.addView(text("SyncDecK", 22f, bold = true))
        titles.addView(text(engine.self.name, 13f, C.MUTED))
        head.addView(titles)
        root.addView(head)

        banner = text("", 16f, C.CYAN, true).apply {
            gravity = Gravity.CENTER
            setPadding(dp(14), dp(14), dp(14), dp(14))
            background = box(false)
            visibility = View.GONE
        }
        root.addView(banner, lp(top = 16))

        if (isTv) buildTvCards(root) else buildMobileTop(root)

        root.addView(text("Devices on this Wi-Fi", 13f, C.MUTED, true), lp(top = 22, bottom = 8))
        devicesBox = LinearLayout(this).apply {
            orientation = if (isTv) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL
        }
        if (isTv) {
            root.addView(devicesBox)
        } else {
            root.addView(HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; addView(devicesBox) })
            buildMobileBottom(root)
        }
        buildExtras(root)
        return ScrollView(this).apply { setBackgroundColor(C.BG); isFillViewport = true; addView(root) }
    }

    private fun lp(top: Int = 0, bottom: Int = 0) =
        LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            .apply { topMargin = dp(top); bottomMargin = dp(bottom) }

    private val capNames = linkedMapOf("auto" to "Safe / Auto", "10" to "10 MB/s", "25" to "25 MB/s", "unlimited" to "Unlimited")

    private fun capLabel() = "Speed limit:  " + (capNames[engine.config.speedCap] ?: "Safe / Auto") + "   ▸"

    private fun buildExtras(root: LinearLayout) {
        speedRow = text(capLabel(), 16f, bold = true).apply { setPadding(dp(16), dp(14), dp(16), dp(14)) }
        clickable(speedRow) {
            val keys = capNames.keys.toList()
            val next = keys[(keys.indexOf(engine.config.speedCap).coerceAtLeast(0) + 1) % keys.size]
            engine.config.speedCap = next
            engine.applyCap()
            speedRow.text = capLabel()
        }
        root.addView(speedRow, lp(top = 20))
        root.addView(text("Transfers", 13f, C.MUTED, true), lp(top = 20, bottom = 8))
        transfersBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(transfersBox)
        val quit = text("Quit SyncDecK", 16f, Color.parseColor("#F87171"), true).apply {
            gravity = Gravity.CENTER
            setPadding(0, dp(14), 0, dp(14))
        }
        clickable(quit) {
            stopService(Intent(this, SyncService::class.java))
            finishAndRemoveTask()
        }
        root.addView(quit, lp(top = 28))
    }

    private fun buildMobileTop(root: LinearLayout) { /* device pills are shown below the header */ }

    private fun buildMobileBottom(root: LinearLayout) {
        val files = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(16), dp(16), dp(16)); background = box(false) }
        files.addView(text("Folders & videos", 16f, bold = true))
        files.addView(text("Tap a connected device above to browse its folders, play videos or send files.", 13f, C.MUTED))
        root.addView(files, lp(top = 20))
        val row = LinearLayout(this)
        for (label in listOf("Remote", "Gamepad")) {
            val b = text(label, 16f, bold = true).apply { gravity = Gravity.CENTER; setPadding(0, dp(16), 0, dp(16)) }
            clickable(b) { soon() }
            row.addView(b, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { setMargins(dp(4), 0, dp(4), 0) })
        }
        root.addView(row, lp(top = 14))
    }

    private fun buildTvCards(root: LinearLayout) {
        val items = listOf(
            "Connected Devices" to "See and pair devices",
            "Media Folders" to "Open a device below",
            "Video Player" to "Open a device below",
            "Receiver Status" to "Ready to receive"
        )
        for (pair in items.chunked(2)) {
            val row = LinearLayout(this)
            for ((title, sub) in pair) {
                val card = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(20), dp(22), dp(20), dp(22)) }
                card.addView(text(title, 20f, bold = true))
                card.addView(text(sub, 14f, C.MUTED))
                clickable(card, 20) { if (title == "Media Folders" || title == "Video Player") Toast.makeText(this, "Pick a connected device below", Toast.LENGTH_SHORT).show() }
                row.addView(card, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { setMargins(dp(6), dp(6), dp(6), dp(6)) })
            }
            root.addView(row, lp(top = 16))
        }
    }

    // ---------- live refresh ----------

    private fun refresh() {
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
            devicesBox.addView(text("Looking for devices… open SyncDecK on another device on this Wi-Fi.", 14f, C.MUTED))
        }
    }

    private fun showTransfers() {
        transfersBox.removeAllViews()
        val list = engine.transfers.toList().asReversed()
        if (list.isEmpty()) {
            transfersBox.addView(text("No transfers yet.", 14f, C.MUTED))
            return
        }
        for (t in list.take(6)) {
            val arrow = if (t.dir == "down") "⬇" else "⬆"
            val state = when {
                t.status == "error" -> "failed: ${t.err}"
                t.status == "done" -> "done"
                t.total > 0 -> "${Kit.size(t.done)} / ${Kit.size(t.total)}"
                else -> Kit.size(t.done)
            }
            val col = if (t.status == "error") Color.parseColor("#F87171") else if (t.status == "done") C.GREEN else C.TEXT
            transfersBox.addView(text("$arrow ${t.name} · ${t.peer} · $state", 13f, col).apply { setPadding(0, dp(4), 0, dp(4)) })
        }
    }

    private fun deviceView(name: String, type: String, paired: Boolean, online: Boolean, dev: Device?): View {
        val icon = when (type) { "tv" -> "📺"; "pc" -> "🖥️"; else -> "📱" }
        val status = when { paired && online -> "Connected · tap to open"; paired -> "Offline"; else -> "Tap to pair" }
        val v = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(12), dp(16), dp(12))
        }
        v.addView(text("$icon  $name", 16f, bold = true))
        v.addView(text(status, 13f, if (paired && online) C.GREEN else if (paired) C.OFF else C.CYAN))
        clickable(v, 14) {
            if (dev == null) return@clickable
            if (!paired) startPair(dev)
            else startActivity(Intent(this, BrowserActivity::class.java).putExtra("id", dev.id).putExtra("name", dev.name))
        }
        val w = if (isTv) ViewGroup.LayoutParams.MATCH_PARENT else ViewGroup.LayoutParams.WRAP_CONTENT
        v.layoutParams = LinearLayout.LayoutParams(w, ViewGroup.LayoutParams.WRAP_CONTENT)
            .apply { setMargins(dp(4), dp(4), dp(8), dp(4)) }
        return v
    }

    // ---------- pairing ----------

    private fun startPair(dev: Device) {
        Toast.makeText(this, "Asking ${dev.name}…", Toast.LENGTH_SHORT).show()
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
            setPadding(dp(24), dp(20), dp(24), dp(20))
            setBackgroundColor(C.CARD)
        }
        col.addView(text("Type the code shown on ${dev.name}", 16f, C.TEXT, true).apply { gravity = Gravity.CENTER })
        val display = text("", 30f, C.CYAN, true).apply { gravity = Gravity.CENTER }
        val msg = text("", 13f, Color.parseColor("#F87171")).apply { gravity = Gravity.CENTER }
        fun redraw() { display.text = digits.padEnd(6, '–').toList().joinToString(" ") }
        redraw()
        col.addView(display, lp(top = 12, bottom = 4))
        col.addView(msg)

        fun key(label: String, action: () -> Unit): View =
            clickable(text(label, 22f, bold = true).apply { gravity = Gravity.CENTER }, 12, action).also {
                it.layoutParams = LinearLayout.LayoutParams(dp(76), dp(56)).apply { setMargins(dp(4), dp(4), dp(4), dp(4)) }
            }

        fun submit() {
            if (digits.length != 6) { msg.text = "Enter all 6 digits"; return }
            msg.setTextColor(C.MUTED); msg.text = "Checking…"
            Thread {
                val err = engine.confirmPair(dev, digits)
                runOnUiThread {
                    if (err == null) {
                        dialog.dismiss()
                        Toast.makeText(this, "Paired with ${dev.name}", Toast.LENGTH_SHORT).show()
                        lastSig = ""
                    } else {
                        msg.setTextColor(Color.parseColor("#F87171")); msg.text = err
                        digits = ""; redraw()
                    }
                }
            }.start()
        }

        val layout = listOf(listOf("1", "2", "3"), listOf("4", "5", "6"), listOf("7", "8", "9"), listOf("⌫", "0", "OK"))
        for (r in layout) {
            val row = LinearLayout(this)
            for (k in r) {
                row.addView(key(k) {
                    when (k) {
                        "⌫" -> if (digits.isNotEmpty()) digits = digits.dropLast(1)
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
