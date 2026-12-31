package app.syncdeck.ui

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.media.projection.MediaProjectionManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import app.syncdeck.BuildConfig
import app.syncdeck.core.Engine
import app.syncdeck.core.Inject
import app.syncdeck.core.ScreenFeed
import org.json.JSONObject
import app.syncdeck.core.ScreenService

/** Asks Android for permission to capture the screen, then starts the sharing service. */
class ScreenShareActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (ScreenFeed.running) { showThere(); finish(); return }
        // Android asks to "record audio" before it lets an app pass on the sound of videos and music
        if (Build.VERSION.SDK_INT >= 29 && checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(android.Manifest.permission.RECORD_AUDIO), 78)
        } else {
            askCapture()
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        askCapture() // with or without sound
    }

    private fun askCapture() {
        try {
            val m = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
            @Suppress("DEPRECATION")
            startActivityForResult(m.createScreenCaptureIntent(), 77)
        } catch (e: Exception) {
            Toast.makeText(this, "Screen sharing is not available on this device", Toast.LENGTH_LONG).show()
            finish()
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == 77 && resultCode == RESULT_OK && data != null) {
            ScreenService.start(this, resultCode, data)
            Toast.makeText(this, "Sharing your screen with paired devices", Toast.LENGTH_LONG).show()
            showThere()
            if (!BuildConfig.TV && Inject.impl == null)
                Toast.makeText(this, "To let them control this phone, turn on SyncDecK Remote in Settings, Accessibility", Toast.LENGTH_LONG).show()
        }
        finish()
    }

    /** Asks the chosen device to open a view of this screen. */
    private fun showThere() {
        val id = intent.getStringExtra("showOn") ?: return
        val app = applicationContext
        val engine = Engine.get(app)
        Thread {
            var waited = 0
            while (!ScreenFeed.running && waited++ < 50) Thread.sleep(100)
            val d = engine.discovery.find(id) ?: return@Thread
            val err = try {
                val r = engine.ctl(d, JSONObject().put("a", "view"))
                if (r.optBoolean("ok", true)) null else r.optString("error", "That device could not open the view")
            } catch (_: Exception) {
                "No answer from that device"
            }
            if (err != null) Handler(Looper.getMainLooper()).post { Toast.makeText(app, err, Toast.LENGTH_LONG).show() }
        }.start()
    }
}
