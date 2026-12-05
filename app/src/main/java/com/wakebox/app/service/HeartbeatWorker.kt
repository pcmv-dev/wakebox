package com.wakebox.app.service

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.wakebox.app.WakeBoxApplication
import java.util.concurrent.TimeUnit

class HeartbeatWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val app = applicationContext as? WakeBoxApplication ?: return Result.failure()
        app.coordinator.sendHeartbeat(includeDiscovery = true)
        app.coordinator.syncAlarmsAndPublish()
        return Result.success()
    }

    companion object {
        private const val UNIQUE_WORK_NAME = "wakebox_periodic_heartbeat"
        private const val HEARTBEAT_INTERVAL_HOURS = 2L

        fun schedule(context: Context) {
            val request = PeriodicWorkRequestBuilder<HeartbeatWorker>(
                HEARTBEAT_INTERVAL_HOURS,
                TimeUnit.HOURS
            ).build()

            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                UNIQUE_WORK_NAME,
                ExistingPeriodicWorkPolicy.KEEP,
                request
            )
        }
    }
}
