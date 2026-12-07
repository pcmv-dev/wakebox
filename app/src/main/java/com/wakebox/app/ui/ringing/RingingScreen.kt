package com.wakebox.app.ui.ringing

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.wakebox.app.contract.RingingUiState
import com.wakebox.app.model.ActiveRingingSession
import com.wakebox.app.model.AlarmAudioMode
import com.wakebox.app.model.AudioSource
import com.wakebox.app.model.RingKind
import com.wakebox.app.model.RingState
import com.wakebox.app.ui.components.WbChip
import com.wakebox.app.ui.formatCountdown
import com.wakebox.app.ui.theme.Wb
import kotlinx.coroutines.delay
import java.time.Duration
import java.time.LocalTime
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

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
    val extras = buildList {
        if (state.showSeconds) add(now.format(DateTimeFormatter.ofPattern(":ss", Locale.US)))
        if (!state.use24HourFormat) add(now.format(DateTimeFormatter.ofPattern("a", Locale.US)))
    }.joinToString("  ")

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Wb.RingBg)
            .padding(horizontal = 20.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.SpaceBetween
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Spacer(Modifier.height(56.dp))
            Text("♪", color = Wb.Text, fontSize = 32.sp)
            Spacer(Modifier.height(8.dp))
            Text(
                text = sourceText(session),
                color = Wb.Text,
                fontSize = 15.sp,
                textAlign = TextAlign.Center
            )
            session?.handshakeNote?.takeIf { it.isNotBlank() }?.let { note ->
                Spacer(Modifier.height(4.dp))
                Text(note, color = Wb.Warn, fontSize = 13.sp, textAlign = TextAlign.Center)
            }
        }

        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                text = mainText,
                color = Wb.Text,
                fontSize = 92.sp,
                fontWeight = FontWeight.Medium,
                letterSpacing = (-2).sp,
                maxLines = 1
            )
            if (extras.isNotEmpty()) {
                Text(text = extras, color = Wb.TextSecondary, fontSize = 22.sp)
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
            statusLine(session)?.let {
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

private fun sourceText(session: ActiveRingingSession?): String = when {
    session == null -> "WakeBox"
    session.audioSource == AudioSource.BOTH -> "Playing on Home Assistant speaker and this phone"
    session.audioSource == AudioSource.HA_REMOTE -> "Playing on Home Assistant speaker"
    session.audioSource == AudioSource.PHONE_LOCAL ->
        if (session.ringState == RingState.FALLBACK_RINGING) "Phone fallback is ringing" else "Playing on this phone"
    session.audioMode == AlarmAudioMode.SILENT_VIBRATE_ONLY -> "Vibrating"
    else -> "Waiting for Home Assistant…"
}

private fun statusLine(session: ActiveRingingSession?): String? {
    if (session == null) return null
    val parts = buildList {
        if (session.ringState == RingState.ESCALATING) add("Escalated to full volume")
        if (session.snoozeCount > 0) {
            add("Snoozed ${session.snoozeCount} ${if (session.snoozeCount == 1) "time" else "times"}")
        }
    }
    return parts.takeIf { it.isNotEmpty() }?.joinToString(" · ")
}
