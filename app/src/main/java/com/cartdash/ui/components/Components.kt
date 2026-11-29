package com.cartdash.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.PowerSettingsNew
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.cartdash.ui.theme.Dash
import com.cartdash.wled.Rgbw
import kotlin.math.roundToInt

@Composable
fun DashCard(
    modifier: Modifier = Modifier,
    highlight: Color? = null,
    onClick: (() -> Unit)? = null,
    contentPadding: Dp = 18.dp,
    content: @Composable ColumnScope.() -> Unit,
) {
    val c = Dash.colors
    val border = highlight?.copy(alpha = 0.55f) ?: c.outline
    Surface(
        modifier = modifier.then(if (onClick != null) Modifier.clip(RoundedCornerShape(24.dp)).clickable { onClick() } else Modifier),
        shape = RoundedCornerShape(24.dp),
        color = c.surface,
        border = BorderStroke(1.dp, border),
    ) {
        Column(Modifier.padding(contentPadding), content = content)
    }
}

@Composable
fun SectionLabel(text: String, modifier: Modifier = Modifier) {
    Text(text.uppercase(), modifier = modifier, color = Dash.colors.textDim, style = androidx.compose.material3.MaterialTheme.typography.labelMedium)
}

@Composable
fun StatusPill(text: String, color: Color, pulse: Boolean = false, onClick: (() -> Unit)? = null) {
    val c = Dash.colors
    val alpha = if (pulse && Dash.animations) {
        val t = rememberInfiniteTransition(label = "pulse")
        t.animateFloat(0.35f, 1f, infiniteRepeatable(tween(800), RepeatMode.Reverse), label = "a").value
    } else 1f
    Row(
        Modifier
            .clip(RoundedCornerShape(50))
            .background(c.surfaceHigh)
            .then(if (onClick != null) Modifier.clickable { onClick() } else Modifier)
            .padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(9.dp).clip(CircleShape).background(color.copy(alpha = alpha)))
        Spacer(Modifier.width(8.dp))
        Text(text, color = c.text, style = androidx.compose.material3.MaterialTheme.typography.labelLarge, maxLines = 1)
    }
}

/** Round power button with a glow when on. */
@Composable
fun PowerButton(on: Boolean, onToggle: () -> Unit, size: Dp = 56.dp, accent: Color = Dash.colors.accent, enabled: Boolean = true) {
    val c = Dash.colors
    val bg by animateColorAsState(if (on) accent else c.surfaceHigh, label = "pbg")
    val fg = if (on) Color.Black else c.textDim
    Box(
        Modifier
            .size(size)
            .shadow(if (on) 18.dp else 0.dp, CircleShape, ambientColor = accent, spotColor = accent)
            .clip(CircleShape)
            .background(if (enabled) bg else c.surfaceHigh.copy(alpha = 0.5f))
            .border(1.dp, if (on) accent else c.outline, CircleShape)
            .clickable(enabled = enabled) { onToggle() },
        contentAlignment = Alignment.Center,
    ) {
        Icon(Icons.Filled.PowerSettingsNew, contentDescription = if (on) "Turn off" else "Turn on", tint = fg, modifier = Modifier.size(size * 0.5f))
    }
}

/**
 * 0..255 slider that keeps its own value while dragging (so the thumb never jumps back while
 * WLED catches up) and shows the controller-reported value otherwise.
 */
@Composable
fun DashSlider(
    value: Int,
    onChange: (Int) -> Unit,
    modifier: Modifier = Modifier,
    range: IntRange = 0..255,
    enabled: Boolean = true,
    accent: Color = Dash.colors.accent,
    onFinished: (() -> Unit)? = null,
) {
    var dragging by remember { mutableStateOf(false) }
    var local by remember { mutableFloatStateOf(value.toFloat()) }
    LaunchedEffect(value) { if (!dragging) local = value.toFloat() }
    Slider(
        value = local,
        onValueChange = {
            dragging = true
            local = it
            onChange(it.roundToInt())
        },
        onValueChangeFinished = {
            dragging = false
            onFinished?.invoke()
        },
        valueRange = range.first.toFloat()..range.last.toFloat(),
        enabled = enabled,
        modifier = modifier,
        colors = SliderDefaults.colors(
            thumbColor = accent,
            activeTrackColor = accent,
            inactiveTrackColor = Dash.colors.outline,
            disabledThumbColor = Dash.colors.textDim,
            disabledActiveTrackColor = Dash.colors.textDim.copy(alpha = 0.4f),
        ),
    )
}

@Composable
fun LabeledSlider(
    label: String,
    value: Int,
    onChange: (Int) -> Unit,
    modifier: Modifier = Modifier,
    range: IntRange = 0..255,
    format: (Int) -> String = { "${(it * 100 / range.last.coerceAtLeast(1))}%" },
    enabled: Boolean = true,
    accent: Color = Dash.colors.accent,
) {
    var shown by remember { mutableStateOf(value) }
    LaunchedEffect(value) { shown = value }
    Column(modifier) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(label, color = Dash.colors.textDim, style = androidx.compose.material3.MaterialTheme.typography.labelLarge)
            Text(format(shown), color = Dash.colors.text, style = androidx.compose.material3.MaterialTheme.typography.labelLarge)
        }
        DashSlider(value, { shown = it; onChange(it) }, Modifier.fillMaxWidth(), range, enabled, accent)
    }
}

/** Button + menu for choosing among (id, name) options, e.g. WLED effects or palettes. */
@Composable
fun SelectorDropdown(
    label: String,
    options: List<Pair<Int, String>>,
    selectedId: Int?,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    var open by remember { mutableStateOf(false) }
    val c = Dash.colors
    val current = options.firstOrNull { it.first == selectedId }?.second ?: if (selectedId != null) "#$selectedId" else "—"
    Box(modifier) {
        Row(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .background(c.surfaceHigh)
                .border(1.dp, c.outline, RoundedCornerShape(14.dp))
                .clickable(enabled = enabled && options.isNotEmpty()) { open = true }
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(label, color = c.textDim, style = androidx.compose.material3.MaterialTheme.typography.labelMedium)
                Text(current, color = if (enabled) c.text else c.textDim, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    style = androidx.compose.material3.MaterialTheme.typography.titleMedium)
            }
            Icon(Icons.Filled.ArrowDropDown, null, tint = c.textDim)
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }, modifier = Modifier.heightIn(max = 420.dp)) {
            options.forEach { (id, name) ->
                DropdownMenuItem(
                    text = { Text(name, fontWeight = if (id == selectedId) FontWeight.Bold else FontWeight.Normal, color = if (id == selectedId) c.accent else c.text) },
                    onClick = { open = false; onSelect(id) },
                )
            }
        }
    }
}

/** Hue bar + saturation + white-channel controls producing an RGBW color. */
@Composable
fun RgbwPicker(color: Rgbw, onChange: (Rgbw) -> Unit, showWhite: Boolean = true, modifier: Modifier = Modifier) {
    val hsv = remember(color.r, color.g, color.b) {
        FloatArray(3).also { android.graphics.Color.RGBToHSV(color.r, color.g, color.b, it) }
    }
    var hue by remember { mutableFloatStateOf(hsv[0]) }
    var sat by remember { mutableFloatStateOf(if (color.r + color.g + color.b == 0) 1f else hsv[1]) }
    var value by remember { mutableFloatStateOf(if (color.r + color.g + color.b == 0) 0f else hsv[2]) }
    var white by remember { mutableFloatStateOf(color.w.toFloat()) }

    fun emit() {
        val argb = android.graphics.Color.HSVToColor(floatArrayOf(hue, sat, value))
        onChange(Rgbw.fromArgb(argb, white.roundToInt()))
    }

    val c = Dash.colors
    Column(modifier, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        // Hue bar
        val hueColors = remember { (0..6).map { Color.hsv(it * 60f % 360f, 1f, 1f) } }
        Box(
            Modifier
                .fillMaxWidth()
                .height(40.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(Brush.horizontalGradient(hueColors))
                .pointerInput(Unit) {
                    detectTapGestures { o -> hue = (o.x / size.width * 360f).coerceIn(0f, 359.9f); if (value == 0f) value = 1f; emit() }
                }
                .pointerInput(Unit) {
                    detectDragGestures { change, _ ->
                        hue = (change.position.x / size.width * 360f).coerceIn(0f, 359.9f); if (value == 0f) value = 1f; emit()
                    }
                },
        ) {
            Canvas(Modifier.matchParentSizeCompat()) {
                val x = hue / 360f * size.width
                drawCircle(Color.White, radius = size.height * 0.42f, center = Offset(x, size.height / 2), style = androidx.compose.ui.graphics.drawscope.Stroke(4f))
            }
        }
        // Quick swatches
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(
                Rgbw(255, 0, 0), Rgbw(255, 90, 0), Rgbw(255, 200, 0), Rgbw(0, 255, 60), Rgbw(0, 220, 255),
                Rgbw(0, 60, 255), Rgbw(140, 0, 255), Rgbw(255, 0, 160), Rgbw(0, 0, 0, 255), Rgbw(0, 0, 0, 0),
            ).forEach { sw ->
                Box(
                    Modifier
                        .size(34.dp)
                        .clip(CircleShape)
                        .background(if (sw == Rgbw.BLACK) Color.Black else Color(sw.displayArgb))
                        .border(1.dp, c.outline, CircleShape)
                        .clickable {
                            val hs = FloatArray(3)
                            android.graphics.Color.RGBToHSV(sw.r, sw.g, sw.b, hs)
                            hue = hs[0]; sat = hs[1]; value = hs[2]; white = sw.w.toFloat()
                            onChange(sw)
                        },
                )
            }
        }
        LabeledSlider("Saturation", (sat * 100).roundToInt(), { sat = it / 100f; emit() }, range = 0..100, format = { "$it%" })
        LabeledSlider("Color level", (value * 100).roundToInt(), { value = it / 100f; emit() }, range = 0..100, format = { "$it%" })
        if (showWhite) LabeledSlider("White channel (W)", white.roundToInt(), { white = it.toFloat(); emit() })
    }
}

private fun Modifier.matchParentSizeCompat(): Modifier = this.then(Modifier.fillMaxWidth().height(40.dp))
