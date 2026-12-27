package app.syncdeck.ui

import android.app.Activity
import android.app.AlertDialog
import android.app.DatePickerDialog
import android.app.TimePickerDialog
import android.os.Bundle
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.Toast
import app.syncdeck.core.Engine
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/** Also shows the routine buttons when opened with mode=routines. The family board kept on the PC: notices, calendar and reminders. */
class BoardActivity : Activity() {
    private lateinit var kit: Kit
    private lateinit var engine: Engine
    private lateinit var list: LinearLayout
    private var devId = ""
    private var routines = false
    private val kinds = listOf("note" to "Notice", "event" to "Calendar", "remind" to "Reminder")

    override fun onCreate(s: Bundle?) {
        super.onCreate(s)
        kit = Kit.of(this)
        engine = Engine.get(this)
        devId = intent.getStringExtra("id") ?: ""
        routines = intent.getStringExtra("mode") == "routines"
        val (sv, col) = kit.page(if (routines) "Routines" else "Home board", intent.getStringExtra("name") ?: "")
        if (!routines) col.addView(kit.button("Add something", true) { askKind() }, kit.lp(12, 4))
        list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        col.addView(list)
        setContentView(sv)
    }

    override fun onResume() {
        super.onResume()
        load(null)
    }

    private fun toast(t: String) = Toast.makeText(this, t, Toast.LENGTH_SHORT).show()

    private fun load(change: JSONObject?) {
        val d = engine.discovery.find(devId) ?: return toast("The PC is offline")
        Thread {
            try {
                val r = engine.board(d, change, if (routines) "/api/routines" else "/api/board")
                runOnUiThread { show(r) }
            } catch (e: Exception) {
                runOnUiThread { toast(e.message ?: "Could not reach the PC") }
            }
        }.start()
    }

    private fun show(r: JSONObject) {
        list.removeAllViews()
        val a = r.optJSONArray("items") ?: return
        val items = (0 until a.length()).map { a.getJSONObject(it) }
        if (routines) {
            if (items.isEmpty()) list.addView(kit.text("Make routines on the PC first.", 14f, Theme.MUTED), kit.lp(12))
            for (x in items) list.addView(kit.button(x.optString("name")) {
                load(JSONObject().put("run", x.optString("id")))
                toast("Started " + x.optString("name"))
            }, kit.lp(8))
            return
        }
        if (items.isEmpty()) list.addView(kit.text("Nothing on the board yet.", 14f, Theme.MUTED), kit.lp(12))
        val fmt = SimpleDateFormat("d MMM, h:mm a", Locale.getDefault())
        for ((kind, title) in kinds) {
            val some = items.filter { it.optString("kind") == kind }.sortedBy { it.optBoolean("done") }
            if (some.isEmpty()) continue
            list.addView(kit.section(title), kit.lp(16, 6))
            for (it in some) {
                val done = it.optBoolean("done")
                val at = it.optLong("at")
                val due = kind == "remind" && !done && at * 1000 <= System.currentTimeMillis()
                var line = (if (done) "\u2713  " else "") + it.optString("text")
                if (at > 0) line += "\n" + (if (due) "Due now  " else "") + fmt.format(Date(at * 1000))
                val row = kit.text(line, 15f, if (done) Theme.MUTED else Theme.TEXT, due)
                row.setPadding(kit.dp(14), kit.dp(12), kit.dp(14), kit.dp(12))
                kit.clickable(row, 14) { askItem(it) }
                list.addView(row, kit.lp(4))
            }
        }
    }

    private fun askItem(it: JSONObject) {
        val first = if (it.optBoolean("done")) "Mark as not done" else "Mark as done"
        AlertDialog.Builder(this).setTitle(it.optString("text"))
            .setItems(arrayOf(first, "Remove")) { _, i ->
                load(JSONObject().put("op", if (i == 0) "toggle" else "del").put("id", it.optString("id")))
            }.show()
    }

    private fun askKind() {
        AlertDialog.Builder(this).setTitle("Add")
            .setItems(kinds.map { it.second }.toTypedArray()) { _, i -> askText(kinds[i].first, kinds[i].second) }
            .show()
    }

    private fun askText(kind: String, title: String) {
        val et = EditText(this).apply { hint = "Write here" }
        AlertDialog.Builder(this).setTitle(title).setView(et)
            .setPositiveButton("OK") { _, _ ->
                val t = et.text.toString().trim()
                if (t.isEmpty()) return@setPositiveButton
                val o = JSONObject().put("op", "add").put("kind", kind).put("text", t)
                if (kind == "event" || kind == "remind") askWhen(o) else load(o)
            }
            .setNegativeButton("Cancel", null).show()
    }

    private fun askWhen(o: JSONObject) {
        val c = Calendar.getInstance()
        DatePickerDialog(this, { _, y, m, day ->
            TimePickerDialog(this, { _, h, min ->
                c.set(y, m, day, h, min, 0)
                load(o.put("at", c.timeInMillis / 1000))
            }, c.get(Calendar.HOUR_OF_DAY), c.get(Calendar.MINUTE), false).show()
        }, c.get(Calendar.YEAR), c.get(Calendar.MONTH), c.get(Calendar.DAY_OF_MONTH)).show()
    }
}
