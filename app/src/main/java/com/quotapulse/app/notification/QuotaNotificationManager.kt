package com.quotapulse.app.notification

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.quotapulse.app.MainActivity
import com.quotapulse.app.R
import com.quotapulse.app.data.model.AppSettings
import com.quotapulse.app.data.model.ProviderId
import com.quotapulse.app.data.model.QuotaSnapshot
import com.quotapulse.app.data.model.TimeFormatter
import com.quotapulse.app.data.model.WindowKind
import com.quotapulse.app.data.storage.QuotaStore
import kotlin.math.roundToInt

class QuotaNotificationManager(
    private val context: Context,
    private val store: QuotaStore
) {

    fun ensureChannels() {
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        // v1.6: one alert channel replaces the old reset / threshold pair.
        manager.deleteNotificationChannel(LEGACY_CHANNEL_RESET)
        manager.deleteNotificationChannel(LEGACY_CHANNEL_THRESHOLD)
        val alertChannel = NotificationChannel(
            CHANNEL_ALERT,
            context.getString(R.string.notif_channel_alert_name),
            NotificationManager.IMPORTANCE_DEFAULT
        ).apply {
            description = context.getString(R.string.notif_channel_alert_desc)
        }
        manager.createNotificationChannel(alertChannel)
    }

    fun hasNotificationPermission(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
    }

    fun evaluateAndNotify(snapshot: QuotaSnapshot, settings: AppSettings) {
        val prevStates = store.loadAlertStates()
        val result = AlertEvaluator.evaluate(snapshot, prevStates, settings)
        store.saveAlertStates(result.updatedStates)

        if (!hasNotificationPermission()) return
        ensureChannels()

        result.events.forEach { event ->
            postEventNotification(event)
        }
    }

    fun sendTestNotification(): Boolean {
        if (!hasNotificationPermission()) return false
        ensureChannels()
        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pi = PendingIntent.getActivity(
            context,
            999,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notification = NotificationCompat.Builder(context, CHANNEL_ALERT)
            .setSmallIcon(R.drawable.ic_notif_quota)
            .setContentTitle(context.getString(R.string.notif_reset_title))
            .setContentText(context.getString(R.string.notif_reset_body, "GPT", context.getString(R.string.unit_5h)))
            .setContentIntent(pi)
            .setAutoCancel(true)
            .build()
        NotificationManagerCompat.from(context).notify(99901, notification)
        return true
    }

    private fun postEventNotification(event: QuotaAlertEvent) {
        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pi = PendingIntent.getActivity(
            context,
            event.key.hashCode(),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val service = serviceName(event)
        val window = if (event.kind == WindowKind.WEEKLY) "WK" else context.getString(R.string.unit_5h)
        val channelId = CHANNEL_ALERT
        val title: String
        val body: String
        when (event.type) {
            AlertType.RESET_COMPLETED -> {
                title = context.getString(R.string.notif_reset_title)
                body = context.getString(R.string.notif_reset_body, service, window)
            }
            AlertType.THRESHOLD_REACHED -> {
                val rem = (100.0 - event.usedPercent).coerceIn(0.0, 100.0).roundToInt()
                title = context.getString(R.string.notif_low_title)
                body = context.getString(
                    R.string.notif_low_body, service, window, rem,
                    TimeFormatter.formatResetShort(event.resetsAtEpochMs)
                ).trimEnd(' ', '/')
            }
        }

        val notification = NotificationCompat.Builder(context, channelId)
            .setSmallIcon(R.drawable.ic_notif_quota)
            .setContentTitle(title)
            .setContentText(body)
            .setContentIntent(pi)
            .setAutoCancel(true)
            .build()

        NotificationManagerCompat.from(context).notify(event.key.hashCode(), notification)
    }

    private fun serviceName(event: QuotaAlertEvent): String = when (event.provider) {
        ProviderId.CODEX -> "GPT"
        ProviderId.CLAUDE -> "CLAUDE"
        ProviderId.ANTIGRAVITY -> when {
            event.group.equals("Gemini", ignoreCase = true) -> "AGY GEMINI"
            event.group != null -> "AGY C/GPT"
            else -> "AGY"
        }
    }

    companion object {
        const val CHANNEL_ALERT = "quotapulse_alerts"
        private const val LEGACY_CHANNEL_RESET = "quotapulse_reset_alerts"
        private const val LEGACY_CHANNEL_THRESHOLD = "quotapulse_threshold_alerts"
    }
}
