package app.syncdeck.ui

import android.app.Activity
import android.graphics.BitmapFactory
import android.os.Bundle
import android.view.Gravity
import android.widget.FrameLayout
import android.widget.ImageView
import java.net.HttpURLConnection
import java.net.URL

/** Opens a photo from another device directly, without saving it. Tap to close. */
class ImageActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val kit = Kit.of(this)
        val root = FrameLayout(this).apply { setBackgroundColor(0xFF000000.toInt()) }
        val img = ImageView(this).apply { scaleType = ImageView.ScaleType.FIT_CENTER; isFocusable = true }
        val note = kit.text("Loading...", 15f, Theme.MUTED)
        root.addView(img, FrameLayout.LayoutParams(-1, -1))
        root.addView(note, FrameLayout.LayoutParams(-2, -2, Gravity.CENTER))
        setContentView(root)
        img.setOnClickListener { finish() }
        val url = intent.getStringExtra("url") ?: return finish()
        val pid = intent.getStringExtra("pid") ?: ""
        val tok = intent.getStringExtra("tok") ?: ""
        Thread {
            try {
                val c = URL(url).openConnection() as HttpURLConnection
                c.setRequestProperty("X-Peer-Id", pid)
                c.setRequestProperty("X-Token", tok)
                c.connectTimeout = 5000
                c.readTimeout = 30000
                val bytes = c.inputStream.use { it.readBytes() }
                c.disconnect()
                val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, o)
                var s = 1
                while (o.outWidth / s > 2400 || o.outHeight / s > 2400) s *= 2
                val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = s })
                runOnUiThread {
                    if (bmp != null) { img.setImageBitmap(bmp); note.visibility = android.view.View.GONE } else note.text = "Cannot open this photo"
                }
            } catch (e: Exception) {
                runOnUiThread { note.text = "Cannot open this photo" }
            } catch (e: OutOfMemoryError) {
                runOnUiThread { note.text = "Photo is too large for this device" }
            }
        }.start()
    }
}
