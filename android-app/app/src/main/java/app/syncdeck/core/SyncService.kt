package app.syncdeck.core

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import app.syncdeck.R
import app.syncdeck.ui.MainActivity

/** Keeps SyncDecK alive in the background (screen off, app minimized) with a quiet notification. */
class SyncService : Service() {
    private var multicast: WifiManager.MulticastLock? = null
    private var battery: BatteryWatch? = null
    private var wifi: WifiManager.WifiLock? = null
    private var cpu: PowerManager.WakeLock? = null
    private val handler = Handler(Looper.getMainLooper())
    private var idleWatching = false

    /** Sleeps by itself when nothing needs it: no screen, no other device talking to us, no transfer. */
    private val idleCheck = object : Runnable {
        override fun run() {
            val e = Engine.get(this@SyncService)
            if (!e.config.active() || (!e.isBusy() && System.currentTimeMillis() - e.lastActive > IDLE_MS)) {
                stopSelf()
                return
            }
            handler.postDelayed(this, 60_000)
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    @Suppress("DEPRECATION")
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        val n = buildNotification()
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            startForeground(NOTIF_ID, n)
        }
        if (multicast == null) {
            val wm = applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
            multicast = wm.createMulticastLock("syncdeck-mc").apply { setReferenceCounted(false); acquire() }
            wifi = wm.createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "syncdeck-wifi")
                .apply { setReferenceCounted(false); acquire() }
            val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
            cpu = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "syncdeck:cpu")
                .apply { setReferenceCounted(false); acquire() }
        }
        val eng = Engine.get(this)
        // TVs have no battery worth reporting
        if (battery == null && !packageManager.hasSystemFeature("android.software.leanback")) {
            battery = BatteryWatch().also { registerReceiver(it, android.content.IntentFilter(Intent.ACTION_BATTERY_CHANGED)) }
        }
        eng.onPairShown = { code, name -> showPairNotification(code, name) }
        eng.touch()
        eng.start()
        if (!idleWatching) {
            idleWatching = true
            handler.postDelayed(idleCheck, 60_000)
        }
        return START_STICKY
    }

    override fun onDestroy() {
        handler.removeCallbacks(idleCheck)
        battery?.let { unregisterReceiver(it) }
        battery = null
        Engine.get(this).stop()
        multicast?.release(); wifi?.release(); cpu?.release()
        multicast = null; wifi = null; cpu = null
        super.onDestroy()
    }

    /** Shows the 6-digit code even when the app is minimized or the screen is off. */
    @Suppress("DEPRECATION")
    private fun showPairNotification(code: String, from: String) {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val open = PendingIntent.getActivity(
            this, 1, Intent(this, MainActivity::class.java),
            if (Build.VERSION.SDK_INT >= 23) PendingIntent.FLAG_IMMUTABLE else 0
        )
        val b = if (Build.VERSION.SDK_INT >= 26) {
            nm.createNotificationChannel(
                NotificationChannel("syncdeck_pair", "SyncDecK pairing", NotificationManager.IMPORTANCE_HIGH)
            )
            Notification.Builder(this, "syncdeck_pair").setTimeoutAfter(120_000)
        } else {
            Notification.Builder(this).setPriority(Notification.PRIORITY_HIGH).setDefaults(Notification.DEFAULT_ALL)
        }
        nm.notify(2, b.setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("$from wants to pair")
            .setContentText("Type this code on it: ${code.substring(0, 3)} ${code.substring(3)}")
            .setContentIntent(open).setAutoCancel(true).build())
    }

    @Suppress("DEPRECATION")
    private fun buildNotification(): Notification {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            if (Build.VERSION.SDK_INT >= 23) PendingIntent.FLAG_IMMUTABLE else 0
        )
        val b = if (Build.VERSION.SDK_INT >= 26) {
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL, "SyncDecK background", NotificationManager.IMPORTANCE_LOW)
            )
            Notification.Builder(this, CHANNEL)
        } else {
            Notification.Builder(this).setPriority(Notification.PRIORITY_LOW)
        }
        val stop = PendingIntent.getService(
            this, 3, Intent(this, SyncService::class.java).setAction(ACTION_STOP),
            if (Build.VERSION.SDK_INT >= 23) PendingIntent.FLAG_IMMUTABLE else 0
        )
        b.addAction(android.R.drawable.ic_menu_close_clear_cancel, "Stop", stop)
        return b.setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("SyncDecK is ready")
            .setContentText("Sleeps by itself after 15 min idle · tap Stop to close now")
            .setContentIntent(open)
            .setOngoing(true)
            .build()
    }

    companion object {
        private const val CHANNEL = "syncdeck_bg"
        private const val NOTIF_ID = 1
        private const val ACTION_STOP = "app.syncdeck.STOP"
        private const val IDLE_MS = 15 * 60 * 1000L

        fun start(ctx: Context) {
            if (!Engine.get(ctx).config.active()) return
            val i = Intent(ctx, SyncService::class.java)
            if (Build.VERSION.SDK_INT >= 26) ctx.startForegroundService(i) else ctx.startService(i)
        }
    }
}
