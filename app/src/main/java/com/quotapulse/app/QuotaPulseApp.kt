package com.quotapulse.app

import android.app.Activity
import android.app.Application
import android.os.Bundle
import com.quotapulse.app.data.network.QuotaRepository
import com.quotapulse.app.data.storage.QuotaStore
import com.quotapulse.app.ui.WebLoginActivity
import com.quotapulse.app.worker.QuotaRefreshWorker
import java.lang.ref.WeakReference

class QuotaPulseApp : Application() {

    lateinit var store: QuotaStore
        private set

    lateinit var repository: QuotaRepository
        private set

    @Volatile
    private var foregroundActivityRef: WeakReference<Activity>? = null

    fun currentForegroundActivity(): Activity? {
        val activity = foregroundActivityRef?.get() ?: return null
        return activity.takeIf { !it.isFinishing && !it.isDestroyed }
    }

    override fun onCreate() {
        super.onCreate()
        registerActivityLifecycleCallbacks(object : ActivityLifecycleCallbacks {
            override fun onActivityResumed(activity: Activity) {
                if (activity !is WebLoginActivity) {
                    foregroundActivityRef = WeakReference(activity)
                }
            }

            override fun onActivityPaused(activity: Activity) {
                if (foregroundActivityRef?.get() === activity) {
                    foregroundActivityRef = null
                }
            }

            override fun onActivityDestroyed(activity: Activity) {
                if (foregroundActivityRef?.get() === activity) {
                    foregroundActivityRef = null
                }
            }

            override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit
            override fun onActivityStarted(activity: Activity) = Unit
            override fun onActivityStopped(activity: Activity) = Unit
            override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
        })

        store = QuotaStore(this)
        repository = QuotaRepository(this, store) { currentForegroundActivity() }
        repository.notificationManager.ensureChannels()

        val settings = store.loadSettings()
        com.quotapulse.app.service.ViveCodingService.restorePersistedState(this)
        QuotaRefreshWorker.schedulePeriodic(this, settings.refreshIntervalMinutes)
        com.quotapulse.app.worker.ResetAlarmWorker.scheduleForSnapshot(this, store.loadSnapshot(), settings)
    }
}
