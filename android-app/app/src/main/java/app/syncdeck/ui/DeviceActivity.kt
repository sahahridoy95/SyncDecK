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
    private lateinit var grid: LinearLayout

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
        nm.addView(kit.text(engine.config.nick(devId).ifEmpty { devName }, 20f, bold = true))
        val isOn = engine.discovery.online().any { it.id == devId }
        nm.addView(kit.text(if (isOn) "Connected" else "Offline", 12f, if (isOn) Theme.OK else Theme.MUTED))
        head.addView(nm)
        col.addView(head)

        warn = kit.text("", 13f, Theme.BAD).apply { visibility = View.GONE }
        col.addView(warn, kit.lp(top = 12))

        grid = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        col.addView(grid)
        buildTiles(null)
        setContentView(ScrollView(this).apply { setBackgroundColor(Theme.BG); isFillViewport = true; addView(col) })
        if (engine.discovery.online().any { it.id == devId }) checkState()
        when (intent.getStringExtra("do")) {
            "test" -> testControls()
            "ring" -> send(JSONObject().put("a", "ring"))
        }
    }

    /** For a new phone: copies this phone's photos and videos over, newest first. Nothing is removed here. */
    private fun askMove() {
        val counts = intArrayOf(50, 500, 5000)
        android.app.AlertDialog.Builder(this).setTitle("Copy photos and videos, newest first")
            .setItems(arrayOf("Newest 50", "Newest 500", "Newest 5000")) { _, i -> movePhotos(counts[i]) }
            .show()
    }

    private fun movePhotos(max: Int) {
        val d = engine.discovery.find(devId) ?: return
        Thread {
            val items = ArrayList<Triple<String, Long, () -> java.io.InputStream?>>()
            val base = android.provider.MediaStore.Files.getContentUri("external")
            try {
                contentResolver.query(base, arrayOf("_id", "_display_name", "_size"),
                    "media_type IN (1,3) AND _size > 0", null, "date_added DESC")?.use { c ->
                    while (c.moveToNext() && items.size < max) {
                        val uri = android.content.ContentUris.withAppendedId(base, c.getLong(0))
                        val name = c.getString(1) ?: continue
                        items.add(Triple(name, c.getLong(2), { contentResolver.openInputStream(uri) }))
                    }
                }
            } catch (_: Exception) {
            }
            runOnUiThread {
                val msg = if (items.isEmpty()) "No photos found. Allow photo access for SyncDecK." else "Sending ${items.size} files — see Transfers"
                android.widget.Toast.makeText(this, msg, android.widget.Toast.LENGTH_LONG).show()
                if (items.isNotEmpty()) engine.sendAll(d, items)
            }
        }.start()
    }

    /** Records a short message and sends it as a sound file: a simple intercom. */
    private fun voiceNote() {
        if (android.os.Build.VERSION.SDK_INT >= 23 &&
            checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(android.Manifest.permission.RECORD_AUDIO), 41)
            return
        }
        val file = java.io.File(cacheDir, "voice.m4a")
        val rec = android.media.MediaRecorder()
        try {
            rec.setAudioSource(android.media.MediaRecorder.AudioSource.MIC)
            rec.setOutputFormat(android.media.MediaRecorder.OutputFormat.MPEG_4)
            rec.setAudioEncoder(android.media.MediaRecorder.AudioEncoder.AAC)
            rec.setMaxDuration(60_000)
            rec.setOutputFile(file.absolutePath)
            rec.prepare()
            rec.start()
        } catch (_: Exception) {
            rec.release()
            android.widget.Toast.makeText(this, "The microphone is busy", android.widget.Toast.LENGTH_LONG).show()
            return
        }
        var done = false
        fun finishNote(send: Boolean) {
            if (done) return
            done = true
            val ok = try { rec.stop(); true } catch (_: RuntimeException) { false }
            rec.release()
            val d = engine.discovery.find(devId)
            if (!send || !ok || d == null) { file.delete(); return }
            val name = "Voice-" + java.text.SimpleDateFormat("HHmmss", java.util.Locale.US).format(java.util.Date()) + ".m4a"
            engine.send(d, name, file.length(), file.inputStream())
            android.widget.Toast.makeText(this, "Voice note sent", android.widget.Toast.LENGTH_SHORT).show()
        }
        val box = android.app.AlertDialog.Builder(this).setTitle("Recording (up to 1 minute)")
            .setPositiveButton("Send") { _, _ -> finishNote(true) }
            .setNegativeButton("Cancel") { _, _ -> finishNote(false) }
            .create()
        box.setOnDismissListener { finishNote(false) }
        stopNote = { box.dismiss() }
        box.show()
    }

    private var stopNote: (() -> Unit)? = null

    override fun onPause() {
        stopNote?.invoke()
        stopNote = null
        super.onPause()
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        if (requestCode == 41 && grantResults.firstOrNull() == android.content.pm.PackageManager.PERMISSION_GRANTED) voiceNote()
    }

    /** Shows only what this device can really do. [caps] is the device's own report (null until it answers). */
    private fun buildTiles(caps: JSONObject?) {
        grid.removeAllViews()
        val online = engine.discovery.online().any { it.id == devId }
        val tiles = ArrayList<Triple<String, String, () -> Unit>>()
        fun add(i: String, l: String, g: () -> Unit) { tiles.add(Triple(i, l, g)) }
        if (!online) {
            if (devType == "pc" && engine.config.mac(devId).isNotEmpty()) add("power", "Wake PC") {
                Thread { engine.wake(engine.config.mac(devId)) }.start()
                warn.text = "Wake signal sent. The PC needs about a minute."
                warn.setTextColor(Theme.OK)
                warn.visibility = View.VISIBLE
            }
        } else {
            add("folder", "Files") {
                startActivity(Intent(this, BrowserActivity::class.java).putExtra("id", devId).putExtra("name", devName))
            }
            add("remote", "Remote") { startActivity(Intent(this, RemoteActivity::class.java).putExtra("id", devId)) }
            add("gear", "Test controls") { testControls() }
            if (devType == "phone") add("image", "Move photos") { askMove() }
            if (packageManager.hasSystemFeature(android.content.pm.PackageManager.FEATURE_MICROPHONE)) add("volume", "Voice note") { voiceNote() }
            if (devType == "pc" || devType == "phone") add("swap", "Open link") { askLink() }
            if (devType == "pc") add("power", "Sleep timer") { askSleep() }
            if (devType == "pc") add("play", "Routines") { startActivity(Intent(this, BoardActivity::class.java).putExtra("id", devId).putExtra("name", devName).putExtra("mode", "routines")) }
            if (devType == "pc") add("screen", "Draw") { startActivity(Intent(this, CanvasActivity::class.java).putExtra("id", devId)) }
            if (devType == "pc") add("home", "Home board") { startActivity(Intent(this, BoardActivity::class.java).putExtra("id", devId).putExtra("name", devName)) }
            add("screen", "Watch screen") { startActivity(Intent(this, ScreenViewActivity::class.java).putExtra("id", devId)) }
            val canGame = caps?.optBoolean("canGame", false) ?: false
            val hasPad = !Kit.isTv && devType == "pc"
            if (devType == "pc" && canGame && app.syncdeck.core.GameStream.canDecode())
                add("pad", "Game") { startActivity(Intent(this, GamesActivity::class.java).putExtra("id", devId).putExtra("name", devName)) }
            else if (hasPad) add("pad", "Game pad") { startActivity(Intent(this, GamepadActivity::class.java).putExtra("id", devId)) }
            if (devType == "phone") add("bell", "Find phone") { send(JSONObject().put("a", "ring")) }
            else if (devType != "pc") add("bell", "Ring") { send(JSONObject().put("a", "ring")) }
        }
        for (pair in tiles.chunked(2)) {
            val row = LinearLayout(this)
            for ((icon, label, go) in pair) row.addView(tile(icon, label, go), LinearLayout.LayoutParams(0, kit.dp(120), 1f).apply { setMargins(kit.dp(6), kit.dp(6), kit.dp(6), kit.dp(6)) })
            if (pair.size == 1) row.addView(View(this), LinearLayout.LayoutParams(0, kit.dp(120), 1f))
            grid.addView(row, kit.lp(top = 8))
        }
    }

    private fun tile(icon: String, label: String, go: () -> Unit): View {
        val c = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER }
        c.addView(kit.icon(icon, 34))
        c.addView(kit.text(label, 15f, Theme.TEXT, true).apply { gravity = Gravity.CENTER }, kit.lp(top = 8))
        kit.clickable(c, 18, false) { go() }
        return c
    }

    /** Sends five small messages and reports how long they took, which is the lag you feel on the remote. */
    private fun testControls() {
        val d = engine.discovery.find(devId) ?: return
        warn.text = "Testing..."
        warn.setTextColor(Theme.MUTED)
        warn.visibility = View.VISIBLE
        Thread {
            var msg: String
            var good = false
            try {
                val times = ArrayList<Long>()
                var last = JSONObject()
                for (i in 0 until 5) {
                    val t0 = System.currentTimeMillis()
                    last = engine.ctl(d, JSONObject().put("a", "state"))
                    times.add(System.currentTimeMillis() - t0)
                }
                val avg = times.sum() / times.size
                val verdict = if (avg < 40) "excellent" else if (avg < 100) "good" else "slow, move closer to the router"
                msg = "Reply time $avg ms (slowest ${times.maxOrNull() ?: 0} ms) - $verdict. Keys and mouse: " +
                    (if (last.optBoolean("canInject", false)) "yes" else "no") + ". Game: " + (if (last.optBoolean("canGame", false)) "yes" else "no") + "."
                good = avg < 100
            } catch (e: Exception) {
                msg = "The device did not answer."
            }
            runOnUiThread {
                if (!isFinishing) {
                    warn.text = msg
                    warn.setTextColor(if (good) Theme.OK else Theme.BAD)
                }
            }
        }.start()
    }

    private fun askLink() {
        val et = android.widget.EditText(this).apply { hint = "https://..." }
        android.app.AlertDialog.Builder(this).setTitle("Open a link on $devName").setView(et)
            .setPositiveButton("Open") { _, _ ->
                val u = et.text.toString().trim()
                if (u.startsWith("http://") || u.startsWith("https://")) send(JSONObject().put("a", "open.url").put("s", u))
                else android.widget.Toast.makeText(this, "Use a web address that starts with https://", android.widget.Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("Cancel", null).show()
    }

    private fun askSleep() {
        val mins = intArrayOf(15, 30, 60, 0)
        val names = arrayOf("15 minutes", "30 minutes", "1 hour", "Cancel the timer")
        android.app.AlertDialog.Builder(this).setTitle("Sleep $devName after")
            .setItems(names) { _, i -> send(JSONObject().put("a", "sleeptimer").put("n", mins[i]).put("k", "sleep")) }
            .show()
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
                if (r.optBoolean("ok", false)) {
                    engine.config.setMac(devId, r.optString("mac", ""))
                    runOnUiThread { if (!isFinishing) buildTiles(r) }
                }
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
