package com.wakebox.app.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.wakebox.app.ui.theme.Wb

@Composable
fun WbCard(
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    container: Color = Wb.Surface,
    content: @Composable ColumnScope.() -> Unit
) {
    val base = modifier
        .fillMaxWidth()
        .clip(RoundedCornerShape(20.dp))
        .background(container)
    val withClick = if (onClick != null) base.clickable(onClick = onClick) else base
    Column(modifier = withClick.padding(horizontal = 16.dp, vertical = 14.dp), content = content)
}

@Composable
fun WbSwitch(checked: Boolean, onChange: (Boolean) -> Unit, enabled: Boolean = true) {
    Switch(
        checked = checked,
        onCheckedChange = onChange,
        enabled = enabled,
        colors = SwitchDefaults.colors(
            checkedThumbColor = Wb.OnAccent,
            checkedTrackColor = Wb.Accent,
            checkedBorderColor = Color.Transparent,
            uncheckedThumbColor = Wb.TextSecondary,
            uncheckedTrackColor = Wb.SwitchOff,
            uncheckedBorderColor = Color.Transparent
        )
    )
}

@Composable
fun SwitchRow(
    title: String,
    checked: Boolean,
    onChange: (Boolean) -> Unit,
    subtitle: String? = null,
    enabled: Boolean = true
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 6.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
            Text(title, color = Wb.Text, fontSize = 15.sp)
            if (subtitle != null) {
                Text(subtitle, color = Wb.TextSecondary, fontSize = 12.sp)
            }
        }
        WbSwitch(checked = checked, onChange = onChange, enabled = enabled)
    }
}

@Composable
fun WbChip(text: String, accent: Boolean = false) {
    Text(
        text = text,
        fontSize = 11.sp,
        color = if (accent) Wb.Accent else Color(0xFFC9C9D2),
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .background(if (accent) Wb.AccentContainer else Wb.SurfaceHigh)
            .padding(horizontal = 8.dp, vertical = 3.dp)
    )
}

@Composable
fun SectionLabel(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text,
        color = Wb.TextSecondary,
        fontSize = 13.sp,
        modifier = modifier.padding(top = 10.dp, bottom = 6.dp)
    )
}

@Composable
fun PageTitle(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text,
        color = Wb.Text,
        fontSize = 28.sp,
        fontWeight = FontWeight.Medium,
        modifier = modifier
    )
}

@Composable
fun PrimaryButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true) {
    Button(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier,
        colors = ButtonDefaults.buttonColors(
            containerColor = Wb.Accent,
            contentColor = Wb.OnAccent,
            disabledContainerColor = Wb.SurfaceHigh,
            disabledContentColor = Wb.TextSecondary
        )
    ) { Text(text) }
}

@Composable
fun TonalButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true) {
    Button(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier,
        colors = ButtonDefaults.buttonColors(
            containerColor = Wb.AccentContainer,
            contentColor = Wb.Accent,
            disabledContainerColor = Wb.SurfaceHigh,
            disabledContentColor = Wb.TextSecondary
        )
    ) { Text(text) }
}

@Composable
fun WbTextField(
    label: String,
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    visualTransformation: VisualTransformation = VisualTransformation.None,
    trailingIcon: @Composable (() -> Unit)? = null,
    supportingText: String? = null,
    placeholder: String? = null
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = { Text(label) },
        placeholder = placeholder?.let { { Text(it, color = Wb.Outline) } },
        supportingText = supportingText?.let { { Text(it) } },
        singleLine = true,
        keyboardOptions = keyboardOptions,
        visualTransformation = visualTransformation,
        trailingIcon = trailingIcon,
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        colors = OutlinedTextFieldDefaults.colors(
            focusedBorderColor = Wb.Accent,
            unfocusedBorderColor = Wb.Outline,
            focusedLabelColor = Wb.Accent,
            unfocusedLabelColor = Wb.TextSecondary,
            focusedTextColor = Wb.Text,
            unfocusedTextColor = Wb.Text,
            cursorColor = Wb.Accent,
            focusedSupportingTextColor = Wb.TextSecondary,
            unfocusedSupportingTextColor = Wb.TextSecondary
        )
    )
}

@Composable
fun OptionCard(
    title: String,
    subtitle: String?,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val shape = RoundedCornerShape(14.dp)
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .background(if (selected) Wb.SelectedCard else Color.Transparent)
            .border(1.5.dp, if (selected) Wb.Accent else Wb.OutlineSoft, shape)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        RadioButton(
            selected = selected,
            onClick = null,
            colors = RadioButtonDefaults.colors(
                selectedColor = Wb.Accent,
                unselectedColor = Wb.TextSecondary
            )
        )
        Spacer(Modifier.width(12.dp))
        Column {
            Text(title, color = Wb.Text, fontSize = 14.sp, fontWeight = FontWeight.Medium)
            if (subtitle != null) {
                Text(subtitle, color = Wb.TextSecondary, fontSize = 12.sp)
            }
        }
    }
}

@Composable
fun Stepper(
    label: String,
    value: Int,
    range: IntRange,
    suffix: String,
    onChange: (Int) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, color = Wb.Text, fontSize = 15.sp, modifier = Modifier.weight(1f))
        StepButton("−", enabled = value > range.first) { onChange(value - 1) }
        Text(
            text = "$value $suffix",
            color = Wb.Text,
            fontSize = 15.sp,
            textAlign = TextAlign.Center,
            modifier = Modifier.width(72.dp)
        )
        StepButton("+", enabled = value < range.last) { onChange(value + 1) }
    }
}

@Composable
private fun StepButton(symbol: String, enabled: Boolean, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .size(36.dp)
            .clip(CircleShape)
            .background(Wb.SurfaceHigh)
            .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Text(symbol, color = if (enabled) Wb.Accent else Wb.Outline, fontSize = 20.sp)
    }
}

@Composable
fun BackTitleBar(title: String, onBack: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        IconButton(onClick = onBack) {
            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", tint = Wb.Text)
        }
        Text(title, color = Wb.Text, fontSize = 22.sp, fontWeight = FontWeight.Medium)
    }
}

/** Simple stopwatch glyph (material-icons-extended is not a dependency). */
@Composable
fun TimerGlyph(modifier: Modifier = Modifier, color: Color = Wb.Text, size: Dp = 24.dp) {
    Canvas(modifier = modifier.size(size)) {
        val w = this.size.minDimension
        val stroke = w * 0.09f
        val center = Offset(w / 2f, w * 0.57f)
        val r = w * 0.34f
        drawCircle(color = color, radius = r, center = center, style = Stroke(width = stroke))
        drawLine(color, center, Offset(center.x + r * 0.45f, center.y - r * 0.45f), stroke, StrokeCap.Round)
        drawLine(color, Offset(w * 0.40f, w * 0.10f), Offset(w * 0.60f, w * 0.10f), stroke, StrokeCap.Round)
        drawLine(color, Offset(w * 0.50f, w * 0.10f), Offset(w * 0.50f, center.y - r), stroke, StrokeCap.Round)
    }
}

/** Simple alarm-clock glyph (material-icons-extended is not a dependency). */
@Composable
fun AlarmGlyph(modifier: Modifier = Modifier, color: Color = Wb.Text, size: Dp = 24.dp) {
    Canvas(modifier = modifier.size(size)) {
        val w = this.size.minDimension
        val stroke = w * 0.09f
        val center = Offset(w / 2f, w * 0.55f)
        val r = w * 0.33f
        drawCircle(color = color, radius = r, center = center, style = Stroke(width = stroke))
        drawLine(color, center, Offset(center.x, center.y - r * 0.6f), stroke, StrokeCap.Round)
        drawLine(color, center, Offset(center.x + r * 0.45f, center.y + r * 0.2f), stroke, StrokeCap.Round)
        drawLine(color, Offset(w * 0.12f, w * 0.30f), Offset(w * 0.28f, w * 0.12f), stroke, StrokeCap.Round)
        drawLine(color, Offset(w * 0.88f, w * 0.30f), Offset(w * 0.72f, w * 0.12f), stroke, StrokeCap.Round)
    }
}
