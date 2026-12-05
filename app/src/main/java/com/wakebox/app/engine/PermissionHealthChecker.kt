package com.wakebox.app.engine

import android.app.AlarmManager
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.BatteryManager
import android.os.Build
import android.os.PowerManager
import androidx.core.app.NotificationManagerCompat
import com.wakebox.app.BuildConfig
import com.wakebox.app.model.HealthSnapshot
import com.wakebox.app.model.NetworkType
import com.wakebox.app.model.PermissionSnapshot
import java.time.ZonedDateTime

interface PermissionHealthChecker {
    fun permissions(): PermissionSnapshot
    fun networkType(): NetworkType
    fun snapshot(scheduledCount: Int, nextAlarm: ZonedDateTime?, now: ZonedDateTime): HealthSnapshot
}

class AndroidPermissionHealthChecker(private val context: Context) : PermissionHealthChecker {

    private val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
    private val notificationManager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
    private val powerManager = context.getSystemService(Context.POWER_SERVICE) as PowerManager
    private val connectivityManager = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager

    override fun permissions(): PermissionSnapshot {
        val exactAlarm = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            alarmManager.canScheduleExactAlarms()
        } else {
            true
        }

        val fullScreenIntent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            notificationManager.canUseFullScreenIntent()
        } else {
            true
        }

        val notifications = NotificationManagerCompat.from(context).areNotificationsEnabled()
        val batteryOptExempt = powerManager.isIgnoringBatteryOptimizations(context.packageName)

        return PermissionSnapshot(
            exactAlarm = exactAlarm,
            fullScreenIntent = fullScreenIntent,
            notifications = notifications,
            batteryOptExempt = batteryOptExempt
        )
    }

    override fun networkType(): NetworkType {
        val active = connectivityManager.activeNetwork ?: return NetworkType.NONE
        val caps = connectivityManager.getNetworkCapabilities(active) ?: return NetworkType.NONE
        return when {
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> NetworkType.WIFI
            caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN) -> NetworkType.VPN
            caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> NetworkType.CELLULAR
            else -> NetworkType.NONE
        }
    }

    override fun snapshot(
        scheduledCount: Int,
        nextAlarm: ZonedDateTime?,
        now: ZonedDateTime
    ): HealthSnapshot {
        val batteryIntent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = batteryIntent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = batteryIntent?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
        val batteryPct = if (level >= 0 && scale > 0) ((level * 100f) / scale).toInt().coerceIn(0, 100) else 100
        val status = batteryIntent?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
        val isCharging = status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL

        return HealthSnapshot(
            timestamp = now,
            appVersion = BuildConfig.VERSION_NAME,
            batteryPct = batteryPct,
            isCharging = isCharging,
            networkType = networkType(),
            permissions = permissions(),
            scheduledCount = scheduledCount,
            nextAlarm = nextAlarm
        )
    }
}
