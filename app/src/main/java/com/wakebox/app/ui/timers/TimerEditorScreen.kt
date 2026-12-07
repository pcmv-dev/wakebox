package com.wakebox.app.ui.timers

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.wakebox.app.contract.WakeBoxActions
import com.wakebox.app.engine.NextTriggerCalculator
import com.wakebox.app.model.Alarm
import com.wakebox.app.model.AlarmAudioMode
import com.wakebox.app.model.TimerStatus
import com.wakebox.app.model.WakeBoxSettings
import com.wakebox.app.model.WakeTimer
import com.wakebox.app.ui.alarms.resolveAudioDisplayName
import com.wakebox.app.ui.components.OptionCard
import com.wakebox.app.ui.components.PrimaryButton
import com.wakebox.app.ui.components.SectionLabel
import com.wakebox.app.ui.components.Stepper
import com.wakebox.app.ui.components.SwitchRow
import com.wakebox.app.ui.components.TonalButton
import com.wakebox.app.ui.components.WbCard
import com.wakebox.app.ui.components.WbTextField
import com.wakebox.app.ui.description
import com.wakebox.app.ui.formatDuration
import com.wakebox.app.ui.theme.Wb

@Composable
fun TimerEditorScreen(
    initial: WakeTimer,
    existingTimers: List<WakeTimer>,
    settings: WakeBoxSettings,
    actions: WakeBoxActions,
    onClose: () -> Unit
) {
    val context = LocalContext.current
    val isNew = initial.id.isBlank()
    val isIdle = initial.status == TimerStatus.IDLE

    val initialMinutesTotal = (initial.durationSeconds / 60L).toInt().coerceAtLeast(1)
    var hours by remember { mutableIntStateOf((initialMinutesTotal / 60).coerceIn(0, 23)) }
    var minutes by remember { mutableIntStateOf((initialMinutesTotal % 60).coerceIn(0, 59)) }
    var label by remember { mutableStateOf(initial.label) }
    var audioMode by remember { mutableStateOf(initial.audioMode) }
    var haEnabled by remember { mutableStateOf(initial.haEnabled) }
    var exposeSensor by remember { mutableStateOf(initial.exposeHaSensor) }
    var ringtoneUri by remember { mutableStateOf(initial.ringtoneUri) }
    var ringtoneTitle by remember { mutableStateOf(initial.ringtoneTitle) }
    var snoozeMinutes by remember { mutableIntStateOf(initial.snoozeMinutes) }
    var escalationMinutes by remember { mutableIntStateOf(initial.escalationMinutes) }
    var previewing by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }

    DisposableEffect(Unit) {
        onDispose { actions.stopPreview() }
    }

    val audioPickerLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { picked: Uri? ->
        if (picked != null) {
            runCatching {
                context.contentResolver.takePersistableUriPermission(
                    picked,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            }
            ringtoneUri = picked.toString()
            ringtoneTitle = resolveAudioDisplayName(context, picked)
        }
    }

    BackHandler(onBack = onClose)

    val totalSeconds = (hours * 3600L + minutes * 60L).coerceAtLeast(WakeTimer.MIN_DURATION_SECONDS)
    val otherExposed = existingTimers.count { it.id != initial.id && it.exposeHaSensor }
    val exposedCount = otherExposed + if (exposeSensor) 1 else 0
    val canToggleSensor = exposeSensor || otherExposed < WakeTimer.MAX_EXPOSED_HA_SENSORS
    val entityPrefix = settings.normalizedEntityPrefix()
    val candidateSlug = Alarm.sensorSlugFor(label)
    val initialSlug = if (initial.exposeHaSensor) initial.sensorSlug() else null
    val sensorError = if (exposeSensor) {
        NextTriggerCalculator.validateExposedTimerSensor(
            candidate = initial.copy(label = label, exposeHaSensor = true),
            existingTimers = existingTimers
        )
    } else {
        null
    }

    fun buildTimer(): WakeTimer = initial.copy(
        label = label.trim().ifBlank { "Timer" },
        durationSeconds = totalSeconds,
        haEnabled = haEnabled,
        exposeHaSensor = exposeSensor,
        audioMode = audioMode,
        ringtoneUri = ringtoneUri,
        ringtoneTitle = ringtoneTitle,
        snoozeMinutes = snoozeMinutes.coerceIn(1, 60),
        escalationMinutes = escalationMinutes.coerceIn(1, 30)
    )

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Wb.Bg)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 8.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onClose) {
                Icon(Icons.Default.Close, contentDescription = "Close", tint = Wb.Text)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (isNew || isIdle) {
                    TonalButton(
                        text = "Save",
                        enabled = sensorError == null,
                        onClick = {
                            actions.stopPreview()
                            actions.upsertTimer(buildTimer(), startNow = false)
                            onClose()
                        }
                    )
                    PrimaryButton(
                        text = "Save & Start",
                        enabled = sensorError == null,
                        onClick = {
                            actions.stopPreview()
                            actions.upsertTimer(buildTimer(), startNow = true)
                            onClose()
                        }
                    )
                } else {
                    PrimaryButton(
                        text = "Save",
                        enabled = sensorError == null,
                        onClick = {
                            actions.stopPreview()
                            actions.upsertTimer(buildTimer(), startNow = false)
                            onClose()
                        }
                    )
                }
            }
        }

        Column(modifier = Modifier.padding(vertical = 8.dp, horizontal = 4.dp)) {
            Text(formatDuration(totalSeconds), color = Wb.Text, fontSize = 48.sp)
            Text(
                text = if (isIdle) "Duration" else "Preset duration (countdown keeps running)",
                color = Wb.TextSecondary,
                fontSize = 13.sp
            )
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            listOf(
                "15m" to (0 to 15),
                "30m" to (0 to 30),
                "1h" to (1 to 0),
                "2h" to (2 to 0)
            ).forEach { (presetLabel, hm) ->
                val selected = hours == hm.first && minutes == hm.second
                Text(
                    text = presetLabel,
                    fontSize = 13.sp,
                    color = if (selected) Wb.OnAccent else Wb.Text,
                    modifier = Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .background(if (selected) Wb.Accent else Wb.SurfaceHigh)
                        .clickable {
                            hours = hm.first
                            minutes = hm.second
                        }
                        .padding(horizontal = 14.dp, vertical = 7.dp)
                )
            }
        }

        WbCard {
            Stepper(
                label = "Hours",
                value = hours,
                range = 0..23,
                suffix = "hr",
                onChange = { newHours ->
                    hours = newHours
                    if (newHours == 0 && minutes == 0) {
                        minutes = 1
                    }
                }
            )
            Stepper(
                label = "Minutes",
                value = minutes,
                range = if (hours == 0) 1..59 else 0..59,
                suffix = "min",
                onChange = { minutes = it }
            )
        }

        Spacer(Modifier.height(10.dp))
        WbTextField(
            label = "Label",
            value = label,
            placeholder = "Nap Time",
            onValueChange = { label = it }
        )

        SectionLabel("Sound")
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            AlarmAudioMode.entries.forEach { mode ->
                OptionCard(
                    title = mode.label,
                    subtitle = mode.description(),
                    selected = audioMode == mode,
                    onClick = {
                        audioMode = mode
                        if (mode == AlarmAudioMode.HA_REMOTE_WITH_FALLBACK) haEnabled = true
                    }
                )
            }
        }

        Spacer(Modifier.height(8.dp))
        SwitchRow(
            title = "Send events to Home Assistant",
            checked = haEnabled,
            onChange = { checked ->
                haEnabled = checked
                if (!checked && audioMode == AlarmAudioMode.HA_REMOTE_WITH_FALLBACK) {
                    audioMode = AlarmAudioMode.PHONE_LOCAL
                }
            }
        )
        SwitchRow(
            title = "Expose as HA sensor",
            subtitle = "$exposedCount of ${WakeTimer.MAX_EXPOSED_HA_SENSORS} used",
            checked = exposeSensor,
            enabled = canToggleSensor,
            onChange = { exposeSensor = it }
        )
        when {
            !canToggleSensor -> TimerHintText(
                "Max ${WakeTimer.MAX_EXPOSED_HA_SENSORS} HA timer sensors reached. Turn one off to add another.",
                Wb.Warn
            )
            exposeSensor && sensorError != null -> TimerHintText(sensorError, Wb.Bad)
            exposeSensor && candidateSlug != null -> {
                TimerHintText("Entity: sensor.${entityPrefix}_timer_$candidateSlug", Wb.Ok)
                if (initialSlug != null && initialSlug != candidateSlug) {
                    TimerHintText(
                        "Renaming removes sensor.${entityPrefix}_timer_$initialSlug in HA.",
                        Wb.Warn
                    )
                }
            }
        }

        SectionLabel("Timer Sound")
        WbCard {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .clickable {
                            audioPickerLauncher.launch(arrayOf("audio/*"))
                        }
                ) {
                    Text(ringtoneTitle, color = Wb.Text, fontSize = 15.sp)
                    Text("Tap to pick a custom audio file", color = Wb.TextSecondary, fontSize = 12.sp)
                }
                IconButton(onClick = {
                    if (previewing) {
                        actions.stopPreview()
                        previewing = false
                    } else if (ringtoneUri != "") {
                        actions.previewRingtone(ringtoneUri, settings.alarmVolumePct)
                        previewing = true
                    }
                }) {
                    Icon(
                        imageVector = if (previewing) Icons.Default.Close else Icons.Default.PlayArrow,
                        contentDescription = if (previewing) "Stop preview" else "Preview ringtone",
                        tint = Wb.Accent
                    )
                }
            }
            if (ringtoneUri != null) {
                TextButton(onClick = {
                    ringtoneUri = null
                    ringtoneTitle = "Default Alarm"
                }) { Text("Use default", color = Wb.Accent) }
            }
        }

        SectionLabel("Timing")
        WbCard {
            Stepper("Snooze length", snoozeMinutes, 1..60, "min") { snoozeMinutes = it }
            Stepper("Escalate after", escalationMinutes, 1..30, "min") { escalationMinutes = it }
            Text(
                "If you don't snooze or stop the timer, WakeBox escalates to full phone audio and vibration.",
                color = Wb.TextSecondary,
                fontSize = 12.sp,
                modifier = Modifier.padding(top = 6.dp)
            )
        }

        if (!isNew) {
            TextButton(
                onClick = { confirmDelete = true },
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 12.dp)
            ) { Text("Delete timer", color = Wb.Bad) }
        }
        Spacer(Modifier.height(24.dp))
    }

    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            containerColor = Wb.Surface,
            title = { Text("Delete this timer?", color = Wb.Text) },
            text = { Text("${initial.label} (${formatDuration(initial.durationSeconds)}) will be removed.", color = Wb.TextSecondary) },
            confirmButton = {
                TextButton(onClick = {
                    actions.deleteTimer(initial.id)
                    confirmDelete = false
                    onClose()
                }) { Text("Delete", color = Wb.Bad) }
            },
            dismissButton = {
                TextButton(onClick = { confirmDelete = false }) { Text("Keep", color = Wb.Accent) }
            }
        )
    }
}

@Composable
private fun TimerHintText(text: String, color: Color) {
    Text(text, color = color, fontSize = 12.sp, modifier = Modifier.padding(bottom = 4.dp))
}
