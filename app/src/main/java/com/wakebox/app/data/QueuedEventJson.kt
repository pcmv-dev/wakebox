package com.wakebox.app.data

import com.wakebox.app.model.AlarmAudioMode
import com.wakebox.app.model.AlarmEventPayload
import com.wakebox.app.model.AlarmEventType
import com.wakebox.app.model.RingKind
import org.json.JSONObject
import java.time.ZonedDateTime

/** Lossless form of an event waiting to be sent (the MQTT payload cannot be decoded back). */
object QueuedEventJson {

    fun encode(event: AlarmEventPayload): String = JSONObject().apply {
        put("eventType", event.eventType.name)
        put("eventId", event.eventId)
        put("alarmId", event.alarmId)
        put("alarmLabel", event.alarmLabel)
        put("haEnabled", event.haEnabled)
        put("audioMode", event.audioMode.name)
        event.scheduledAt?.let { put("scheduledAt", it.toString()) }
        put("firedAt", event.firedAt.toString())
        event.snoozeUntil?.let { put("snoozeUntil", it.toString()) }
        put("snoozeCount", event.snoozeCount)
        event.reason?.let { put("reason", it) }
        event.mediaUrl?.let { put("mediaUrl", it) }
        put("kind", event.kind.name)
    }.toString()

    fun decode(json: String): AlarmEventPayload {
        val o = JSONObject(json)
        fun text(key: String) = if (o.has(key)) o.getString(key) else null
        return AlarmEventPayload(
            eventType = AlarmEventType.valueOf(o.getString("eventType")),
            eventId = o.getString("eventId"),
            alarmId = o.getString("alarmId"),
            alarmLabel = o.getString("alarmLabel"),
            haEnabled = o.getBoolean("haEnabled"),
            audioMode = AlarmAudioMode.valueOf(o.getString("audioMode")),
            scheduledAt = text("scheduledAt")?.let(ZonedDateTime::parse),
            firedAt = ZonedDateTime.parse(o.getString("firedAt")),
            snoozeUntil = text("snoozeUntil")?.let(ZonedDateTime::parse),
            snoozeCount = o.getInt("snoozeCount"),
            reason = text("reason"),
            mediaUrl = text("mediaUrl"),
            kind = RingKind.valueOf(o.getString("kind"))
        )
    }
}
