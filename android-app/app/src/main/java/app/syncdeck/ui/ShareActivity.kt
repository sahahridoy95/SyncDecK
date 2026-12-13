package app.syncdeck.ui

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import android.widget.Toast
import app.syncdeck.core.Engine

/** Android's Share menu: "Share > SyncDecK" lets you pick one of your devices and sends the files there. */
class ShareActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val kit = Kit.of(this)
        val engine = Engine.get(this)
        val uris = ArrayList<Uri>()
        @Suppress("DEPRECATION")
        when (intent.action) {
            Intent.ACTION_SEND -> (intent.getParcelableExtra<Uri>(Intent.EXTRA_STREAM))?.let { uris.add(it) }
            Intent.ACTION_SEND_MULTIPLE -> intent.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM)?.let { uris.addAll(it) }
        }
        val (scroll, col) = kit.page("Send to", if (uris.isEmpty()) "Nothing to send" else "${uris.size} file(s)")
        val devices = engine.discovery.online().filter { engine.config.isPaired(it.id) }
        if (devices.isEmpty() || uris.isEmpty()) {
            col.addView(kit.text(if (uris.isEmpty()) "Share a file, photo or video from another app." else "No paired device is on this Wi-Fi right now.", 14f, Theme.MUTED), kit.lp(top = 14))
        }
        for (d in devices) {
            col.addView(kit.button(d.name, true) {
                var sent = 0
                for (u in uris) {
                    var name = "file"
                    var size = -1L
                    try {
                        contentResolver.query(u, null, null, null, null)?.use { c ->
                            if (c.moveToFirst()) {
                                val ni = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                                val si = c.getColumnIndex(OpenableColumns.SIZE)
                                if (ni >= 0) name = c.getString(ni) ?: name
                                if (si >= 0 && !c.isNull(si)) size = c.getLong(si)
                            }
                        }
                        if (size < 0) size = contentResolver.openAssetFileDescriptor(u, "r")?.use { it.length } ?: -1L
                        val input = contentResolver.openInputStream(u)
                        if (size >= 0 && input != null) { engine.send(d, name, size, input); sent++ }
                    } catch (_: Exception) {
                    }
                }
                Toast.makeText(this, if (sent > 0) "Sending $sent file(s)" else "Could not read the file", Toast.LENGTH_LONG).show()
                finish()
            }, kit.lp(top = 10))
        }
        col.addView(kit.button("Cancel") { finish() }, kit.lp(top = 14))
        setContentView(scroll)
    }
}
