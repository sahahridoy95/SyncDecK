package app.syncdeck.ui

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.media.projection.MediaProjectionManager
import android.os.Bundle
import android.widget.Toast
import app.syncdeck.core.ScreenService

/** Asks Android for permission to capture the screen, then starts the sharing service. */
class ScreenShareActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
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
        }
        finish()
    }
}
