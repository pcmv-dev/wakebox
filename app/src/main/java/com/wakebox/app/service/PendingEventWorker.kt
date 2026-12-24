package com.wakebox.app.service

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.wakebox.app.WakeBoxApplication
import com.wakebox.app.data.QueuedEventJson
import com.wakebox.app.engine.EventOutbox
import com.wakebox.app.model.AlarmEventPayload
import java.util.concurrent.TimeUnit

class PendingEventWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val app = applicationContext as? WakeBoxApplication ?: return Result.failure()
        val event = runCatching { QueuedEventJson.decode(inputData.getString(KEY_EVENT).orEmpty()) }
            .getOrNull() ?: return Result.failure()
        val done = app.coordinator.deliverQueuedEvent(event, inputData.getLong(KEY_QUEUED_AT, 0L))
        return if (done) Result.success() else Result.retry()
    }

    companion object {
        const val UNIQUE_WORK_NAME = "wakebox_pending_event"
        const val KEY_EVENT = "event"
        const val KEY_QUEUED_AT = "queued_at"
    }
}

class WorkManagerEventOutbox(private val context: Context) : EventOutbox {

    override fun schedule(event: AlarmEventPayload, queuedAtMillis: Long, delayMillis: Long) {
        val request = OneTimeWorkRequestBuilder<PendingEventWorker>()
            .setInputData(
                workDataOf(
                    PendingEventWorker.KEY_EVENT to QueuedEventJson.encode(event),
                    PendingEventWorker.KEY_QUEUED_AT to queuedAtMillis
                )
            )
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .setInitialDelay(delayMillis, TimeUnit.MILLISECONDS)
            .setBackoffCriteria(BackoffPolicy.LINEAR, 10L, TimeUnit.SECONDS)
            .addTag(event.eventId)
            .build()
        WorkManager.getInstance(context)
            .enqueueUniqueWork(PendingEventWorker.UNIQUE_WORK_NAME, ExistingWorkPolicy.REPLACE, request)
    }

    override fun cancel(eventId: String) {
        WorkManager.getInstance(context).cancelAllWorkByTag(eventId)
    }

    override fun cancelAll() {
        WorkManager.getInstance(context).cancelUniqueWork(PendingEventWorker.UNIQUE_WORK_NAME)
    }
}
