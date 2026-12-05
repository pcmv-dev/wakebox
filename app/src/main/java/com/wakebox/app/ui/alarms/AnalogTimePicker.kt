package com.wakebox.app.ui.alarms

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.wakebox.app.ui.theme.Wb
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sin

private enum class PickerMode { HOUR, MINUTE }

/**
 * Full-screen analog time picker. Pick the hour on the dial (switches to minutes on release),
 * then the minute with one-minute precision. Supports 12-hour (AM/PM) and 24-hour (inner ring) clocks.
 */
@Composable
fun AnalogTimePicker(
    initialHour: Int,
    initialMinute: Int,
    use24Hour: Boolean,
    onConfirm: (hour: Int, minute: Int) -> Unit,
    onCancel: () -> Unit
) {
    var hour by remember { mutableIntStateOf(initialHour.coerceIn(0, 23)) }
    var minute by remember { mutableIntStateOf(initialMinute.coerceIn(0, 59)) }
    var mode by remember { mutableStateOf(PickerMode.HOUR) }

    val isPm = hour >= 12
    val shownHour = if (use24Hour) hour else if (hour % 12 == 0) 12 else hour % 12

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Wb.Bg)
            .padding(horizontal = 20.dp, vertical = 16.dp)
    ) {
        Text("Select time", color = Wb.TextSecondary, fontSize = 14.sp)
        Spacer(Modifier.height(16.dp))

        Row(verticalAlignment = Alignment.CenterVertically) {
            HeaderBox(
                text = shownHour.toString().padStart(2, '0'),
                selected = mode == PickerMode.HOUR,
                onClick = { mode = PickerMode.HOUR }
            )
            Text(":", color = Wb.Text, fontSize = 52.sp, modifier = Modifier.padding(horizontal = 6.dp))
            HeaderBox(
                text = minute.toString().padStart(2, '0'),
                selected = mode == PickerMode.MINUTE,
                onClick = { mode = PickerMode.MINUTE }
            )
            if (!use24Hour) {
                Spacer(Modifier.width(12.dp))
                Column {
                    PeriodBox("AM", selected = !isPm, top = true) {
                        hour = hour % 12
                    }
                    PeriodBox("PM", selected = isPm, top = false) {
                        hour = hour % 12 + 12
                    }
                }
            }
        }

        Spacer(Modifier.height(28.dp))

        Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            ClockDial(
                mode = mode,
                hour = hour,
                minute = minute,
                use24Hour = use24Hour,
                onHourSelected = { h ->
                    hour = if (use24Hour) h else (h % 12) + if (isPm) 12 else 0
                },
                onMinuteSelected = { minute = it },
                onHourPicked = { mode = PickerMode.MINUTE }
            )
        }

        Spacer(Modifier.height(12.dp))
        Text(
            text = if (mode == PickerMode.HOUR) "Drag to set the hour" else "Drag to set the minute, one minute at a time",
            color = Wb.TextSecondary,
            fontSize = 13.sp,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth()
        )

        Spacer(Modifier.weight(1f))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End
        ) {
            TextButton(onClick = onCancel) { Text("Cancel", color = Wb.Accent) }
            TextButton(onClick = { onConfirm(hour, minute) }) { Text("OK", color = Wb.Accent) }
        }
    }
}

@Composable
private fun HeaderBox(text: String, selected: Boolean, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .size(width = 96.dp, height = 80.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(if (selected) Wb.Accent else Wb.Surface)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Text(text, color = if (selected) Wb.OnAccent else Wb.Text, fontSize = 52.sp)
    }
}

@Composable
private fun PeriodBox(label: String, selected: Boolean, top: Boolean, onClick: () -> Unit) {
    val shape = if (top) RoundedCornerShape(topStart = 12.dp, topEnd = 12.dp) else RoundedCornerShape(bottomStart = 12.dp, bottomEnd = 12.dp)
    Box(
        modifier = Modifier
            .size(width = 52.dp, height = 40.dp)
            .clip(shape)
            .background(if (selected) Wb.AccentContainer else Wb.Surface)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Text(label, color = if (selected) Wb.Accent else Wb.TextSecondary, fontSize = 14.sp)
    }
}

@OptIn(ExperimentalTextApi::class)
@Composable
private fun ClockDial(
    mode: PickerMode,
    hour: Int,
    minute: Int,
    use24Hour: Boolean,
    onHourSelected: (Int) -> Unit,
    onMinuteSelected: (Int) -> Unit,
    onHourPicked: () -> Unit
) {
    val measurer = rememberTextMeasurer()
    var sizePx by remember { mutableStateOf(IntSize.Zero) }

    val handle: (Offset, Boolean) -> Unit = handle@{ pos, isTap ->
        if (sizePx.width == 0) return@handle
        val half = sizePx.width / 2f
        val dx = pos.x - half
        val dy = pos.y - sizePx.height / 2f
        var angle = Math.toDegrees(atan2(dx.toDouble(), -dy.toDouble()))
        if (angle < 0) angle += 360.0
        if (mode == PickerMode.HOUR) {
            val idx = (angle / 30.0).roundToInt() % 12
            val h = if (use24Hour) {
                val inner = hypot(dx, dy) < half * INNER_THRESHOLD
                if (inner) (if (idx == 0) 0 else idx + 12) else (if (idx == 0) 12 else idx)
            } else {
                if (idx == 0) 12 else idx
            }
            onHourSelected(h)
            if (isTap) onHourPicked()
        } else {
            onMinuteSelected((angle / 6.0).roundToInt() % 60)
        }
    }
    val currentHandle by rememberUpdatedState(handle)
    val currentOnHourPicked by rememberUpdatedState(onHourPicked)

    Canvas(
        modifier = Modifier
            .size(280.dp)
            .onSizeChanged { sizePx = it }
            .pointerInput(mode, use24Hour) {
                detectTapGestures(onTap = { currentHandle(it, true) })
            }
            .pointerInput(mode, use24Hour) {
                detectDragGestures(
                    onDragStart = { currentHandle(it, false) },
                    onDragEnd = { if (mode == PickerMode.HOUR) currentOnHourPicked() },
                    onDrag = { change, _ ->
                        change.consume()
                        currentHandle(change.position, false)
                    }
                )
            }
    ) {
        val r = size.minDimension / 2f
        val center = Offset(r, r)
        val outerR = r * 0.80f
        val innerR = r * 0.52f
        val bubbleR = 20.dp.toPx()

        drawCircle(color = Wb.Surface, radius = r, center = center)

        val selectedInner = use24Hour && mode == PickerMode.HOUR && (hour == 0 || hour > 12)
        val selectedIdx = if (mode == PickerMode.HOUR) hour % 12 else minute / 5
        val selectedAngle = if (mode == PickerMode.HOUR) (hour % 12) * 30.0 else minute * 6.0
        val selectedRadius = if (selectedInner) innerR else outerR
        val sel = center + polar(selectedRadius, selectedAngle)

        drawLine(Wb.Accent, center, sel, strokeWidth = 2.dp.toPx(), cap = StrokeCap.Round)
        drawCircle(Wb.Accent, radius = 4.dp.toPx(), center = center)
        drawCircle(Wb.Accent, radius = bubbleR, center = sel)
        val offFive = mode == PickerMode.MINUTE && minute % 5 != 0
        if (offFive) drawCircle(Wb.OnAccent, radius = 3.dp.toPx(), center = sel)

        fun label(text: String, at: Offset, highlighted: Boolean, fontSize: Int) {
            val layout = measurer.measure(
                text,
                TextStyle(fontSize = fontSize.sp, color = if (highlighted) Wb.OnAccent else Wb.Text)
            )
            drawText(
                layout,
                topLeft = Offset(at.x - layout.size.width / 2f, at.y - layout.size.height / 2f)
            )
        }

        for (i in 0 until 12) {
            val angle = i * 30.0
            if (mode == PickerMode.HOUR) {
                val outerText = (if (i == 0) 12 else i).toString()
                label(outerText, center + polar(outerR, angle), highlighted = !selectedInner && selectedIdx == i, fontSize = 16)
                if (use24Hour) {
                    val innerText = (if (i == 0) 0 else i + 12).toString().padStart(2, '0')
                    label(innerText, center + polar(innerR, angle), highlighted = selectedInner && selectedIdx == i, fontSize = 14)
                }
            } else {
                label(
                    (i * 5).toString().padStart(2, '0'),
                    center + polar(outerR, angle),
                    highlighted = !offFive && minute == i * 5,
                    fontSize = 16
                )
            }
        }
    }
}

private const val INNER_THRESHOLD = 0.66f

private fun polar(radius: Float, degrees: Double): Offset {
    val rad = Math.toRadians(degrees)
    return Offset((radius * sin(rad)).toFloat(), (-radius * cos(rad)).toFloat())
}
