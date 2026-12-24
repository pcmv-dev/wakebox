package com.wakebox.app.ui.ringing

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.wakebox.app.ui.theme.Wb

/** Text whose changed characters roll upwards. Equal-width digits keep the rest still. */
@Composable
fun RollingText(text: String, style: TextStyle, color: Color, modifier: Modifier = Modifier) {
    val digits = style.copy(fontFeatureSettings = "tnum", color = color)
    // Read out as one value, not character by character.
    Row(modifier = modifier.clearAndSetSemantics { contentDescription = text }) {
        text.forEachIndexed { index, char ->
            AnimatedContent(
                targetState = char,
                transitionSpec = {
                    (slideInVertically(tween(300)) { it / 2 } + fadeIn(tween(300))) togetherWith
                        (slideOutVertically(tween(300)) { -it / 2 } + fadeOut(tween(200)))
                },
                label = "char$index"
            ) { Text(it.toString(), style = digits) }
        }
    }
}

/** The note icon, with rings spreading from it while the alarm is making noise. */
@Composable
fun PulsingNote(active: Boolean) {
    Box(contentAlignment = Alignment.Center, modifier = Modifier.size(96.dp)) {
        if (active) {
            val transition = rememberInfiniteTransition(label = "pulse")
            val progress by transition.animateFloat(
                initialValue = 0f,
                targetValue = 1f,
                animationSpec = infiniteRepeatable(tween(2_000, easing = LinearEasing), RepeatMode.Restart),
                label = "progress"
            )
            Canvas(Modifier.size(96.dp)) {
                // Two rings, half a cycle apart. Reading progress here redraws without recomposing.
                for (offset in listOf(0f, 0.5f)) {
                    val p = (progress + offset) % 1f
                    drawCircle(Wb.Accent, radius = size.minDimension / 2f * (0.35f + 0.65f * p), alpha = 0.3f * (1f - p))
                }
            }
        }
        Text("♪", color = Wb.Text, fontSize = 32.sp)
    }
}
