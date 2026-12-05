package com.wakebox.app.service

import android.content.Context
import android.os.PowerManager

object WakeLockHolder {
    private const val TAG = "WakeBox:AlarmWakeLock"
    private var wakeLock: PowerManager.WakeLock? = null

    @Synchronized
    fun acquire(context: Context, timeoutMs: Long = 10 * 60 * 1000L) {
        val pm = context.getSystemService(Context.POWER_SERVICE) as PowerManager
        val existing = wakeLock
        if (existing != null && existing.isHeld) {
            existing.acquire(timeoutMs)
            return
        }
        val wl = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, TAG).apply {
            setReferenceCounted(false)
            acquire(timeoutMs)
        }
        wakeLock = wl
    }

    @Synchronized
    fun release() {
        val wl = wakeLock ?: return
        runCatching {
            if (wl.isHeld) wl.release()
        }
        wakeLock = null
    }
}
