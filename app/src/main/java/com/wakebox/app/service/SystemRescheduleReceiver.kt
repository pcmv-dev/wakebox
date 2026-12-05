package com.wakebox.app.service

import android.app.AlarmManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.UserManager
import com.wakebox.app.WakeBoxApplication
import kotlinx.coroutines.launch

class SystemRescheduleReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        if (action !in SUPPORTED_ACTIONS) return

        val app = context.applicationContext as? WakeBoxApplication ?: return
        val pendingResult = goAsync()
        app.appScope.launch {
            try {
                if (action == ACTION_FORCE_SYNC) {
                    app.coordinator.pullAndApplyRemoteCommands()
                    app.coordinator.sendHeartbeat(includeDiscovery = false)
                }
                app.coordinator.syncAlarmsAndPublish()
                val um = context.getSystemService(Context.USER_SERVICE) as UserManager
                if (um.isUserUnlocked) {
                    HeartbeatWorker.schedule(context)
                }
            } finally {
                pendingResult.finish()
            }
        }
    }

    companion object {
        const val ACTION_FORCE_SYNC = "com.wakebox.app.ACTION_FORCE_SYNC"

        private val SUPPORTED_ACTIONS = setOf(
            Intent.ACTION_LOCKED_BOOT_COMPLETED,
            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_MY_PACKAGE_REPLACED,
            Intent.ACTION_TIME_CHANGED,
            Intent.ACTION_TIMEZONE_CHANGED,
            AlarmManager.ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED,
            ACTION_FORCE_SYNC
        )
    }
}
