package app.syncdeck.ui

import android.app.Activity
import android.app.Dialog
import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import app.syncdeck.core.Device
import app.syncdeck.core.Engine
import org.json.JSONObject

/** Browse another device's shared folders: Play (stream), Download, or Send a file to it. */
class BrowserActivity : Activity() {
    private lateinit var kit: Kit
    private lateinit var engine: Engine
    private lateinit var list: LinearLayout
    private lateinit var title: TextView
    private lateinit var status: TextView
    private var devId = ""
    private var devName = ""
    private var share = ""
    private var path = ""
    private var filter = "all"
    private var last: JSONObject? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        kit = Kit.of(this)
        engine = Engine.get(this)
        devId = intent.getStringExtra("id") ?: ""
        devName = intent.getStringExtra("name") ?: "Device"

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(kit.dp(20), kit.dp(24), kit.dp(20), kit.dp(24))
        }
        title = kit.text(devName, 20f, bold = true)
        root.addView(title)
        status = kit.text("", 13f, Theme.MUTED)
        root.addView(status)
        val send = kit.text("Send a file to $devName", 15f, bold = true).apply {
            gravity = Gravity.CENTER
            setPadding(0, kit.dp(14), 0, kit.dp(14))
        }
        kit.clickable(send) { pickFile() }
        root.addView(send, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            .apply { topMargin = kit.dp(12); bottomMargin = kit.dp(8) })
        val chips = LinearLayout(this)
        for ((k, label) in listOf("all" to "All", "video" to "Video", "audio" to "Music", "photo" to "Photos")) {
            chips.addView(kit.chip(label, filter == k) { filter = k; render(last ?: return@chip) }, kit.weight(3, 3))
        }
        root.addView(chips, kit.lp(bottom = 8))
        list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(list)
        setContentView(ScrollView(this).apply { setBackgroundColor(Theme.BG); isFillViewport = true; addView(root) })
        load()
    }

    override fun onResume() {
        super.onResume()
        engine.touch()
    }

    private fun dev(): Device? = engine.discovery.find(devId)

    private fun load() {
        val d = dev()
        if (d == null) { status.text = "Device is offline"; return }
        status.text = "Loading…"
        Thread {
            try {
                val j = if (share.isEmpty()) engine.getJson(d, "/api/shares", emptyMap())
                else engine.getJson(d, "/api/list", mapOf("share" to share, "path" to path))
                runOnUiThread { render(j) }
            } catch (e: Exception) {
                runOnUiThread { status.text = e.message ?: "Failed" }
            }
        }.start()
    }

    private fun row(label: String, right: String, onClick: () -> Unit): View {
        val r = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(kit.dp(16), kit.dp(12), kit.dp(16), kit.dp(12))
        }
        r.addView(kit.text(label, 16f), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        if (right.isNotEmpty()) r.addView(kit.text(right, 13f, Theme.MUTED))
        kit.clickable(r, 14, false, onClick)
        r.layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            .apply { setMargins(0, kit.dp(4), 0, kit.dp(4)) }
        return r
    }

    private fun render(j: JSONObject) {
        last = j
        status.text = ""
        list.removeAllViews()
        if (share.isEmpty()) {
            title.text = devName
            val arr = j.optJSONArray("shares")
            if (arr == null || arr.length() == 0) status.text = "Nothing shared on this device"
            for (i in 0 until (arr?.length() ?: 0)) {
                val s = arr!!.getJSONObject(i)
                list.addView(row(s.optString("name"), "") { share = s.optString("id"); path = ""; load() })
            }
            return
        }
        title.text = "$devName  /  $path"
        if (canEdit()) list.addView(row("+  New folder", "") {
            input("New folder") { n -> fileOp("mkdir", path, n) }
        })
        val arr = j.optJSONArray("entries")
        if (arr == null || arr.length() == 0) status.text = "Empty folder"
        for (i in 0 until (arr?.length() ?: 0)) {
            val e = arr!!.getJSONObject(i)
            val name = e.optString("name")
            val rel = if (path.isEmpty()) name else "$path/$name"
            if (e.optBoolean("dir")) {
                list.addView(row(name, "") { path = rel; load() }.also { v ->
                    if (canEdit()) v.setOnLongClickListener { editDialog(name, rel, true); true }
                })
            } else if (matches(name)) {
                list.addView(row(name, Kit.size(e.optLong("size"))) { fileDialog(name, rel) })
            }
        }
        if (list.childCount > 0) list.getChildAt(0).requestFocus()
    }

    private fun canEdit() = dev()?.type == "pc"

    private fun fileOp(op: String, rel: String, to: String = "") {
        val d = dev() ?: return
        Thread {
            val r = try { engine.ctl(d, JSONObject().put("a", "fileop").put("id", share).put("p", rel).put("k", op).put("t", to)) }
            catch (e: Exception) { JSONObject().put("ok", false).put("error", "Cannot reach device") }
            runOnUiThread {
                if (!r.optBoolean("ok", true)) Toast.makeText(this, r.optString("error", "Failed"), Toast.LENGTH_LONG).show()
                load()
            }
        }.start()
    }

    private fun input(title: String, preset: String = "", go: (String) -> Unit) {
        val et = android.widget.EditText(this).apply { setText(preset); setSingleLine() }
        android.app.AlertDialog.Builder(this).setTitle(title).setView(et)
            .setPositiveButton("OK") { _, _ -> go(et.text.toString().trim()) }.setNegativeButton("Cancel", null).show()
    }

    private fun editDialog(name: String, rel: String, isDir: Boolean) {
        android.app.AlertDialog.Builder(this).setTitle(name)
            .setItems(arrayOf("Rename", "Delete")) { _, i ->
                if (i == 0) input("Rename", name) { n -> if (n.isNotEmpty()) fileOp("rename", rel, n) }
                else android.app.AlertDialog.Builder(this).setMessage((if (isDir) "Delete folder and everything in it?\n" else "Delete this file?\n") + name)
                    .setPositiveButton("Delete") { _, _ -> fileOp("delete", rel) }.setNegativeButton("Cancel", null).show()
            }.show()
    }

    /** The media files after this one in the same folder, so the next one can start by itself. */
    private fun queueAfter(d: Device, name: String): Pair<ArrayList<String>, ArrayList<String>> {
        val urls = ArrayList<String>(); val titles = ArrayList<String>()
        val arr = last?.optJSONArray("entries") ?: return Pair(urls, titles)
        val wantAudio = audioRe.matches(name)
        var seen = false
        for (i in 0 until arr.length()) {
            val e = arr.getJSONObject(i)
            val n = e.optString("name")
            if (e.optBoolean("dir")) continue
            if (n == name) { seen = true; continue }
            if (seen && Kit.isMedia(n) && audioRe.matches(n) == wantAudio) {
                urls.add(engine.streamUrl(d, share, if (path.isEmpty()) n else "$path/$n")); titles.add(n)
            }
        }
        return Pair(urls, titles)
    }

    private val audioRe = Regex(".*\\.(mp3|m4a|aac|flac|wav|ogg|opus)$", RegexOption.IGNORE_CASE)
    private fun matches(n: String) = when (filter) {
        "video" -> Kit.isMedia(n) && !audioRe.matches(n)
        "audio" -> audioRe.matches(n)
        "photo" -> Kit.isImage(n)
        else -> true
    }

    /** A subtitle file with the same name next to the video (srt, ass, ssa, vtt, sub). */
    private fun findSubtitle(d: Device, name: String, rel: String): String? {
        val base = name.substringBeforeLast('.')
        val arr = last?.optJSONArray("entries") ?: return null
        for (i in 0 until arr.length()) {
            val n = arr.getJSONObject(i).optString("name")
            if (n.startsWith("$base.", true) && n.substringAfterLast('.').lowercase() in listOf("srt", "ass", "ssa", "vtt", "sub")) {
                val r = if (path.isEmpty()) n else "$path/$n"
                return engine.streamUrl(d, share, r)
            }
        }
        return null
    }

    private fun fileDialog(name: String, rel: String) {
        val d = dev() ?: return
        val dialog = Dialog(this)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(kit.dp(24), kit.dp(20), kit.dp(24), kit.dp(20))
            setBackgroundColor(Theme.CARD)
        }
        col.addView(kit.text(name, 16f, bold = true))
        fun btn(label: String, action: () -> Unit) {
            val b = kit.text(label, 18f, bold = true).apply { gravity = Gravity.CENTER; setPadding(0, kit.dp(14), 0, kit.dp(14)) }
            kit.clickable(b, 12) { dialog.dismiss(); action() }
            col.addView(b, LinearLayout.LayoutParams(kit.dp(260), ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = kit.dp(10) })
        }
        if (Kit.isMedia(name)) btn("Play now (no download)") {
            val q = queueAfter(d, name)
            startActivity(Intent(this, PlayerActivity::class.java)
                .putStringArrayListExtra("queue", q.first).putStringArrayListExtra("queueTitles", q.second)
                .putExtra("url", engine.streamUrl(d, share, rel))
                .putExtra("title", name)
                .putExtra("sub", findSubtitle(d, name, rel)))
        }
        if (Kit.isImage(name)) btn("View now (no download)") {
            startActivity(Intent(this, ImageActivity::class.java)
                .putExtra("url", engine.streamUrl(d, share, rel))
                .putExtra("pid", engine.authHeaders(d)["X-Peer-Id"])
                .putExtra("tok", engine.authHeaders(d)["X-Token"]))
        }
        btn("Download") {
            engine.download(d, share, rel, name)
            Toast.makeText(this, "Download started — see Transfers on the home screen", Toast.LENGTH_LONG).show()
        }
        if (canEdit()) btn("Rename / Delete") { editDialog(name, rel, false) }
        btn("Cancel") {}
        dialog.setContentView(col)
        dialog.show()
    }

    // ---------- send a file ----------

    private fun pickFile() {
        try {
            startActivityForResult(
                Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"), 42
            )
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(this, "This device has no file picker. Send from your phone or PC instead.", Toast.LENGTH_LONG).show()
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        val uri: Uri = data?.data ?: return
        if (requestCode != 42 || resultCode != RESULT_OK) return
        val d = dev() ?: run { Toast.makeText(this, "Device is offline", Toast.LENGTH_SHORT).show(); return }
        var name = "file"
        var size = -1L
        contentResolver.query(uri, null, null, null, null)?.use { c ->
            if (c.moveToFirst()) {
                val ni = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                val si = c.getColumnIndex(OpenableColumns.SIZE)
                if (ni >= 0) name = c.getString(ni) ?: name
                if (si >= 0 && !c.isNull(si)) size = c.getLong(si)
            }
        }
        if (size < 0) size = contentResolver.openAssetFileDescriptor(uri, "r")?.use { it.length } ?: -1L
        val input = contentResolver.openInputStream(uri)
        if (size < 0 || input == null) {
            Toast.makeText(this, "Could not read that file", Toast.LENGTH_LONG).show()
            return
        }
        engine.send(d, name, size, input)
        Toast.makeText(this, "Sending — see Transfers on the home screen", Toast.LENGTH_LONG).show()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        when {
            path.isNotEmpty() -> { path = path.substringBeforeLast('/', ""); load() }
            share.isNotEmpty() -> { share = ""; load() }
            else -> super.onBackPressed()
        }
    }
}
