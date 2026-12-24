package com.wakebox.app.ui.ringing

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.LastBaseline
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.wakebox.app.contract.RingingUiState
import com.wakebox.app.model.ActiveRingingSession
import com.wakebox.app.model.AudioSource
import com.wakebox.app.model.RingKind
import com.wakebox.app.ui.components.WbChip
import com.wakebox.app.ui.formatCountdown
import com.wakebox.app.ui.ringingStatus
import com.wakebox.app.ui.theme.Wb
import java.time.Duration
import java.time.LocalTime
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.delay

@Composable
fun RingingScreen(
    state: RingingUiState,
    onSnooze: () -> Unit,
    onDismiss: () -> Unit
) {
    val session = state.session
    var now by remember { mutableStateOf(LocalTime.now()) }
    LaunchedEffect(Unit) {
        while (true) {
            now = LocalTime.now()
            delay(1_000L)
        }
    }

    val mainPattern = if (state.use24HourFormat) "HH:mm" else "hh:mm"
    val mainText = now.format(DateTimeFormatter.ofPattern(mainPattern, Locale.US))
    val amPm = if (state.use24HourFormat) null else now.format(DateTimeFormatter.ofPattern("a", Locale.US))
    val seconds = if (state.showSeconds) now.format(DateTimeFormatter.ofPattern("ss", Locale.US)) else null
    // Sized in dp so a large system font cannot push the clock off the screen.
    val density = LocalDensity.current
    val clockSize = with(density) { 92.dp.toSp() }
    val sideSize = with(density) { 28.dp.toSp() }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Wb.RingBg)
            .padding(horizontal = 20.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.SpaceBetween
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Spacer(Modifier.height(24.dp))
            PulsingNote(active = session != null && session.audioSource != AudioSource.NONE)
            val status = ringingStatus(session)
            Text(
                text = status.title,
                color = Wb.Text,
                fontSize = 15.sp,
                textAlign = TextAlign.Center
            )
            status.detail?.let { detail ->
                Spacer(Modifier.height(4.dp))
                Text(
                    detail,
                    color = if (status.warning) Wb.Warn else Wb.TextSecondary,
                    fontSize = 13.sp,
                    textAlign = TextAlign.Center
                )
            }
        }

        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Row {
                RollingText(
                    text = mainText,
                    color = Wb.Text,
                    style = TextStyle(fontSize = clockSize, fontWeight = FontWeight.Medium, letterSpacing = (-2).sp),
                    modifier = Modifier.alignByBaseline()
                )
                if (amPm != null || seconds != null) {
                    Spacer(Modifier.width(8.dp))
                    // AM/PM over seconds, with the seconds sitting on the clock's baseline.
                    Column(modifier = Modifier.alignBy(LastBaseline)) {
                        amPm?.let { Text(it, color = Wb.TextSecondary, fontSize = sideSize) }
                        seconds?.let {
                            RollingText(it, TextStyle(fontSize = sideSize), Wb.Accent)
                        }
                    }
                }
            }
            Spacer(Modifier.height(56.dp))
            if (session?.kind == RingKind.TIMER) {
                WbChip("TIMER", accent = true)
                Spacer(Modifier.height(10.dp))
            }
            Text(
                text = session?.label() ?: "WakeBox",
                color = Wb.Text,
                fontSize = 30.sp,
                textAlign = TextAlign.Center
            )
            if (session?.kind == RingKind.TIMER) {
                val elapsedSec = Duration.between(session.firedAt, ZonedDateTime.now()).seconds.coerceAtLeast(0L)
                Spacer(Modifier.height(4.dp))
                Text(
                    text = "+${formatCountdown(elapsedSec)}",
                    color = Wb.Accent,
                    fontSize = 18.sp
                )
            }
            snoozeLine(session)?.let {
                Spacer(Modifier.height(6.dp))
                Text(it, color = Wb.TextSecondary, fontSize = 14.sp)
            }
        }

        Column(
            modifier = Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            session?.let {
                Text(
                    text = "Snooze for ${it.snoozeMinutes} min",
                    color = Wb.TextSecondary,
                    fontSize = 13.sp
                )
                Spacer(Modifier.height(10.dp))
            }
            SlideToActPill(onSnooze = onSnooze, onStop = onDismiss)
            Spacer(Modifier.height(40.dp))
        }
    }
}

private fun ActiveRingingSession.label(): String = alarmLabel.ifBlank { "Alarm" }

private fun snoozeLine(session: ActiveRingingSession?): String? {
    val count = session?.snoozeCount ?: 0
    return if (count > 0) "Snoozed $count ${if (count == 1) "time" else "times"}" else null
}
