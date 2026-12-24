package com.wakebox.app.ui

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.viewModels
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.Crossfade
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import com.wakebox.app.contract.MainUiState
import com.wakebox.app.contract.WakeBoxActions
import com.wakebox.app.contract.WakeBoxViewModel
import com.wakebox.app.model.Alarm
import com.wakebox.app.model.AlarmAudioMode
import com.wakebox.app.model.WakeTimer
import com.wakebox.app.ui.alarms.AlarmEditorScreen
import com.wakebox.app.ui.alarms.AlarmsScreen
import com.wakebox.app.ui.components.AlarmGlyph
import com.wakebox.app.ui.components.TimerGlyph
import com.wakebox.app.ui.health.HealthScreen
import com.wakebox.app.ui.settings.SettingsScreen
import com.wakebox.app.ui.theme.WakeBoxTheme
import com.wakebox.app.ui.theme.Wb
import com.wakebox.app.ui.timers.TimerEditorScreen
import com.wakebox.app.ui.timers.TimersScreen
import java.time.DayOfWeek

class MainActivity : ComponentActivity() {

    private val viewModel: WakeBoxViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            WakeBoxTheme {
                val state by viewModel.mainUiState.collectAsState()
                WakeBoxApp(state = state, actions = viewModel)
            }
        }
    }

    override fun onResume() {
        super.onResume()
        viewModel.refreshHealth()
    }

    override fun onStop() {
        super.onStop()
        viewModel.stopPreview()
    }
}

private enum class Tab(val label: String) {
    ALARMS("Alarms"),
    TIMERS("Timers"),
    HEALTH("Health"),
    SETTINGS("Settings")
}

@Composable
private fun WakeBoxApp(state: MainUiState, actions: WakeBoxActions) {
    var tabIndex by rememberSaveable { mutableIntStateOf(0) }
    var editing by remember { mutableStateOf<Alarm?>(null) }
    var editingTimer by remember { mutableStateOf<WakeTimer?>(null) }

    AnimatedContent(
        targetState = editing ?: editingTimer ?: Unit,
        contentKey = { it::class },
        transitionSpec = {
            // The editor rises over the list and drops away again.
            if (targetState != Unit) {
                (slideInVertically { it / 6 } + fadeIn()) togetherWith fadeOut()
            } else {
                fadeIn() togetherWith (slideOutVertically { it / 6 } + fadeOut())
            }
        },
        label = "screen"
    ) { screen ->
        when (screen) {
            is Alarm -> AlarmEditorScreen(
                initial = screen,
                existingAlarms = state.alarms.map { it.alarm },
                settings = state.settings,
                actions = actions,
                onClose = { editing = null }
            )
            is WakeTimer -> TimerEditorScreen(
                initial = screen,
                existingTimers = state.timers.map { it.timer },
                settings = state.settings,
                actions = actions,
                onClose = { editingTimer = null }
            )
            else ->
                Scaffold(
                    containerColor = Wb.Bg,
                    bottomBar = {
                        NavigationBar(containerColor = Wb.NavBar) {
                            Tab.entries.forEachIndexed { index, tab ->
                                NavigationBarItem(
                                    selected = tabIndex == index,
                                    onClick = { tabIndex = index },
                                    label = { Text(tab.label) },
                                    icon = {
                                        when (tab) {
                                            Tab.ALARMS -> AlarmGlyph(
                                                color = if (tabIndex == index) Wb.Accent else Wb.TextSecondary
                                            )
                                            Tab.TIMERS -> TimerGlyph(
                                                color = if (tabIndex == index) Wb.Accent else Wb.TextSecondary
                                            )
                                            Tab.HEALTH -> BadgedBox(badge = {
                                                if (!state.permissions.permissionsOk) Badge(containerColor = Wb.Bad)
                                            }) { Icon(Icons.Default.Favorite, contentDescription = null) }
                                            Tab.SETTINGS -> Icon(Icons.Default.Settings, contentDescription = null)
                                        }
                                    },
                                    colors = NavigationBarItemDefaults.colors(
                                        selectedIconColor = Wb.Accent,
                                        selectedTextColor = Wb.Accent,
                                        indicatorColor = Wb.AccentContainer,
                                        unselectedIconColor = Wb.TextSecondary,
                                        unselectedTextColor = Wb.TextSecondary
                                    )
                                )
                            }
                        }
                    }
                ) { padding ->
                    Box(modifier = Modifier.padding(padding)) {
                        Crossfade(targetState = Tab.entries[tabIndex], label = "tab") { shown ->
                        when (shown) {
                            Tab.ALARMS -> AlarmsScreen(
                                state = state,
                                onToggle = actions::toggleAlarm,
                                onToggleSkipNext = actions::toggleSkipNext,
                                onDismissSnooze = actions::dismissActiveAlarm,
                    onOpenHealth = { tabIndex = Tab.HEALTH.ordinal },
                                onEdit = { editing = it },
                                onNew = { editing = newAlarm(state) }
                            )
                            Tab.TIMERS -> TimersScreen(
                                state = state,
                                actions = actions,
                                onEdit = { editingTimer = it },
                                onNew = { editingTimer = newTimer(state) }
                            )
                            Tab.HEALTH -> HealthScreen(state = state, actions = actions)
                            Tab.SETTINGS -> SettingsScreen(state = state, actions = actions)
                        }
                        }
                    }
                }
        }
    }
}

private fun uniqueDefaultLabel(
    primary: String,
    fallbackPrefix: String,
    existingSlugs: Set<String>
): String {
    if (Alarm.sensorSlugFor(primary) !in existingSlugs) return primary
    var n = 2
    while (Alarm.sensorSlugFor("$fallbackPrefix $n") in existingSlugs) n++
    return "$fallbackPrefix $n"
}

private fun newAlarm(state: MainUiState): Alarm {
    val existingSlugs = state.alarms.mapNotNull { it.alarm.sensorSlug() }.toSet()
    val haAvailable = state.alarms.count { it.alarm.haEnabled } < Alarm.MAX_EXPOSED_HA_SENSORS
    return Alarm(
        id = "",
        hour = 7,
        minute = 0,
        label = uniqueDefaultLabel("Morning", "Alarm", existingSlugs),
        enabled = true,
        daysOfWeek = setOf(
            DayOfWeek.MONDAY,
            DayOfWeek.TUESDAY,
            DayOfWeek.WEDNESDAY,
            DayOfWeek.THURSDAY,
            DayOfWeek.FRIDAY
        ),
        haEnabled = haAvailable,
        audioMode = if (haAvailable) AlarmAudioMode.HA_REMOTE_WITH_FALLBACK else AlarmAudioMode.PHONE_LOCAL,
        snoozeMinutes = state.settings.defaultSnoozeMinutes,
        escalationMinutes = state.settings.defaultEscalationMinutes
    )
}

private fun newTimer(state: MainUiState): WakeTimer {
    val existingSlugs = state.timers.mapNotNull { it.timer.sensorSlug() }.toSet()
    val haAvailable = state.timers.count { it.timer.haEnabled } < WakeTimer.MAX_EXPOSED_HA_SENSORS
    return WakeTimer(
        id = "",
        label = uniqueDefaultLabel("Nap Time", "Timer", existingSlugs),
        durationSeconds = 2 * 3600L,
        haEnabled = haAvailable,
        audioMode = if (haAvailable) AlarmAudioMode.HA_REMOTE_WITH_FALLBACK else AlarmAudioMode.PHONE_LOCAL,
        snoozeMinutes = 5,
        escalationMinutes = state.settings.defaultEscalationMinutes
    )
}
