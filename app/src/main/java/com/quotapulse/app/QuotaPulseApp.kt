package com.quotapulse.app

import android.app.Application
import com.quotapulse.app.data.network.QuotaRepository
import com.quotapulse.app.data.storage.QuotaStore
import com.quotapulse.app.worker.QuotaRefreshWorker

class QuotaPulseApp : Application() {

    lateinit var store: QuotaStore
        private set

    lateinit var repository: QuotaRepository
        private set

    override fun onCreate() {
        super.onCreate()
        store = QuotaStore(this)
        repository = QuotaRepository(this, store)
        repository.notificationManager.ensureChannels()

        val settings = store.loadSettings()
        com.quotapulse.app.service.ViveCodingService.restorePersistedState(this)
        QuotaRefreshWorker.schedulePeriodic(this, settings.refreshIntervalMinutes)
        com.quotapulse.app.worker.ResetAlarmWorker.scheduleForSnapshot(this, store.loadSnapshot(), settings)
    }
}
