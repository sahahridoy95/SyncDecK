package app.syncdeck.core

import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.util.DisplayMetrics
import android.view.WindowManager
import app.syncdeck.R
import java.io.ByteArrayOutputStream

/** Shares this phone's screen to paired devices as live JPEG frames (video only). */
class ScreenService : Service() {
    private var projection: MediaProjection? = null
    private var display: VirtualDisplay? = null
    private var reader: ImageReader? = null
    private var thread: HandlerThread? = null
    private var size = Pair(0, 0)

    override fun onBind(intent: Intent?): IBinder? = null

    @Suppress("DEPRECATION")
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        val code = intent?.getIntExtra("code", Activity.RESULT_CANCELED) ?: Activity.RESULT_CANCELED
        val data: Intent? = intent?.getParcelableExtra("data")
        if (code != Activity.RESULT_OK || data == null) {
            stopSelf()
            return START_NOT_STICKY
        }
        val n = notification()
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
        } else {
            startForeground(NOTIF_ID, n)
        }
        try {
            begin(code, data)
        } catch (e: Exception) {
            stopSelf()
        }
        return START_NOT_STICKY
    }

    @Suppress("DEPRECATION")
    private fun begin(code: Int, data: Intent) {
        val mpm = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        val p = mpm.getMediaProjection(code, data)
        projection = p
        p.registerCallback(object : MediaProjection.Callback() {
            override fun onStop() { stopSelf() }
        }, Handler(mainLooper))
        thread = HandlerThread("syncdeck-screen").also { it.start() }
        val (w, h, dpi) = measure()
        display = p.createVirtualDisplay(
            "SyncDecK", w, h, dpi, DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
            newReader(w, h).surface, null, null
        )
        ScreenFeed.running = true
        if (Build.VERSION.SDK_INT >= 29 &&
            checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) == android.content.pm.PackageManager.PERMISSION_GRANTED) {
            try { SoundFeed.start(p) } catch (_: Exception) {} // the picture still works without sound
        }
        Engine.get(this).touch()
    }

    /** Picture size for the screen as it is turned now (longest side of the width capped at 960). */
    @Suppress("DEPRECATION")
    private fun measure(): Triple<Int, Int, Int> {
        val dm = DisplayMetrics()
        (getSystemService(Context.WINDOW_SERVICE) as WindowManager).defaultDisplay.getRealMetrics(dm)
        val longest = maxOf(dm.widthPixels, dm.heightPixels)
        val scale = if (longest > 1280) 1280f / longest else 1f
        return Triple((dm.widthPixels * scale).toInt() and 1.inv(), (dm.heightPixels * scale).toInt() and 1.inv(), dm.densityDpi)
    }

    private fun newReader(w: Int, h: Int): ImageReader {
        size = Pair(w, h)
        val r = ImageReader.newInstance(w, h, PixelFormat.RGBA_8888, 2)
        reader = r
        var lastAt = 0L
        r.setOnImageAvailableListener({ rd ->
            var got: android.media.Image? = null
            try { got = rd.acquireLatestImage() } catch (_: Exception) {}
            val img = got ?: return@setOnImageAvailableListener
            try {
                val now = System.currentTimeMillis()
                if (now - lastAt < 62) return@setOnImageAvailableListener // about 15 frames per second
                lastAt = now
                val plane = img.planes[0]
                val pixelStride = plane.pixelStride
                val rowPadding = plane.rowStride - pixelStride * w
                val bmp = Bitmap.createBitmap(w + rowPadding / pixelStride, h, Bitmap.Config.ARGB_8888)
                bmp.copyPixelsFromBuffer(plane.buffer)
                val crop = if (bmp.width != w) Bitmap.createBitmap(bmp, 0, 0, w, h) else bmp
                val bos = ByteArrayOutputStream(64 * 1024)
                crop.compress(Bitmap.CompressFormat.JPEG, 60, bos)
                ScreenFeed.publish(bos.toByteArray())
                if (crop !== bmp) crop.recycle()
                bmp.recycle()
            } catch (_: Exception) {
            } finally {
                img.close()
            }
        }, Handler(thread!!.looper))
        return r
    }

    /** The phone was turned: resize the picture so taps still land on the right spot. */
    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        val d = display ?: return
        val (w, h, dpi) = measure()
        if (Pair(w, h) == size) return
        try {
            val old = reader
            d.resize(w, h, dpi)
            d.surface = newReader(w, h).surface
            old?.close()
        } catch (_: Exception) {
        }
    }

    override fun onDestroy() {
        SoundFeed.stop()
        ScreenFeed.stop()
        try { display?.release() } catch (_: Exception) {}
        try { reader?.close() } catch (_: Exception) {}
        try { projection?.stop() } catch (_: Exception) {}
        thread?.quitSafely()
        super.onDestroy()
    }

    @Suppress("DEPRECATION")
    private fun notification(): Notification {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val stop = PendingIntent.getService(
            this, 5, Intent(this, ScreenService::class.java).setAction(ACTION_STOP),
            if (Build.VERSION.SDK_INT >= 23) PendingIntent.FLAG_IMMUTABLE else 0
        )
        val b = if (Build.VERSION.SDK_INT >= 26) {
            nm.createNotificationChannel(NotificationChannel(CHANNEL, "SyncDecK screen share", NotificationManager.IMPORTANCE_LOW))
            Notification.Builder(this, CHANNEL)
        } else {
            Notification.Builder(this)
        }
        b.addAction(android.R.drawable.ic_menu_close_clear_cancel, "Stop sharing", stop)
        return b.setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("Sharing your screen")
            .setContentText("Paired devices on your Wi-Fi can see it. Tap Stop to end.")
            .setOngoing(true)
            .build()
    }

    companion object {
        private const val CHANNEL = "syncdeck_screen"
        private const val NOTIF_ID = 4
        private const val ACTION_STOP = "app.syncdeck.STOP_SCREEN"

        @Suppress("DEPRECATION")
        fun start(ctx: Context, code: Int, data: Intent) {
            val i = Intent(ctx, ScreenService::class.java).putExtra("code", code).putExtra("data", data)
            if (Build.VERSION.SDK_INT >= 26) ctx.startForegroundService(i) else ctx.startService(i)
        }

        fun stop(ctx: Context) {
            ctx.stopService(Intent(ctx, ScreenService::class.java))
        }
    }
}
