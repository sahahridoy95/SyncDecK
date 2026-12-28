package app.syncdeck.ui

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import app.syncdeck.core.Engine
import org.json.JSONObject

/** Play the games installed on a PC here: the game runs on the PC, this device shows it and sends the controls. */
class GamesActivity : Activity() {
    private lateinit var kit: Kit
    private lateinit var engine: Engine
    private lateinit var info: TextView
    private lateinit var list: LinearLayout
    private lateinit var chips: LinearLayout
    private var devId = ""
    private val ui = Handler(Looper.getMainLooper())
    @Volatile private var alive = true
    @Volatile private var loaded = false
    private var tvId = ""
    private lateinit var screens: LinearLayout

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        kit = Kit.of(this)
        engine = Engine.get(this)
        devId = intent.getStringExtra("id") ?: ""
        val name = intent.getStringExtra("name") ?: "PC"

        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(kit.dp(18), kit.dp(20), kit.dp(18), kit.dp(24)) }
        val head = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        head.addView(kit.icon("back", 28, Theme.TEXT).also { kit.clickable(it, 14) { finish() }; it.setPadding(kit.dp(10), kit.dp(10), kit.dp(10), kit.dp(10)) },
            LinearLayout.LayoutParams(kit.dp(48), kit.dp(48)))
        val nm = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(kit.dp(12), 0, 0, 0) }
        nm.addView(kit.text("Play PC games", 20f, bold = true))
        nm.addView(kit.text(name, 12f, Theme.MUTED))
        head.addView(nm)
        col.addView(head)

        chips = LinearLayout(this)
        col.addView(kit.section("Quality"), kit.lp(top = 18, bottom = 6))
        col.addView(chips)
        drawChips()

        screens = LinearLayout(this)
        val tvs = engine.discovery.online().filter { it.type == "tv" && it.id != engine.self.id }
        if (tvs.isNotEmpty()) {
            col.addView(kit.section("Show the game on"), kit.lp(top = 18, bottom = 6))
            col.addView(screens)
            drawScreens(tvs)
        }
        info = kit.text("Getting ready...", 13f, Theme.MUTED)
        col.addView(info, kit.lp(top = 14))

        col.addView(kit.button("Show my PC screen", true) { start(null) }, kit.lp(top = 14))
        col.addView(kit.section("Installed games"), kit.lp(top = 20, bottom = 6))
        list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        col.addView(list)
        setContentView(ScrollView(this).apply { setBackgroundColor(Theme.BG); isFillViewport = true; addView(col) })
        prepare()
    }

    private fun drawScreens(tvs: List<app.syncdeck.core.Device>) {
        screens.removeAllViews()
        screens.addView(kit.chip("This screen", tvId.isEmpty()) { tvId = ""; drawScreens(tvs) }, LinearLayout.LayoutParams(-2, -2).apply { rightMargin = kit.dp(8) })
        for (t in tvs) screens.addView(kit.chip(t.name, tvId == t.id) { tvId = t.id; drawScreens(tvs) }, LinearLayout.LayoutParams(-2, -2).apply { rightMargin = kit.dp(8) })
    }

    private fun drawChips() {
        chips.removeAllViews()
        for ((k, label) in listOf("fast" to "Fast", "balanced" to "Balanced", "best" to "Best")) {
            chips.addView(kit.chip(label, engine.config.gameQuality == k) { engine.config.gameQuality = k; drawChips() },
                LinearLayout.LayoutParams(-2, -2).apply { rightMargin = kit.dp(8) })
        }
    }

    /** Asks the PC to get its video engine (one time download), waits, then lists the games. */
    private fun prepare() {
        val d = engine.discovery.find(devId)
        if (d == null) { info.text = "The PC is not reachable. Wake it up and try again."; return }
        Thread {
            try {
                engine.ctl(d, JSONObject().put("a", "gameprep"))
                var guard = 0
                while (alive && guard++ < 900) {
                    val r = engine.ctl(d, JSONObject().put("a", "state"))
                    if (!r.optBoolean("ok", false)) { say("The PC did not answer"); return@Thread }
                    if (!r.optBoolean("canGame", false)) { say("This PC cannot stream games"); return@Thread }
                    if (r.optBoolean("gameReady", false)) { loadGames(); return@Thread }
                    val err = r.optString("gameErr", "")
                    val pct = r.optInt("gamePct", 0)
                    say(if (err.isNotEmpty()) "Preparing again... ($err)" else "The PC is getting its video engine ready, one time only: $pct%")
                    if (err.isNotEmpty()) engine.ctl(d, JSONObject().put("a", "gameprep"))
                    Thread.sleep(1000)
                }
            } catch (_: Exception) {
                say("Lost the connection to the PC")
            }
        }.start()
    }

    private fun say(t: String) { ui.post { if (alive) info.text = t } }

    private fun loadGames() {
        val d = engine.discovery.find(devId) ?: return
        val r = try { engine.ctl(d, JSONObject().put("a", "games")) } catch (_: Exception) { JSONObject() }
        val arr = r.optJSONArray("games")
        ui.post {
            if (!alive) return@post
            loaded = true
            info.text = "Ready. The game runs on the PC; you play from here."
            list.removeAllViews()
            if (arr == null || arr.length() == 0) {
                list.addView(kit.text("No Steam or Epic games found. Use Show my PC screen and open any game on the PC.", 13f, Theme.MUTED))
                return@post
            }
            val plays = getSharedPreferences("plays", MODE_PRIVATE)
            (0 until arr.length()).map { arr.getJSONObject(it) }
                .sortedByDescending { plays.getInt(it.optString("id"), 0) }
                .forEach { g ->
                    val id = g.optString("id")
                    val n = plays.getInt(id, 0)
                    val label = if (n > 0) "${g.optString("name")}  \u00B7  played $n\u00D7" else g.optString("name")
                    list.addView(kit.button(label) {
                        plays.edit().putInt(id, n + 1).apply()
                        start(id)
                    }, kit.lp(bottom = 6))
                }
        }
    }

    private fun start(gameId: String?) {
        if (!loaded) { info.text = "Wait a moment, the PC is still getting ready."; return }
        val d = engine.discovery.find(devId) ?: run { info.text = "The PC is not reachable"; return }
        val go = {
            val q = engine.config.gameQuality
            val (w, h, fps) = when (q) { "fast" -> Triple(960, 540, 60); "best" -> Triple(1920, 1080, 60); else -> Triple(1280, 720, 60) }
            val tv = if (tvId.isEmpty()) null else engine.discovery.find(tvId)
            if (tv == null) {
                startActivity(Intent(this, GamepadActivity::class.java).putExtra("id", devId).putExtra("video", true)
                    .putExtra("q", q).putExtra("w", w).putExtra("h", h).putExtra("fps", fps))
            } else {
                // the TV shows the picture, this phone becomes the controller
                Thread {
                    val r = try { engine.ctl(tv, JSONObject().put("a", "gametv").put("pc", devId).put("q", q).put("w", if (q == "fast") 1280 else 1920).put("h", if (q == "fast") 720 else 1080).put("fps", fps)) } catch (_: Exception) { JSONObject().put("ok", false).put("error", "The TV did not answer") }
                    ui.post {
                        if (r.optBoolean("ok", false)) startActivity(Intent(this, GamepadActivity::class.java).putExtra("id", devId))
                        else info.text = r.optString("error", "The TV could not start the picture")
                    }
                }.start()
            }
        }
        if (gameId == null) { go(); return }
        info.text = "Starting the game on the PC..."
        Thread {
            try {
                val r = engine.ctl(d, JSONObject().put("a", "launchgame").put("id", gameId))
                if (!r.optBoolean("ok", false)) { say(r.optString("error", "Could not start that game")); return@Thread }
                Thread.sleep(3500)
                ui.post { if (alive) { info.text = "Ready."; go() } }
            } catch (_: Exception) {
                say("Lost the connection to the PC")
            }
        }.start()
    }

    override fun onResume() { super.onResume(); engine.touch() }
    override fun onDestroy() { alive = false; super.onDestroy() }
}
