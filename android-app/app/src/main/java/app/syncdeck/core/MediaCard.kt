package app.syncdeck.core

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import org.json.JSONObject

/** Lock-screen card with play buttons for a PC or TV. Works from Android 5.1. Swipe it away to remove it. */
class MediaCard : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        val id = intent.getStringExtra("id") ?: return
        val k = intent.getStringExtra("k") ?: return
        val done = goAsync()
        Thread {
            try {
                val engine = Engine.get(ctx)
                engine.discovery.find(id)?.let { engine.ctl(it, JSONObject().put("a", "media").put("k", k)) }
            } catch (_: Exception) {
            } finally {
                done.finish()
            }
        }.start()
    }

    companion object {
        fun show(ctx: Context, id: String, name: String) {
            val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            val builder = if (Build.VERSION.SDK_INT >= 26) {
                nm.createNotificationChannel(NotificationChannel("syncdeck_media", "SyncDecK media buttons", NotificationManager.IMPORTANCE_LOW))
                Notification.Builder(ctx, "syncdeck_media")
            } else {
                @Suppress("DEPRECATION")
                Notification.Builder(ctx)
            }
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= 23) PendingIntent.FLAG_IMMUTABLE else 0)
            listOf(
                Triple("prev", "Previous", android.R.drawable.ic_media_previous),
                Triple("playpause", "Play", android.R.drawable.ic_media_play),
                Triple("next", "Next", android.R.drawable.ic_media_next),
            ).forEachIndexed { i, (k, label, icon) ->
                val pi = PendingIntent.getBroadcast(ctx, 70 + i,
                    Intent(ctx, MediaCard::class.java).putExtra("id", id).putExtra("k", k), flags)
                @Suppress("DEPRECATION")
                builder.addAction(Notification.Action.Builder(icon, label, pi).build())
            }
            builder.setSmallIcon(android.R.drawable.ic_media_play)
                .setContentTitle(name)
                .setContentText("Media buttons")
                .setVisibility(Notification.VISIBILITY_PUBLIC)
                .setStyle(Notification.MediaStyle().setShowActionsInCompactView(0, 1, 2))
            nm.notify(7001, builder.build())
        }
    }
}
