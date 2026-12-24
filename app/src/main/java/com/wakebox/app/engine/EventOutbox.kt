package com.wakebox.app.engine

import com.wakebox.app.model.AlarmEventPayload

/**
 * Backup delivery for dismiss and snooze events that survives a network outage or the process being
 * killed. Holds one event: a newer user action replaces the older one.
 */
interface EventOutbox {
    fun schedule(event: AlarmEventPayload, queuedAtMillis: Long, delayMillis: Long)
    fun cancel(eventId: String)
    fun cancelAll()
}

object NoopEventOutbox : EventOutbox {
    override fun schedule(event: AlarmEventPayload, queuedAtMillis: Long, delayMillis: Long) = Unit
    override fun cancel(eventId: String) = Unit
    override fun cancelAll() = Unit
}
