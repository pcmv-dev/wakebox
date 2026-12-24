package com.wakebox.app.ui.timers

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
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
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.wakebox.app.contract.MainUiState
import com.wakebox.app.contract.TimerUiItem
import com.wakebox.app.contract.WakeBoxActions
import com.wakebox.app.model.TimerStatus
import com.wakebox.app.model.WakeTimer
import com.wakebox.app.ui.components.PageTitle
import com.wakebox.app.ui.components.PrimaryButton
import com.wakebox.app.ui.components.TonalButton
import com.wakebox.app.ui.components.WbCard
import com.wakebox.app.ui.components.WbChip
import com.wakebox.app.ui.formatCountdown
import com.wakebox.app.ui.formatDuration
import com.wakebox.app.ui.shortLabel
import com.wakebox.app.ui.theme.Wb
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.delay

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun TimersScreen(
    state: MainUiState,
    actions: WakeBoxActions,
    onEdit: (WakeTimer) -> Unit,
    onNew: () -> Unit
) {
    val anyRunning = state.timers.any { it.timer.status == TimerStatus.RUNNING }
    var now by remember { mutableStateOf(ZonedDateTime.now()) }
    LaunchedEffect(anyRunning) {
        now = ZonedDateTime.now()
        while (anyRunning) {
            delay(1_000L - (System.currentTimeMillis() % 1_000L))
            now = ZonedDateTime.now()
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 18.dp, bottom = 96.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            item {
                Column {
                    PageTitle("Timers")
                    Text(
                        text = "Countdowns ring just like alarms, including on your HA speaker.",
                        color = Wb.TextSecondary,
                        fontSize = 14.sp,
                        modifier = Modifier.padding(top = 4.dp, bottom = 6.dp)
                    )
                }
            }

            if (state.timers.isEmpty()) {
                item {
                    WbCard {
                        Text("No timers yet", color = Wb.Text, fontSize = 17.sp)
                        Text(
                            "Tap + to add one, like \"Nap Time\" for 2 hours. Save it once and start it with one tap.",
                            color = Wb.TextSecondary,
                            fontSize = 13.sp,
                            modifier = Modifier.padding(top = 4.dp)
                        )
                    }
                }
            } else {
                items(state.timers, key = { it.timer.id }) { item ->
                    TimerCard(
                        modifier = Modifier.animateItemPlacement(),
                        item = item,
                        now = now,
                        use24Hour = state.settings.use24HourFormat,
                        actions = actions,
                        onClick = { onEdit(item.timer) }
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
            Icon(Icons.Default.Add, contentDescription = "New timer")
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TimerCard(
    item: TimerUiItem,
    now: ZonedDateTime,
    use24Hour: Boolean,
    actions: WakeBoxActions,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val timer = item.timer
    val status = timer.status
    val endFormatter = DateTimeFormatter.ofPattern(if (use24Hour) "HH:mm" else "h:mm a", Locale.US)
    val container by animateColorAsState(
        if (status == TimerStatus.RUNNING) Wb.SelectedCard else Wb.Surface,
        label = "container"
    )
    WbCard(
        modifier = modifier.animateContentSize(),
        onClick = onClick,
        container = container
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = if (status == TimerStatus.IDLE) formatDuration(timer.durationSeconds)
                    else formatCountdown(timer.remainingSeconds(now)),
                    color = if (status == TimerStatus.RUNNING) Wb.Accent else Wb.Text,
                    fontSize = 34.sp
                )
                Text(
                    text = buildString {
                        append(timer.label)
                        when (status) {
                            TimerStatus.RUNNING -> timer.endsAt?.let { append(" · Rings at ${endFormatter.format(it)}") }
                            TimerStatus.PAUSED -> append(" · Paused")
                            TimerStatus.IDLE -> Unit
                        }
                    },
                    color = Wb.TextSecondary,
                    fontSize = 14.sp
                )
            }
        }
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
            modifier = Modifier.padding(top = 10.dp)
        ) {
            WbChip(timer.audioMode.shortLabel())
            if (timer.haEnabled) WbChip("HA sensor", accent = true)
        }
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.padding(top = 12.dp)
        ) {
            when (status) {
                TimerStatus.IDLE -> PrimaryButton("Start", onClick = { actions.startTimer(timer.id) })
                TimerStatus.RUNNING -> {
                    TonalButton("Pause", onClick = { actions.pauseTimer(timer.id) })
                    TonalButton("+5m", onClick = { actions.addTimerMinutes(timer.id, 5) })
                    TonalButton("Cancel", onClick = { actions.cancelTimer(timer.id) })
                }
                TimerStatus.PAUSED -> {
                    PrimaryButton("Resume", onClick = { actions.resumeTimer(timer.id) })
                    TonalButton("+5m", onClick = { actions.addTimerMinutes(timer.id, 5) })
                    TonalButton("Cancel", onClick = { actions.cancelTimer(timer.id) })
                }
            }
        }
    }
}
