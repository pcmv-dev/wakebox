package com.wakebox.app.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.wakebox.app.WakeBoxApplication
import kotlinx.coroutines.launch

class TimerActionReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        val timerId = intent.getStringExtra(EXTRA_TIMER_ID) ?: return
        val app = context.applicationContext as? WakeBoxApplication ?: return
        val pendingResult = goAsync()
        app.appScope.launch {
            try {
                when (action) {
                    ACTION_PAUSE -> app.coordinator.pauseTimer(timerId)
                    ACTION_RESUME -> app.coordinator.resumeTimer(timerId)
                    ACTION_CANCEL -> app.coordinator.cancelTimer(timerId)
                    ACTION_ADD_5M -> app.coordinator.addTimerTime(timerId, 5 * 60L)
                }
            } finally {
                pendingResult.finish()
            }
        }
    }

    companion object {
        const val EXTRA_TIMER_ID = "extra_timer_id"
        const val ACTION_PAUSE = "com.wakebox.app.TIMER_PAUSE"
        const val ACTION_RESUME = "com.wakebox.app.TIMER_RESUME"
        const val ACTION_CANCEL = "com.wakebox.app.TIMER_CANCEL"
        const val ACTION_ADD_5M = "com.wakebox.app.TIMER_ADD_5M"
    }
}
