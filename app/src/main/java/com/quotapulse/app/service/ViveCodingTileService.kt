package com.quotapulse.app.service

import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService

/**
 * Android Quick Settings Tile ("Vive 코딩"):
 * Tap to toggle 2-hour 1-minute live quota refresh mode with ongoing notification.
 */
class ViveCodingTileService : TileService() {

    override fun onStartListening() {
        super.onStartListening()
        syncTileUi()
    }

    override fun onTileAdded() {
        super.onTileAdded()
        syncTileUi()
    }

    override fun onClick() {
        super.onClick()
        ViveCodingService.toggle(this)
        syncTileUi()
    }

    private fun syncTileUi() {
        val tile = qsTile ?: return
        val endAt = ViveCodingService.endsAtEpochMs.value
        val now = System.currentTimeMillis()
        val active = endAt > now

        tile.label = getString(com.quotapulse.app.R.string.tile_title)
        tile.state = if (active) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            tile.subtitle = if (active) {
                getString(com.quotapulse.app.R.string.tile_on_sub, com.quotapulse.app.data.model.TimeFormatter.formatViveClock(endAt - now))
            } else {
                getString(com.quotapulse.app.R.string.tile_off_sub)
            }
        }
        tile.updateTile()
    }
}
