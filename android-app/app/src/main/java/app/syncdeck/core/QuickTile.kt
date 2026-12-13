package app.syncdeck.core

import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import androidx.annotation.RequiresApi

/** A switch in Android's quick settings panel that turns SyncDecK on or off (Android 7+). */
@RequiresApi(Build.VERSION_CODES.N)
class QuickTile : TileService() {
    override fun onStartListening() { paint() }

    override fun onClick() {
        val cfg = Engine.get(this).config
        cfg.paused = cfg.active()
        if (cfg.paused) stopService(android.content.Intent(this, SyncService::class.java)) else SyncService.start(this)
        paint()
    }

    private fun paint() {
        val t = qsTile ?: return
        t.state = if (Engine.get(this).config.active()) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        t.label = "SyncDecK"
        t.updateTile()
    }
}
