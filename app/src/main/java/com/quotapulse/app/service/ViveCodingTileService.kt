package com.quotapulse.app.service

import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import com.quotapulse.app.QuotaPulseApp
import kotlin.math.max

/**
 * Android Quick Settings Tile ("Vibe 코딩"):
 * Tap to toggle live quota refresh mode with ongoing notification.
 */
class ViveCodingTileService : TileService() {

    override fun onStartListening() {
        super.onStartListening()
        ViveCodingService.restorePersistedState(this)
        syncTileUi()
    }

    override fun onTileAdded() {
        super.onTileAdded()
        ViveCodingService.restorePersistedState(this)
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

        tile.label = "Vibe 코딩"
        tile.state = if (active) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            tile.subtitle = if (active) {
                val remMin = max(1L, (endAt - now + 59_999L) / 60_000L)
                "${ViveCodingService.formatRemainingMinutes(remMin)} 남음"
            } else {
                val settings = (application as? QuotaPulseApp)?.store?.loadSettings()
                val durLabel = ViveCodingService.formatRemainingMinutes((settings?.vibeDurationMinutes ?: 120).toLong())
                val interval = settings?.vibeIntervalMinutes ?: 1
                "$durLabel · ${interval}분 갱신"
            }
        }
        tile.updateTile()
    }
}
