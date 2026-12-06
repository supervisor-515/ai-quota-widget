package com.quotapulse.app.ui.standby

import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.quotapulse.app.QuotaPulseApp
import com.quotapulse.app.service.ViveCodingService
import com.quotapulse.app.ui.theme.QuotaPulseTheme

/**
 * Landscape "StandBy" style full-screen view: three large quota panels (GPT · Claude · Gemini)
 * side by side, meant for a phone lying sideways on a stand while vibe-coding.
 * Keeps the screen on, hides system bars, and can show over the lock screen.
 */
class ViveStandbyActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true)
        } else {
            @Suppress("DEPRECATION")
            window.addFlags(WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED)
        }
        enterImmersive()

        val app = application as QuotaPulseApp

        setContent {
            QuotaPulseTheme {
                val snapshot by app.store.snapshotFlow.collectAsState()
                val settings by app.store.settingsFlow.collectAsState()
                val viveEndsAt by ViveCodingService.endsAtEpochMs.collectAsState()
                val history by app.store.historyFlow.collectAsState()
                val refreshStatus by app.repository.refreshStatus.collectAsState()

                StandbyScreen(
                    snapshot = snapshot,
                    settings = settings,
                    history = history,
                    refreshStatus = refreshStatus,
                    viveEndsAtMs = viveEndsAt,
                    onRefresh = { refreshNow() },
                    onStartVive = { ViveCodingService.start(this) },
                    onStopVive = { ViveCodingService.stop(this) },
                    onClose = { finish() }
                )
            }
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) enterImmersive()
    }

    private fun enterImmersive() {
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowInsetsControllerCompat(window, window.decorView).apply {
            hide(WindowInsetsCompat.Type.systemBars())
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
    }

    private fun refreshNow() {
        if (ViveCodingService.isRunningNow()) {
            // Reuse the service's refresh path so the ongoing notification stays in sync.
            startService(
                Intent(this, ViveCodingService::class.java).setAction(ViveCodingService.ACTION_REFRESH_NOW)
            )
        } else {
            com.quotapulse.app.worker.QuotaRefreshWorker.triggerImmediateRefresh(this)
        }
    }

    companion object {
        fun createIntent(context: Context): Intent =
            Intent(context, ViveStandbyActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            }
    }
}
