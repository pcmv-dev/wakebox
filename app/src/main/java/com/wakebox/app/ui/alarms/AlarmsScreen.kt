package com.wakebox.app.ui.alarms

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.wakebox.app.contract.AlarmUiItem
import com.wakebox.app.contract.MainUiState
import com.wakebox.app.model.Alarm
import com.wakebox.app.ui.components.PageTitle
import com.wakebox.app.ui.components.TonalButton
import com.wakebox.app.ui.components.WbCard
import com.wakebox.app.ui.components.WbChip
import com.wakebox.app.ui.components.WbSwitch
import com.wakebox.app.ui.daysSummary
import com.wakebox.app.ui.formatAlarmTime
import com.wakebox.app.ui.shortLabel
import com.wakebox.app.ui.theme.Wb

@Composable
fun AlarmsScreen(
    state: MainUiState,
    onToggle: (String, Boolean) -> Unit,
    onToggleSkipNext: (String) -> Unit,
    onDismissSnooze: () -> Unit,
    onEdit: (Alarm) -> Unit,
    onNew: () -> Unit
) {
    Box(modifier = Modifier.fillMaxSize()) {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 18.dp, bottom = 96.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            item {
                Column {
                    PageTitle("Alarms")
                    Text(
                        text = state.nextAlarmText?.let { "Next alarm: $it" } ?: "No upcoming alarms",
                        color = Wb.TextSecondary,
                        fontSize = 14.sp,
                        modifier = Modifier.padding(top = 4.dp, bottom = 6.dp)
                    )
                }
            }

            if (state.snoozeUntilText != null) {
                item {
                    WbCard(container = Wb.AccentContainer) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("Snoozed until ${state.snoozeUntilText}", color = Wb.Accent, fontSize = 15.sp)
                                Text(
                                    "${state.snoozeCount} ${if (state.snoozeCount == 1) "snooze" else "snoozes"} this cycle",
                                    color = Wb.TextSecondary,
                                    fontSize = 12.sp
                                )
                            }
                            TonalButton("Dismiss", onClick = onDismissSnooze)
                        }
                    }
                }
            }

            if (state.alarms.isEmpty()) {
                item {
                    WbCard {
                        Text("Set your first alarm", color = Wb.Text, fontSize = 17.sp)
                        Text(
                            "Tap + to add one. Your phone rings even if Home Assistant is offline.",
                            color = Wb.TextSecondary,
                            fontSize = 13.sp,
                            modifier = Modifier.padding(top = 4.dp)
                        )
                    }
                }
            } else {
                items(state.alarms, key = { it.alarm.id }) { item ->
                    AlarmCard(
                        item = item,
                        use24Hour = state.settings.use24HourFormat,
                        onToggle = { onToggle(item.alarm.id, it) },
                        onToggleSkipNext = { onToggleSkipNext(item.alarm.id) },
                        onClick = { onEdit(item.alarm) }
                    )
                }
            }
        }

        FloatingActionButton(
            onClick = onNew,
            containerColor = Wb.Accent,
            contentColor = Wb.OnAccent,
            shape = RoundedCornerShape(18.dp),
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(16.dp)
        ) {
            Icon(Icons.Default.Add, contentDescription = "New alarm")
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AlarmCard(
    item: AlarmUiItem,
    use24Hour: Boolean,
    onToggle: (Boolean) -> Unit,
    onToggleSkipNext: () -> Unit,
    onClick: () -> Unit
) {
    val alarm = item.alarm
    WbCard(
        modifier = Modifier.alpha(if (alarm.enabled) 1f else 0.6f),
        onClick = onClick
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = formatAlarmTime(alarm.hour, alarm.minute, use24Hour),
                    color = Wb.Text,
                    fontSize = 34.sp
                )
                Text(
                    text = "${alarm.label} · ${daysSummary(alarm.daysOfWeek)}",
                    color = Wb.TextSecondary,
                    fontSize = 14.sp
                )
            }
            WbSwitch(checked = alarm.enabled, onChange = onToggle)
        }
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
            modifier = Modifier.padding(top = 10.dp)
        ) {
            WbChip(alarm.audioMode.shortLabel())
            if (alarm.haEnabled) WbChip("HA sensor", accent = true)
            if (item.isNextSkipped) WbChip("Next skipped", accent = true)
        }
        val showSkipButton = alarm.enabled && alarm.daysOfWeek.isNotEmpty()
        if (item.nextTriggerText != null || showSkipButton) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 6.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = item.nextTriggerText?.let { "Next: $it" } ?: "",
                    color = Wb.TextSecondary,
                    fontSize = 12.sp
                )
                if (showSkipButton) {
                    TextButton(onClick = onToggleSkipNext) {
                        Text(
                            text = if (item.isNextSkipped) "Undo skip" else "Skip next",
                            color = Wb.Accent,
                            fontSize = 12.sp
                        )
                    }
                }
            }
        }
    }
}
