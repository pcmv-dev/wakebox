package com.wakebox.app.ui.alarms

import android.content.Context
import android.widget.Toast
import com.wakebox.app.engine.NextTriggerCalculator
import com.wakebox.app.model.Alarm
import com.wakebox.app.ui.formatTimeUntil
import java.time.ZonedDateTime

/** Says how long until [alarm] rings, so an AM/PM or day mistake shows up right away. */
fun toastRingsIn(context: Context, alarm: Alarm) {
    val now = ZonedDateTime.now()
    val next = NextTriggerCalculator.nextTriggerFor(alarm, now) ?: return
    Toast.makeText(context, "Rings in ${formatTimeUntil(now, next)}", Toast.LENGTH_LONG).show()
}
