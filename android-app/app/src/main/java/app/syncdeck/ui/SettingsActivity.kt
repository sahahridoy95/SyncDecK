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
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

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
        for ((k, _) in Theme.accents) {
            cols.addView(kit.chip(k.replaceFirstChar { it.uppercase() }, cfg().accent == k) { cfg().accent = k; onLookChanged() }, kit.weight(2, 2))
        }
        look.addView(cols, kit.lp(top = 6))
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

        root.addView(kit.section("This device can be controlled"), kit.lp(top = 22, bottom = 8))
        val perm = kit.card()
        perm.addView(kit.text("Lets paired devices change volume and brightness here.", 13f, Theme.MUTED))
        if (Build.VERSION.SDK_INT >= 23) {
            perm.addView(kit.button("Allow brightness control") {
                try {
                    act.startActivity(Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS, Uri.parse("package:" + act.packageName)))
                } catch (_: Exception) {
                    Toast.makeText(act, "Not available on this device", Toast.LENGTH_SHORT).show()
                }
            }, kit.lp(top = 10))
        }
        if (BuildConfig.TV) {
            perm.addView(kit.text("To press arrows, OK, Back and Home on this TV from a phone or PC, turn on SyncDecK TV Remote in Accessibility.", 13f, Theme.MUTED), kit.lp(top = 12))
            perm.addView(kit.button("Open accessibility settings") {
                try { act.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) } catch (_: Exception) {
                    Toast.makeText(act, "Open Settings, then Accessibility, on the TV", Toast.LENGTH_LONG).show()
                }
            }, kit.lp(top = 8))
        }
        root.addView(perm)

        root.addView(kit.section("About"), kit.lp(top = 22, bottom = 8))
        val about = kit.card()
        about.addView(kit.text("SyncDecK", 18f, bold = true))
        about.addView(kit.text("Free and open source. No cloud. Your devices talk over your own Wi-Fi.", 13f, Theme.MUTED))
        about.addView(kit.text("Version  " + BuildConfig.VERSION_NAME, 14f), kit.lp(top = 12))
        about.addView(kit.text("Developer  Hridoy Saha", 14f))
        about.addView(kit.text("Made with  Claude and GitHub", 14f))
        val result = kit.text("", 13f, Theme.MUTED)
        about.addView(kit.button("Check for updates") { checkUpdate(result) }, kit.lp(top = 12))
        about.addView(result, kit.lp(top = 6))
        root.addView(about)

        val quit = kit.button("Quit SyncDecK") {
            act.stopService(Intent(act, SyncService::class.java))
            ScreenService.stop(act)
            act.finishAndRemoveTask()
        }
        quit.setTextColor(Theme.BAD)
        root.addView(quit, kit.lp(top = 22))
        return scroll
    }

    private fun checkUpdate(out: TextView) {
        out.text = "Checking..."
        Thread {
            var msg: String
            var url: String? = null
            try {
                val c = URL("https://api.github.com/repos/sahahridoy95/SyncDecK/releases/latest").openConnection() as HttpURLConnection
                c.connectTimeout = 6000
                c.readTimeout = 6000
                c.setRequestProperty("Accept", "application/vnd.github+json")
                if (c.responseCode == 200) {
                    val j = JSONObject(c.inputStream.bufferedReader().use { it.readText() })
                    val tag = j.optString("tag_name")
                    url = j.optString("html_url")
                    msg = if (tag.trimStart('v') != BuildConfig.VERSION_NAME.trimStart('v')) "New version $tag is available." else "You have the latest version."
                } else {
                    msg = "Cannot see releases (the repository may be private)."
                }
                c.disconnect()
            } catch (e: Exception) {
                msg = "No internet. Cannot check right now."
            }
            act.runOnUiThread {
                out.text = msg
                if (url != null && msg.startsWith("New")) {
                    out.text = "$msg Tap here to open the download page."
                    out.setTextColor(Theme.ACCENT)
                    out.setOnClickListener { try { act.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) } catch (_: Exception) {} }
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
