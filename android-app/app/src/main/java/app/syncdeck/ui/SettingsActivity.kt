package app.syncdeck.ui

import android.app.Activity
import android.app.TimePickerDialog
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import app.syncdeck.BuildConfig
import app.syncdeck.core.Engine
import app.syncdeck.core.ScreenService
import app.syncdeck.core.SyncService
import app.syncdeck.core.Updater

/** The settings screen. Used inside the Settings tab of the home screen. */
class SettingsPage(private val act: Activity, private val kit: Kit, private val engine: Engine, private val onLookChanged: () -> Unit) {
    private fun cfg() = engine.config

    fun build(): View {
        val (scroll, root) = kit.page("Settings")

        root.addView(kit.section("Look"), kit.lp(top = 16, bottom = 8))
        val look = kit.card()
        look.addView(kit.text("Mode", 13f, Theme.MUTED))
        val modes = LinearLayout(act)
        for ((k, label) in listOf("auto" to "Auto", "dark" to "Dark", "light" to "Light")) {
            modes.addView(kit.chip(label, cfg().mode == k) { cfg().mode = k; onLookChanged() }, kit.weight(2, 2))
        }
        look.addView(modes, kit.lp(top = 6))
        look.addView(kit.text("Colour", 13f, Theme.MUTED), kit.lp(top = 12))
        val cols = LinearLayout(act)
        for ((k, hex) in Theme.accents) {
            val sel = cfg().accent == k
            val dot = TextView(act).apply {
                gravity = android.view.Gravity.CENTER
                text = if (sel) "\u2713" else ""
                setTextColor(android.graphics.Color.WHITE)
                setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 18f * kit.scale)
                typeface = android.graphics.Typeface.DEFAULT_BOLD
                val g = android.graphics.drawable.GradientDrawable().apply {
                    shape = android.graphics.drawable.GradientDrawable.OVAL
                    setColor(android.graphics.Color.parseColor(hex))
                    setStroke(kit.dp(if (sel) 3 else 1), if (sel) Theme.TEXT else Theme.LINE)
                }
                background = g
                isFocusable = true
                isClickable = true
                setOnFocusChangeListener { _, f -> g.setStroke(kit.dp(if (f || sel) 3 else 1), if (f || sel) Theme.TEXT else Theme.LINE) }
                setOnClickListener { cfg().accent = k; onLookChanged() }
            }
            cols.addView(dot, LinearLayout.LayoutParams(kit.dp(44), kit.dp(44)).apply { setMargins(kit.dp(4), 0, kit.dp(8), 0) })
        }
        look.addView(cols, kit.lp(top = 6))
        look.addView(kit.text("Language", 13f, Theme.MUTED), kit.lp(top = 12))
        val langs = LinearLayout(act)
        for ((k, label) in listOf("en" to "English", "bn" to "বাংলা")) {
            langs.addView(kit.chip(label, cfg().lang == k) { cfg().lang = k; onLookChanged() }, kit.weight(2, 2))
        }
        look.addView(langs, kit.lp(top = 6))
        root.addView(look)

        root.addView(kit.section("Power"), kit.lp(top = 22, bottom = 8))
        val power = kit.card()
        power.addView(kit.switchRow("SyncDecK is on", "Off = other devices cannot see or reach this one", !cfg().paused) { on ->
            cfg().paused = !on
            if (on) SyncService.start(act) else {
                act.stopService(Intent(act, SyncService::class.java))
                ScreenService.stop(act)
            }
        })
        power.addView(kit.switchRow("Switch off automatically", "Only inside the hours below", cfg().schedOn) { cfg().schedOn = it })
        val times = LinearLayout(act)
        val from = kit.button("From " + cfg().schedFrom) {}
        val to = kit.button("To " + cfg().schedTo) {}
        fun pick(current: String, set: (String) -> Unit, label: TextView, prefix: String) {
            val p = current.split(":")
            TimePickerDialog(act, { _, h, m ->
                val v = String.format("%02d:%02d", h, m)
                set(v)
                label.text = "$prefix $v"
            }, p[0].toInt(), p[1].toInt(), true).show()
        }
        from.setOnClickListener { pick(cfg().schedFrom, { cfg().schedFrom = it }, from, "From") }
        to.setOnClickListener { pick(cfg().schedTo, { cfg().schedTo = it }, to, "To") }
        times.addView(from, kit.weight())
        times.addView(to, kit.weight())
        power.addView(times, kit.lp(top = 6))
        root.addView(power)

        root.addView(kit.section("Transfers"), kit.lp(top = 22, bottom = 8))
        val speed = kit.card()
        speed.addView(kit.text("Speed limit", 15f, bold = true))
        val caps = LinearLayout(act)
        val names = linkedMapOf("auto" to "Auto", "10" to "10 MB/s", "25" to "25 MB/s", "unlimited" to "Max")
        for ((k, label) in names) {
            caps.addView(kit.chip(label, cfg().speedCap == k) {
                cfg().speedCap = k
                engine.applyCap()
                onLookChanged()
            }, kit.weight(2, 2))
        }
        speed.addView(caps, kit.lp(top = 8))
        root.addView(speed)

        if (!BuildConfig.TV) {
            root.addView(kit.section("Touchpad"), kit.lp(top = 22, bottom = 8))
            val tp = kit.card()
            tp.addView(kit.text("Pointer speed", 13f, Theme.MUTED))
            val sp = LinearLayout(act)
            fun drawSp() {
                sp.removeAllViews()
                for ((v, l) in listOf(60 to "Slow", 100 to "Normal", 150 to "Fast"))
                    sp.addView(kit.chip(l, cfg().padSpeed == v) { cfg().padSpeed = v; drawSp() }, kit.weight(2, 2))
            }
            drawSp()
            tp.addView(sp, kit.lp(top = 6))
            tp.addView(kit.text("Two-finger scroll", 13f, Theme.MUTED), kit.lp(top = 12))
            val sc = LinearLayout(act)
            fun drawSc() {
                sc.removeAllViews()
                for ((v, l) in listOf(false to "Normal", true to "Reversed"))
                    sc.addView(kit.chip(l, cfg().padScrollFlip == v) { cfg().padScrollFlip = v; drawSc() }, kit.weight(2, 2))
            }
            drawSc()
            tp.addView(sc, kit.lp(top = 6))
            root.addView(tp)
        }

        root.addView(kit.section("Fix problems"), kit.lp(top = 22, bottom = 8))
        val perm = kit.card()
        if (!BuildConfig.TV && Build.VERSION.SDK_INT >= 23) {
            val ok = Settings.System.canWrite(act)
            perm.addView(permRow("Brightness control", ok) {
                try { act.startActivity(Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS, Uri.parse("package:" + act.packageName))) }
                catch (_: Exception) { openAppInfo() }
            })
        }
        run {
            perm.addView(permRow(if (BuildConfig.TV) "TV remote service" else "Let others control this phone", app.syncdeck.core.Inject.impl != null || accessOn()) {
                try { act.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) } catch (_: Exception) { openAppInfo() }
            })
        }
        if (Build.VERSION.SDK_INT >= 26) {
            perm.addView(permRow("Install updates", act.packageManager.canRequestPackageInstalls()) {
                try { act.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + act.packageName))) }
                catch (_: Exception) { openAppInfo() }
            })
        }
        if (Build.VERSION.SDK_INT >= 23) {
            val pm = act.getSystemService(android.content.Context.POWER_SERVICE) as android.os.PowerManager
            perm.addView(permRow("Stay connected in background", pm.isIgnoringBatteryOptimizations(act.packageName)) {
                try { act.startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) } catch (_: Exception) { openAppInfo() }
            })
        }
        perm.addView(permRow("Files and notifications", true, "Open") { openAppInfo() })
        root.addView(perm)

        val help = kit.card()
        help.addView(kit.button("Report a problem") { app.syncdeck.core.Diag.share(act) })
        root.addView(help, kit.lp(top = 10))

        root.addView(kit.section("About"), kit.lp(top = 22, bottom = 8))
        val about = kit.card()
        about.addView(kit.text("SyncDecK", 18f, bold = true))
        about.addView(kit.text("Free and open source. No cloud. Your devices talk over your own Wi-Fi.", 13f, Theme.MUTED))
        about.addView(kit.text("Version  " + BuildConfig.VERSION_NAME + " (build " + BuildConfig.VERSION_CODE + ")", 14f), kit.lp(top = 12))
        val result = kit.text("", 13f, Theme.MUTED)
        about.addView(kit.button("Check for updates") { checkUpdate(result) }, kit.lp(top = 12))
        about.addView(result, kit.lp(top = 6))
        updateBox = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL; visibility = View.GONE }
        about.addView(updateBox, kit.lp(top = 6))
        root.addView(about)
        root.addView(developerCard(), kit.lp(top = 12))

        val quit = kit.button("Quit SyncDecK") {
            act.stopService(Intent(act, SyncService::class.java))
            ScreenService.stop(act)
            act.finishAndRemoveTask()
        }
        quit.setTextColor(Theme.BAD)
        root.addView(quit, kit.lp(top = 22))
        return scroll
    }

    /** Who made the app: initials badge, name and a link to the source. */
    private fun developerCard(): View {
        val c = kit.card().apply { gravity = android.view.Gravity.CENTER_HORIZONTAL; background = kit.shape(Theme.CARD, Theme.ACCENT, 2, 20) }
        val badge = kit.text("HS", 26f, Theme.ON, true).apply {
            gravity = android.view.Gravity.CENTER
            background = android.graphics.drawable.GradientDrawable(
                android.graphics.drawable.GradientDrawable.Orientation.TL_BR, intArrayOf(Theme.ACCENT, Theme.accent2())
            ).apply { shape = android.graphics.drawable.GradientDrawable.OVAL }
        }
        c.addView(badge, LinearLayout.LayoutParams(kit.dp(76), kit.dp(76)).apply { topMargin = kit.dp(6) })
        fun line(t: String, sp: Float, color: Int, bold: Boolean, top: Int) =
            c.addView(kit.text(t, sp, color, bold).apply { gravity = android.view.Gravity.CENTER }, kit.lp(top = top))
        line("Hridoy Saha", 20f, Theme.TEXT, true, 10)
        line("Developer of SyncDecK", 13f, Theme.ACCENT, true, 2)
        line("Made in Bangladesh, with help from Claude", 12f, Theme.MUTED, false, 6)
        c.addView(kit.button("View on GitHub", true) {
            try { act.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/sahahridoy95/SyncDecK"))) }
            catch (_: Exception) { Toast.makeText(act, "github.com/sahahridoy95/SyncDecK", Toast.LENGTH_LONG).show() }
        }, kit.lp(top = 12))
        return c
    }

    private fun accessOn(): Boolean = try {
        (Settings.Secure.getString(act.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES) ?: "").contains(act.packageName)
    } catch (_: Exception) { false }

    private fun openAppInfo() {
        try { act.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + act.packageName))) }
        catch (_: Exception) { Toast.makeText(act, "Open Settings > Apps > SyncDecK", Toast.LENGTH_LONG).show() }
    }

    /** One line: name, a green tick or a grey dot, and a button that opens the right Android screen. */
    private fun permRow(label: String, on: Boolean, btn: String = "Allow", open: () -> Unit): View {
        val r = LinearLayout(act).apply { gravity = android.view.Gravity.CENTER_VERTICAL; setPadding(0, kit.dp(6), 0, kit.dp(6)) }
        r.addView(kit.icon(if (on) "check" else "dot", 20, if (on) Theme.OK else Theme.MUTED))
        r.addView(kit.text(label, 15f, bold = true).apply { setPadding(kit.dp(10), 0, 0, 0) }, LinearLayout.LayoutParams(0, -2, 1f))
        r.addView(kit.button(if (on) "Open" else btn, !on) { open() }.apply { setPadding(kit.dp(18), kit.dp(8), kit.dp(18), kit.dp(8)) })
        return r
    }

    private var updateBox: LinearLayout? = null

    private fun checkUpdate(out: TextView) {
        out.text = "Checking..."
        Thread {
            val i = Updater.fetch()
            act.runOnUiThread {
                when {
                    i == null -> out.text = "No internet. Cannot check right now."
                    !Updater.isNewer(i) -> out.text = "You have the latest version."
                    else -> {
                        out.text = ""
                        updateBox?.let { it.visibility = View.VISIBLE; UpdateView.fill(act, kit, it, i) }
                    }
                }
            }
        }.start()
    }
}

/** Opens the settings page on its own (kept for old shortcuts). */
class SettingsActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        startActivity(Intent(this, MainActivity::class.java).putExtra("tab", 3))
        finish()
    }
}
