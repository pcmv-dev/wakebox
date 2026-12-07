package com.wakebox.app.ui.alarms

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.wakebox.app.contract.WakeBoxActions
import com.wakebox.app.engine.NextTriggerCalculator
import com.wakebox.app.model.Alarm
import com.wakebox.app.model.AlarmAudioMode
import com.wakebox.app.model.WakeBoxSettings
import com.wakebox.app.ui.components.OptionCard
import com.wakebox.app.ui.components.PrimaryButton
import com.wakebox.app.ui.components.SectionLabel
import com.wakebox.app.ui.components.Stepper
import com.wakebox.app.ui.components.SwitchRow
import com.wakebox.app.ui.components.WbCard
import com.wakebox.app.ui.components.WbTextField
import com.wakebox.app.ui.description
import com.wakebox.app.ui.formatAlarmTime
import com.wakebox.app.ui.theme.Wb
import java.time.DayOfWeek
import java.time.format.TextStyle
import java.util.Locale

@Composable
fun AlarmEditorScreen(
    initial: Alarm,
    existingAlarms: List<Alarm>,
    settings: WakeBoxSettings,
    actions: WakeBoxActions,
    onClose: () -> Unit
) {
    val context = LocalContext.current
    val isNew = initial.id.isBlank()
    val use24Hour = settings.use24HourFormat

    var hour by remember { mutableIntStateOf(initial.hour) }
    var minute by remember { mutableIntStateOf(initial.minute) }
    var showPicker by remember { mutableStateOf(isNew) }
    var timeChosen by remember { mutableStateOf(!isNew) }
    var label by remember { mutableStateOf(initial.label) }
    var days by remember { mutableStateOf(initial.daysOfWeek) }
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

    if (showPicker) {
        BackHandler {
            if (timeChosen) showPicker = false else onClose()
        }
        AnalogTimePicker(
            initialHour = hour,
            initialMinute = minute,
            use24Hour = use24Hour,
            onConfirm = { h, m ->
                hour = h
                minute = m
                timeChosen = true
                showPicker = false
            },
            onCancel = { if (timeChosen) showPicker = false else onClose() }
        )
        return
    }

    BackHandler(onBack = onClose)

    val otherExposed = existingAlarms.count { it.id != initial.id && it.exposeHaSensor }
    val exposedCount = otherExposed + if (exposeSensor) 1 else 0
    val canToggleSensor = exposeSensor || otherExposed < Alarm.MAX_EXPOSED_HA_SENSORS
    val entityPrefix = settings.normalizedEntityPrefix()
    val candidateSlug = Alarm.sensorSlugFor(label)
    val initialSlug = if (initial.exposeHaSensor) initial.sensorSlug() else null
    val sensorError = if (exposeSensor) {
        NextTriggerCalculator.validateExposedSensor(
            candidate = initial.copy(label = label, exposeHaSensor = true),
            existingAlarms = existingAlarms
        )
    } else {
        null
    }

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
            PrimaryButton(
                text = "Save",
                enabled = sensorError == null,
                onClick = {
                    actions.stopPreview()
                    actions.upsertAlarm(
                        initial.copy(
                            hour = hour,
                            minute = minute,
                            label = label.trim().ifBlank { "Alarm" },
                            daysOfWeek = days,
                            haEnabled = haEnabled,
                            exposeHaSensor = exposeSensor,
                            audioMode = audioMode,
                            ringtoneUri = ringtoneUri,
                            ringtoneTitle = ringtoneTitle,
                            snoozeMinutes = snoozeMinutes.coerceIn(1, 60),
                            escalationMinutes = escalationMinutes.coerceIn(1, 30)
                        )
                    )
                    onClose()
                }
            )
        }

        Column(
            modifier = Modifier
                .clip(androidx.compose.foundation.shape.RoundedCornerShape(16.dp))
                .clickable { showPicker = true }
                .padding(vertical = 8.dp, horizontal = 4.dp)
        ) {
            Text(formatAlarmTime(hour, minute, use24Hour), color = Wb.Text, fontSize = 52.sp)
            Text("Tap to change time", color = Wb.TextSecondary, fontSize = 13.sp)
        }

        Spacer(Modifier.height(10.dp))
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            DayOfWeek.entries.forEach { day ->
                DayCircle(
                    text = day.getDisplayName(TextStyle.NARROW, Locale.US),
                    selected = day in days,
                    onClick = { days = if (day in days) days - day else days + day }
                )
            }
        }
        Text(
            text = if (days.isEmpty()) "Rings once, then turns off" else "Repeats on selected days",
            color = Wb.TextSecondary,
            fontSize = 12.sp,
            modifier = Modifier.padding(top = 6.dp, bottom = 8.dp)
        )

        WbTextField(label = "Label", value = label, onValueChange = { label = it })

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
            subtitle = "$exposedCount of ${Alarm.MAX_EXPOSED_HA_SENSORS} used",
            checked = exposeSensor,
            enabled = canToggleSensor,
            onChange = { exposeSensor = it }
        )
        when {
            !canToggleSensor -> HintText(
                "Max ${Alarm.MAX_EXPOSED_HA_SENSORS} HA sensors reached. Turn one off to add another.",
                Wb.Warn
            )
            exposeSensor && sensorError != null -> HintText(sensorError, Wb.Bad)
            exposeSensor && candidateSlug != null -> {
                HintText("Entity: sensor.${entityPrefix}_next_alarm_$candidateSlug", Wb.Ok)
                if (initialSlug != null && initialSlug != candidateSlug) {
                    HintText(
                        "Renaming removes sensor.${entityPrefix}_next_alarm_$initialSlug in HA.",
                        Wb.Warn
                    )
                }
            }
        }

        SectionLabel("Alarm Sound")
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
                "If you don't snooze or stop the alarm, WakeBox escalates to full phone audio and vibration.",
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
            ) { Text("Delete alarm", color = Wb.Bad) }
        }
        Spacer(Modifier.height(24.dp))
    }

    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            containerColor = Wb.Surface,
            title = { Text("Delete this alarm?", color = Wb.Text) },
            text = { Text("${initial.label} at ${formatAlarmTime(initial.hour, initial.minute, use24Hour)} will be removed.", color = Wb.TextSecondary) },
            confirmButton = {
                TextButton(onClick = {
                    actions.deleteAlarm(initial.id)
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
private fun DayCircle(text: String, selected: Boolean, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .size(40.dp)
            .clip(CircleShape)
            .background(if (selected) Wb.Accent else Wb.Surface)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = text,
            color = if (selected) Wb.OnAccent else Wb.TextSecondary,
            fontSize = 14.sp,
            textAlign = TextAlign.Center
        )
    }
}

@Composable
private fun HintText(text: String, color: androidx.compose.ui.graphics.Color) {
    Text(text, color = color, fontSize = 12.sp, modifier = Modifier.padding(bottom = 4.dp))
}

internal fun resolveAudioDisplayName(context: Context, uri: Uri): String {
    val queried = runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0) cursor.getString(idx) else null
                } else {
                    null
                }
            }
    }.getOrNull()
    val rawName = queried?.takeIf { it.isNotBlank() }
        ?: uri.lastPathSegment?.substringAfterLast('/')?.takeIf { it.isNotBlank() }
        ?: return "Custom audio"
    return rawName.substringBeforeLast('.').ifBlank { rawName }
}
