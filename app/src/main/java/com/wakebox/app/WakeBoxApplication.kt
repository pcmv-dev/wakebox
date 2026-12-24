package com.wakebox.app

import android.app.Application
import android.content.Context
import android.os.UserManager
import android.util.Log
import com.wakebox.app.bridge.HaBridge
import com.wakebox.app.bridge.MqttHaBridge
import com.wakebox.app.data.WakeBoxStore
import com.wakebox.app.engine.AlarmCoordinator
import com.wakebox.app.engine.AndroidAlarmAudioController
import com.wakebox.app.engine.AndroidAlarmScheduler
import com.wakebox.app.engine.AndroidPermissionHealthChecker
import com.wakebox.app.engine.AndroidRingtoneMediaServer
import com.wakebox.app.service.AndroidTimerNotifier
import com.wakebox.app.service.CommandSyncWorker
import com.wakebox.app.service.HeartbeatWorker
import com.wakebox.app.service.WorkManagerEventOutbox
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

class WakeBoxApplication : Application() {

    // Without a handler, one failed background task would take down the process and a ringing alarm with it.
    val appScope: CoroutineScope = CoroutineScope(
        SupervisorJob() + Dispatchers.Default +
            CoroutineExceptionHandler { _, t -> Log.e("WakeBox", "Background task failed", t) }
    )

    lateinit var store: WakeBoxStore
        private set

    lateinit var scheduler: AndroidAlarmScheduler
        private set

    lateinit var audioController: AndroidAlarmAudioController
        private set

    lateinit var healthChecker: AndroidPermissionHealthChecker
        private set

    lateinit var haBridge: HaBridge
        private set

    lateinit var mediaServer: AndroidRingtoneMediaServer
        private set

    lateinit var coordinator: AlarmCoordinator
        private set

    override fun onCreate() {
        super.onCreate()
        store = WakeBoxStore(this)
        scheduler = AndroidAlarmScheduler(this)
        audioController = AndroidAlarmAudioController(this)
        healthChecker = AndroidPermissionHealthChecker(this)
        haBridge = MqttHaBridge()
        mediaServer = AndroidRingtoneMediaServer(this)
        val timerNotifier = AndroidTimerNotifier(this)
        coordinator = AlarmCoordinator(
            repository = store,
            scheduler = scheduler,
            audioController = audioController,
            haBridge = haBridge,
            healthChecker = healthChecker,
            scope = appScope,
            mediaServer = mediaServer,
            timerNotifier = timerNotifier,
            outbox = WorkManagerEventOutbox(this)
        )
        timerNotifier.sync(store.timers.value)

        // WorkManager uses Credential Encrypted Storage; only schedule once user is unlocked.
        val userManager = getSystemService(Context.USER_SERVICE) as UserManager
        if (userManager.isUserUnlocked) {
            runCatching { HeartbeatWorker.schedule(this) }
            runCatching { CommandSyncWorker.schedule(this) }
        }
    }
}
