package com.wakebox.app.ui.ringing

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.wakebox.app.ui.components.AlarmGlyph
import com.wakebox.app.ui.theme.Wb
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

private const val TRIGGER_FRACTION = 0.12f

/**
 * Google-clock style pill: drag the thumb to the left end to snooze or to the right end to stop.
 * Releasing early springs back to the middle. Both actions are also exposed as accessibility actions.
 */
@Composable
fun SlideToActPill(
    onSnooze: () -> Unit,
    onStop: () -> Unit,
    modifier: Modifier = Modifier
) {
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val fraction = remember { Animatable(0.5f) }
    var fired by remember { mutableStateOf(false) }

    LaunchedEffect(fired) {
        if (fired) {
            delay(2_000L)
            fired = false
            fraction.animateTo(0.5f, spring(stiffness = Spring.StiffnessMedium))
        }
    }

    val thumbWidth = 96.dp
    val inset = 8.dp
    val trackHeight = 72.dp

    BoxWithConstraints(
        modifier = modifier
            .fillMaxWidth()
            .height(trackHeight)
            .clip(CircleShape)
            .background(Wb.RingTrack)
            .semantics {
                customActions = listOf(
                    CustomAccessibilityAction("Snooze") { onSnooze(); true },
                    CustomAccessibilityAction("Stop alarm") { onStop(); true }
                )
            }
    ) {
        val trackPx = with(density) { maxWidth.toPx() }
        val thumbPx = with(density) { thumbWidth.toPx() }
        val insetPx = with(density) { inset.toPx() }
        val travelPx = (trackPx - thumbPx - insetPx * 2f).coerceAtLeast(1f)

        val thumbLeft = insetPx + fraction.value * travelPx
        val thumbCenter = thumbLeft + thumbPx / 2f

        val trailStart = if (fraction.value <= 0.5f) 0f else thumbCenter
        val trailEnd = if (fraction.value <= 0.5f) thumbCenter else trackPx
        Box(
            modifier = Modifier
                .offset { IntOffset(trailStart.roundToInt(), 0) }
                .width(with(density) { (trailEnd - trailStart).coerceAtLeast(0f).toDp() })
                .fillMaxHeight()
                .clip(CircleShape)
                .background(Wb.RingTrail)
        )

        Text(
            text = "Snooze",
            color = Wb.RingLabel,
            fontSize = 16.sp,
            modifier = Modifier
                .align(Alignment.CenterStart)
                .padding(start = 28.dp)
                .graphicsLayer { alpha = (fraction.value * 2.4f).coerceIn(0f, 1f) }
        )
        Text(
            text = "Stop",
            color = Wb.RingLabel,
            fontSize = 16.sp,
            modifier = Modifier
                .align(Alignment.CenterEnd)
                .padding(end = 28.dp)
                .graphicsLayer { alpha = ((1f - fraction.value) * 2.4f).coerceIn(0f, 1f) }
        )

        Box(
            modifier = Modifier
                .offset { IntOffset(thumbLeft.roundToInt(), insetPx.roundToInt()) }
                .size(width = thumbWidth, height = trackHeight - inset * 2)
                .clip(CircleShape)
                .background(Wb.RingThumb)
                .pointerInput(travelPx) {
                    detectHorizontalDragGestures(
                        onDragEnd = {
                            val f = fraction.value
                            when {
                                fired -> Unit
                                f <= TRIGGER_FRACTION -> { fired = true; onSnooze() }
                                f >= 1f - TRIGGER_FRACTION -> { fired = true; onStop() }
                                else -> scope.launch { fraction.animateTo(0.5f, spring()) }
                            }
                        },
                        onDragCancel = {
                            scope.launch { fraction.animateTo(0.5f, spring()) }
                        },
                        onHorizontalDrag = { change, dragAmount ->
                            change.consume()
                            if (!fired) {
                                scope.launch {
                                    fraction.snapTo((fraction.value + dragAmount / travelPx).coerceIn(0f, 1f))
                                }
                            }
                        }
                    )
                },
            contentAlignment = Alignment.Center
        ) {
            AlarmGlyph(color = Wb.RingLabel, size = 28.dp)
        }
    }
}
