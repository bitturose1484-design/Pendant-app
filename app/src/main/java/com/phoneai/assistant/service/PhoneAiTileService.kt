package com.phoneai.assistant.service

import android.content.Intent
import android.service.notification.Tile
import android.service.notification.TileService
import com.phoneai.assistant.MainActivity

class PhoneAiTileService : TileService() {

    override fun onStartListening() {
        super.onStartListening()
        qsTile?.apply {
            state = Tile.STATE_ACTIVE
            label = "Phone AI"
            updateTile()
        }
    }

    override fun onClick() {
        super.onClick()
        val intent = Intent(this, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            putExtra(MainActivity.EXTRA_START_VOICE, true)
        }
        @Suppress("DEPRECATION")
        startActivityAndCollapse(intent)
    }
}
