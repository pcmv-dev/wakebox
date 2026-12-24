package com.wakebox.app.service

import android.app.KeyguardManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import com.wakebox.app.R
import com.wakebox.app.WakeBoxApplication
import com.wakebox.app.model.ActiveRingingSession
import com.wakebox.app.ui.RingingActivity
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

class AlarmForegroundService : Service() {

    private var sessionObserverJob: Job? = null
    private var uiGuardJob: Job? = null
    private var hasSeenActiveSession = false
    private var fullscreenUiVisible = false
    private var currentlyHeadsUp = false

    override fun onCreate() {
        super.onCreate()
        ensureChannels()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val app = application as WakeBoxApplication
        when (intent?.action) {
            ACTION_SNOOZE -> {
                app.appScope.launch { app.coordinator.snooze() }
                return START_NOT_STICKY
            }

            ACTION_DISMISS -> {
                app.appScope.launch { app.coordinator.dismiss("notification_action") }
                return START_NOT_STICKY
            }

            ACTION_UI_VISIBILITY -> {
                val visible = intent.getBooleanExtra(EXTRA_UI_VISIBLE, false)
                fullscreenUiVisible = visible
                val session = app.coordinator.activeSession.value ?: return START_NOT_STICKY
                val title = session.alarmLabel
                val body = session.handshakeNote ?: session.ringState.wireName
                val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                if (visible) {
                    uiGuardJob?.cancel()
                    startAsForeground(useHeadsUp = false, title = title, body = body)
                    nm.cancel(HEADS_UP_NOTIF_ID)
                } else {
                    startAsForeground(useHeadsUp = true, title = title, body = body)
                    nm.cancel(QUIET_NOTIF_ID)
                }
                return START_NOT_STICKY
            }

            ACTION_START_ALARM -> {
                val alarmId = intent.getStringExtra(AlarmReceiver.EXTRA_ALARM_ID) ?: return START_NOT_STICKY
                val isSnooze = intent.getBooleanExtra(AlarmReceiver.EXTRA_IS_SNOOZE, false)
                val scheduledAtMillis = intent.getLongExtra(
                    AlarmReceiver.EXTRA_SCHEDULED_AT_MILLIS,
                    System.currentTimeMillis()
                )
                val label = if (alarmId == com.wakebox.app.engine.AlarmCoordinator.TEST_RING_ID) {
                    "Test Ring"
                } else {
                    app.coordinator.alarms.value.firstOrNull { it.id == alarmId }?.label
                        ?: app.coordinator.timers.value.firstOrNull { it.id == alarmId }?.label
                        ?: "Alarm"
                }
                val km = getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager
                val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
                val lockedOrScreenOff = km.isKeyguardLocked || !pm.isInteractive

                fullscreenUiVisible = false
                startAsForeground(useHeadsUp = lockedOrScreenOff, title = label, body = "Waking up...")
                launchRingingUi()
                if (!lockedOrScreenOff) {
                    uiGuardJob?.cancel()
                    uiGuardJob = app.appScope.launch {
                        delay(1_500L)
                        val active = app.coordinator.activeSession.value
                        if (!fullscreenUiVisible && active != null) {
                            startAsForeground(
                                useHeadsUp = true,
                                title = active.alarmLabel,
                                body = active.handshakeNote ?: active.ringState.wireName
                            )
                        }
                    }
                }
                observeActiveSession(app)
                app.appScope.launch {
                    app.coordinator.onAlarmFired(alarmId, isSnooze, scheduledAtMillis)
                }
            }
        }
        return START_NOT_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        uiGuardJob?.cancel()
        sessionObserverJob?.cancel()
        WakeLockHolder.release()
        super.onDestroy()
    }

    private fun observeActiveSession(app: WakeBoxApplication) {
        if (sessionObserverJob != null) return
        sessionObserverJob = app.appScope.launch {
            app.coordinator.activeSession.collectLatest { session: ActiveRingingSession? ->
                val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                if (session != null) {
                    hasSeenActiveSession = true
                    val notifId = if (currentlyHeadsUp) HEADS_UP_NOTIF_ID else QUIET_NOTIF_ID
                    nm.notify(
                        notifId,
                        buildNotification(
                            useHeadsUp = currentlyHeadsUp,
                            title = session.alarmLabel,
                            body = session.handshakeNote ?: session.ringState.wireName
                        )
                    )
                    // The wake lock times out after 10 min; renew it so a later escalation runs on
                    // time. Bounded, so an alarm nobody answers cannot hold the CPU all day.
                    repeat(WAKE_LOCK_RENEWALS) {
                        delay(WAKE_LOCK_RENEW_MS)
                        WakeLockHolder.acquire(app)
                    }
                } else if (hasSeenActiveSession) {
                    uiGuardJob?.cancel()
                    nm.cancel(QUIET_NOTIF_ID)
                    nm.cancel(HEADS_UP_NOTIF_ID)
                    stopForeground(STOP_FOREGROUND_REMOVE)
                    WakeLockHolder.release()
                    stopSelf()
                }
            }
        }
    }

    private fun startAsForeground(useHeadsUp: Boolean, title: String, body: String) {
        currentlyHeadsUp = useHeadsUp
        val notifId = if (useHeadsUp) HEADS_UP_NOTIF_ID else QUIET_NOTIF_ID
        val notification = buildNotification(useHeadsUp, title, body)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ServiceCompat.startForeground(
                this,
                notifId,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
            )
        } else {
            startForeground(notifId, notification)
        }
    }

    private fun launchRingingUi() {
        val uiIntent = Intent(this, RingingActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                Intent.FLAG_ACTIVITY_NO_USER_ACTION or
                Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        runCatching { startActivity(uiIntent) }
    }

    private fun buildNotification(useHeadsUp: Boolean, title: String, body: String): Notification {
        val fullScreenIntent = Intent(this, RingingActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        val fullScreenPi = PendingIntent.getActivity(
            this,
            1001,
            fullScreenIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val snoozePi = PendingIntent.getService(
            this,
            1002,
            Intent(this, AlarmForegroundService::class.java).apply { action = ACTION_SNOOZE },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val dismissPi = PendingIntent.getService(
            this,
            1003,
            Intent(this, AlarmForegroundService::class.java).apply { action = ACTION_DISMISS },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val channelId = if (useHeadsUp) CHANNEL_ID_HEADS_UP else CHANNEL_ID_QUIET
        val builder = NotificationCompat.Builder(this, channelId)
            .setSmallIcon(R.drawable.ic_alarm_notif)
            .setContentTitle("WakeBox: $title")
            .setContentText(body)
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setOngoing(true)
            .setAutoCancel(false)
            .setContentIntent(fullScreenPi)
            .addAction(0, "Return", fullScreenPi)
            .addAction(0, "Snooze", snoozePi)
            .addAction(0, "Dismiss", dismissPi)

        if (useHeadsUp) {
            builder
                .setPriority(NotificationCompat.PRIORITY_MAX)
                .setFullScreenIntent(fullScreenPi, true)
        } else {
            builder
                .setPriority(NotificationCompat.PRIORITY_LOW)
                .setSilent(true)
        }
        return builder.build()
    }

    private fun ensureChannels() {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (nm.getNotificationChannel(CHANNEL_ID_HEADS_UP) == null) {
            val headsUpChannel = NotificationChannel(
                CHANNEL_ID_HEADS_UP,
                "WakeBox Alarm Alert",
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = "Shown when WakeBox alarm is ringing outside the fullscreen screen"
                setBypassDnd(true)
                lockscreenVisibility = Notification.VISIBILITY_PUBLIC
                setSound(null, null)
                enableVibration(false)
            }
            nm.createNotificationChannel(headsUpChannel)
        }

        if (nm.getNotificationChannel(CHANNEL_ID_QUIET) == null) {
            val quietChannel = NotificationChannel(
                CHANNEL_ID_QUIET,
                "WakeBox Active Service",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Background foreground service while fullscreen alarm UI is visible"
                setSound(null, null)
                enableVibration(false)
            }
            nm.createNotificationChannel(quietChannel)
        }
    }

    companion object {
        const val ACTION_START_ALARM = "com.wakebox.app.service.START_ALARM"
        const val ACTION_SNOOZE = "com.wakebox.app.service.SNOOZE"
        const val ACTION_DISMISS = "com.wakebox.app.service.DISMISS"
        const val ACTION_UI_VISIBILITY = "com.wakebox.app.service.UI_VISIBILITY"
        const val EXTRA_UI_VISIBLE = "extra_ui_visible"

        private const val CHANNEL_ID_HEADS_UP = "wakebox_alarm_ringing"
        private const val CHANNEL_ID_QUIET = "wakebox_alarm_active_quiet"
        private const val WAKE_LOCK_RENEW_MS = 5 * 60_000L
        private const val WAKE_LOCK_RENEWALS = 11
        private const val QUIET_NOTIF_ID = 4201
        private const val HEADS_UP_NOTIF_ID = 4202

        fun setFullscreenUiVisible(context: Context, visible: Boolean) {
            val intent = Intent(context, AlarmForegroundService::class.java).apply {
                action = ACTION_UI_VISIBILITY
                putExtra(EXTRA_UI_VISIBLE, visible)
            }
            runCatching { context.startService(intent) }
        }
    }
}
