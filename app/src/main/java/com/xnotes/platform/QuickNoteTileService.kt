package com.xnotes.platform

import android.app.PendingIntent
import android.content.Intent
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import com.xnotes.EditorActivity
import com.xnotes.ui.IncomingNoteIntent

/**
 * Quick Settings tile that opens a fresh pen-ready note with one tap (including over the lock
 * screen, where [EditorActivity] keeps existing notes locked behind the keyguard).
 */
class QuickNoteTileService : TileService() {

    override fun onStartListening() {
        super.onStartListening()
        qsTile?.let { tile ->
            tile.state = Tile.STATE_INACTIVE
            tile.updateTile()
        }
    }

    override fun onClick() {
        super.onClick()
        val intent = Intent(this, EditorActivity::class.java).apply {
            action = IncomingNoteIntent.ACTION_CREATE_NOTE
            putExtra(IncomingNoteIntent.EXTRA_USE_STYLUS_MODE, true)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                val pending = PendingIntent.getActivity(
                    this,
                    REQUEST_CODE,
                    intent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                )
                startActivityAndCollapse(pending)
            } else {
                @Suppress("DEPRECATION")
                startActivityAndCollapse(intent)
            }
        }
    }

    private companion object {
        const val REQUEST_CODE = 0x4E51
    }
}
