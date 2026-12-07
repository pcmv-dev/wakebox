package com.wakebox.app.service

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.wakebox.app.WakeBoxApplication
import java.util.concurrent.TimeUnit

/**
 * Lightweight 15-minute background poll for retained `wakebox/<device_id>/cmd` commands
 * so edits made in Home Assistant reach the phone promptly without keeping an idle TCP socket.
 */
class CommandSyncWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val app = applicationContext as? WakeBoxApplication ?: return Result.failure()
        app.coordinator.pullAndApplyRemoteCommands()
        return Result.success()
    }

    companion object {
        private const val UNIQUE_WORK_NAME = "wakebox_periodic_command_sync"
        private const val POLL_INTERVAL_MINUTES = 15L

        fun schedule(context: Context) {
            val constraints = Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .build()

            val request = PeriodicWorkRequestBuilder<CommandSyncWorker>(
                POLL_INTERVAL_MINUTES,
                TimeUnit.MINUTES
            ).setConstraints(constraints).build()

            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                UNIQUE_WORK_NAME,
                ExistingPeriodicWorkPolicy.KEEP,
                request
            )
        }
    }
}
