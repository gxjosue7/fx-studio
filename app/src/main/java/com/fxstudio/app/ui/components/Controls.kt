package com.fxstudio.app.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.fxstudio.app.ui.theme.Fx
import kotlin.math.cos
import kotlin.math.log10
import kotlin.math.sin

/** Rotary knob: vertical drag to change, double-tap to reset. [value] is normalised 0..1. */
@Composable
fun Knob(
    value: Float,
    onChange: (Float) -> Unit,
    label: String,
    valueText: String,
    color: Color,
    modifier: Modifier = Modifier,
    diameter: Dp = 64.dp,
    onReset: (() -> Unit)? = null,
) {
    val current by rememberUpdatedState(value)
    val change by rememberUpdatedState(onChange)
    var accum by remember { mutableFloatStateOf(0f) }
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Canvas(
            Modifier
                .size(diameter)
                .pointerInput(Unit) {
                    detectDragGestures(onDragStart = { accum = current }) { change2, drag ->
                        change2.consume()
                        accum = (accum - drag.y / (size.height * 3.2f) + drag.x / (size.width * 6f)).coerceIn(0f, 1f)
                        change(accum)
                    }
                }
                .pointerInput(onReset) { detectTapGestures(onDoubleTap = { onReset?.invoke() }) },
        ) {
            val stroke = this.size.minDimension * 0.09f
            val pad = stroke * 1.2f
            val arcSize = Size(this.size.width - 2 * pad, this.size.height - 2 * pad)
            val topLeft = Offset(pad, pad)
            drawArc(Fx.Line, 135f, 270f, false, topLeft, arcSize, style = Stroke(stroke, cap = StrokeCap.Round))
            drawArc(
                Brush.sweepGradient(listOf(color.copy(alpha = 0.55f), color, color)),
                135f, 270f * value.coerceIn(0f, 1f), false, topLeft, arcSize, style = Stroke(stroke, cap = StrokeCap.Round),
            )
            val r = this.size.minDimension / 2f - pad * 2.2f
            drawCircle(Brush.radialGradient(listOf(Fx.Panel3, Fx.Panel)), r, center)
            drawCircle(Fx.Line, r, center, style = Stroke(1.5f))
            val ang = Math.toRadians((135.0 + 270.0 * value.coerceIn(0f, 1f)))
            val p1 = Offset(center.x + (r * 0.35f) * cos(ang).toFloat(), center.y + (r * 0.35f) * sin(ang).toFloat())
            val p2 = Offset(center.x + (r * 0.85f) * cos(ang).toFloat(), center.y + (r * 0.85f) * sin(ang).toFloat())
            drawLine(Color.White, p1, p2, strokeWidth = stroke * 0.55f, cap = StrokeCap.Round)
        }
        Text(valueText, color = Fx.Text, fontFamily = Fx.Mono, fontSize = 11.sp, maxLines = 1)
        Text(label.uppercase(), color = Fx.TextDim, style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** Thin horizontal slider with a glowing fill. [value] normalised 0..1. */
@Composable
fun FxSlider(
    value: Float,
    onChange: (Float) -> Unit,
    label: String,
    valueText: String,
    color: Color = Fx.Electric,
    modifier: Modifier = Modifier,
    onReset: (() -> Unit)? = null,
) {
    val change by rememberUpdatedState(onChange)
    Column(modifier) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(label.uppercase(), color = Fx.TextDim, style = MaterialTheme.typography.labelSmall, modifier = Modifier.weight(1f))
            Text(valueText, color = Fx.Text, fontFamily = Fx.Mono, fontSize = 11.sp)
        }
        Spacer(Modifier.height(6.dp))
        Box(
            Modifier
                .fillMaxWidth()
                .height(26.dp)
                .testTag("fxslider")
                .pointerInput(Unit) {
                    detectTapGestures(
                        onTap = { o -> change((o.x / size.width).coerceIn(0f, 1f)) },
                        onDoubleTap = { onReset?.invoke() },
                    )
                }
                .pointerInput(Unit) {
                    // Horizontal drags only: a vertical gesture that starts on the slider belongs to the
                    // scrolling screen (it used to change the value while the user was just scrolling).
                    detectHorizontalDragGestures { c, _ -> c.consume(); change((c.position.x / size.width).coerceIn(0f, 1f)) }
                },
            contentAlignment = Alignment.CenterStart,
        ) {
            Canvas(Modifier.fillMaxWidth().height(26.dp)) {
                val h = 6.dp.toPx()
                val y = size.height / 2
                drawRoundRect(Fx.Line, Offset(0f, y - h / 2), Size(size.width, h), androidx.compose.ui.geometry.CornerRadius(h, h))
                val w = size.width * value.coerceIn(0f, 1f)
                drawRoundRect(
                    Brush.horizontalGradient(listOf(color.copy(alpha = 0.5f), color)), Offset(0f, y - h / 2), Size(w, h),
                    androidx.compose.ui.geometry.CornerRadius(h, h),
                )
                drawCircle(Color.White, 8.dp.toPx(), Offset(w.coerceIn(8.dp.toPx(), size.width - 8.dp.toPx()), y))
                drawCircle(color, 4.dp.toPx(), Offset(w.coerceIn(8.dp.toPx(), size.width - 8.dp.toPx()), y))
            }
        }
    }
}

@Composable
fun Led(on: Boolean, color: Color = Fx.Green, pulsing: Boolean = false, size: Dp = 8.dp) {
    // Only pulsing LEDs own an infinite animation: idle LEDs must not keep the UI redrawing (battery).
    if (on && pulsing) PulsingLed(color, size) else LedDot(if (on) color else Fx.Line, on, size)
}

@Composable
private fun PulsingLed(color: Color, size: Dp) {
    val t = rememberInfiniteTransition(label = "led")
    val a by t.animateFloat(0.35f, 1f, infiniteRepeatable(tween(520), RepeatMode.Reverse), label = "ledA")
    LedDot(color.copy(alpha = a), true, size)
}

@Composable
private fun LedDot(c: Color, lit: Boolean, size: Dp) {
    Box(
        Modifier
            .size(size)
            .clip(CircleShape)
            .background(if (lit) Brush.radialGradient(listOf(Color.White.copy(alpha = 0.7f), c)) else Brush.radialGradient(listOf(c, c))),
    )
}

/** Peak meter (linear amplitude input), coloured green → amber → red. */
@Composable
fun PeakMeter(peak: Float, label: String, modifier: Modifier = Modifier) {
    val db = 20f * log10(peak.coerceAtLeast(1e-5f))
    val norm = ((db + 60f) / 60f).coerceIn(0f, 1f)
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        Text(label, color = Fx.TextDim, style = MaterialTheme.typography.labelSmall, modifier = Modifier.width(26.dp))
        Canvas(Modifier.weight(1f).height(8.dp)) {
            drawRoundRect(Fx.Panel3, cornerRadius = androidx.compose.ui.geometry.CornerRadius(4f, 4f))
            drawRoundRect(
                Brush.horizontalGradient(0f to Fx.Green, 0.7f to Fx.Green, 0.86f to Fx.Amber, 1f to Fx.Red, startX = 0f, endX = size.width),
                size = Size(size.width * norm, size.height), cornerRadius = androidx.compose.ui.geometry.CornerRadius(4f, 4f),
            )
        }
        Text(if (db < -59f) " -∞" else "%4.0f".format(db), color = Fx.TextDim, fontFamily = Fx.Mono, fontSize = 10.sp, modifier = Modifier.width(34.dp), textAlign = TextAlign.End)
    }
}

/** Hardware-style push button with glow when active. */
@Composable
fun GlowButton(
    text: String,
    active: Boolean,
    color: Color,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    onClick: () -> Unit,
) {
    val bg by animateColorAsState(if (active) color.copy(alpha = 0.22f) else Fx.Panel2, label = "gbBg")
    val border by animateColorAsState(if (active) color else Fx.Line, label = "gbBorder")
    Row(
        modifier
            .clip(RoundedCornerShape(12.dp))
            .background(bg)
            .border(1.dp, border, RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        if (icon != null) {
            Icon(icon, null, tint = if (active) color else Fx.TextDim, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
        }
        Text(text, color = if (active) Color.White else Fx.Text, fontWeight = FontWeight.Bold, fontSize = 12.sp, letterSpacing = 0.6.sp,
            maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
fun Panel(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Box(
        modifier
            .clip(RoundedCornerShape(16.dp))
            .background(Brush.verticalGradient(listOf(Fx.Panel2, Fx.Panel)))
            .border(1.dp, Fx.Line, RoundedCornerShape(16.dp))
            .padding(12.dp),
    ) { content() }
}

@Composable
fun SectionLabel(text: String, modifier: Modifier = Modifier, trailing: @Composable (() -> Unit)? = null) {
    Row(modifier.fillMaxWidth().padding(top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(text.uppercase(), color = Fx.TextDim, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
        trailing?.invoke()
    }
}

@Composable
fun StatusChip(text: String, color: Color, icon: ImageVector? = null, modifier: Modifier = Modifier, onClick: (() -> Unit)? = null) {
    Row(
        modifier
            .clip(RoundedCornerShape(50))
            .background(color.copy(alpha = 0.12f))
            .border(1.dp, color.copy(alpha = 0.45f), RoundedCornerShape(50))
            .let { if (onClick != null) it.clickable(onClick = onClick) else it }
            .padding(horizontal = 10.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) {
            Icon(icon, null, tint = color, modifier = Modifier.size(14.dp))
            Spacer(Modifier.width(5.dp))
        }
        Text(text, color = Fx.Text, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}
