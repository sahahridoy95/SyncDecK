package app.syncdeck.core

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.BatteryManager
import org.json.JSONObject

/** Tells the PC once when this phone is fully charged or nearly empty. */
class BatteryWatch : BroadcastReceiver() {
    private var said = ""

    override fun onReceive(ctx: Context, i: Intent) {
        val level = i.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) * 100 / maxOf(1, i.getIntExtra(BatteryManager.EXTRA_SCALE, 100))
        val plugged = i.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0
        val now = when {
            plugged && level >= 100 -> "full"
            !plugged && level in 0..15 -> "low"
            level in 25..95 -> ""
            else -> said
        }
        if (now == said) return
        said = now
        if (now.isEmpty()) return
        val e = Engine.get(ctx)
        val text = e.self.name + if (now == "full") " is fully charged" else " battery is low ($level%)"
        Thread {
            for (d in e.discovery.online()) {
                if (d.type != "pc" || !e.config.peers().containsKey(d.id)) continue
                try {
                    e.board(d, JSONObject().put("op", "add").put("kind", "remind").put("text", text).put("at", System.currentTimeMillis() / 1000))
                } catch (_: Exception) {
                }
            }
        }.start()
    }
}
