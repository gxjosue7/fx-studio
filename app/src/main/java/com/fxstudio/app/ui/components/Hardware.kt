package com.fxstudio.app.ui.components

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.runtime.State
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * Hardware look of the DJ controller (1.7): graphite plates, satin metal, rubber, glass and LEDs.
 * Everything is drawn (no image assets), shared by the phone and the desktop app. Components only
 * draw what the caller passes in: levels, positions and lit states always come from the real engine
 * state; nothing here invents a value to animate.
 */
object Hw {
    val Black = Color(0xFF050608)
    val Well = Color(0xFF030405)
    val G0 = Color(0xFF0D0F12)
    val G1 = Color(0xFF15181C)
    val G2 = Color(0xFF1D2025)
    val G3 = Color(0xFF282C33)
    val G4 = Color(0xFF383D46)
    val Steel = Color(0xFF8D94A1)
    val SteelHi = Color(0xFFD9DDE4)
    val Silk = Color(0xFFA3A9B5)
    val SilkDim = Color(0xFF69707D)
    val Orange = Color(0xFFFF8A1F)
    val Green = Color(0xFF3DEB8F)
    val Amber = Color(0xFFFFC53D)
    val Red = Color(0xFFFF4256)
}

/** True when the screen is wide enough for the full-size controller (desktop): shows more silkscreen detail. */
val LocalHwWide = staticCompositionLocalOf { false }

// ============================================================================================ surfaces
/** Satin graphite panel with a bevelled edge, faint brushed grain and (optionally) corner screws. */
fun Modifier.hwPlate(corner: Dp = 8.dp, top: Color = Hw.G2, bottom: Color = Hw.G0, screws: Boolean = false): Modifier = drawWithCache {
    val r = corner.toPx()
    val fill = Brush.verticalGradient(listOf(top, bottom))
    val rim = Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.17f), Color.Transparent, Color.Black.copy(alpha = 0.55f)))
    val grain = Color.White.copy(alpha = 0.013f)
    val w = size.width; val h = size.height
    val sc = 2.6.dp.toPx()
    onDrawBehind {
        drawRoundRect(Color.Black, cornerRadius = CornerRadius(r))
        drawRoundRect(fill, Offset(1f, 1f), Size(w - 2f, h - 2f), CornerRadius(max(0f, r - 1f)))
        var y = 3f
        while (y < h - 3f) { drawLine(grain, Offset(r * 0.6f, y), Offset(w - r * 0.6f, y), 1f); y += 3f }
        drawRoundRect(rim, Offset(1f, 1f), Size(w - 2f, h - 2f), CornerRadius(max(0f, r - 1f)), style = Stroke(1.3f))
        if (screws && w > sc * 10 && h > sc * 10) {
            val m = r * 0.55f + sc
            for (p in listOf(Offset(m, m), Offset(w - m, m), Offset(m, h - m), Offset(w - m, h - m))) drawScrew(p, sc)
        }
    }
}

/** Recessed well (display glass, fader slot, LCD): inner shadow on top, light lip at the bottom. */
fun Modifier.hwWell(corner: Dp = 6.dp): Modifier = drawWithCache {
    val r = corner.toPx()
    val shade = Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.85f), Color.Transparent), endY = size.height * 0.4f)
    val lip = Brush.verticalGradient(listOf(Color.Transparent, Color.White.copy(alpha = 0.11f)), startY = size.height * 0.65f, endY = size.height)
    onDrawBehind {
        drawRoundRect(Hw.Well, cornerRadius = CornerRadius(r))
        drawRoundRect(shade, cornerRadius = CornerRadius(r))
        drawRoundRect(lip, cornerRadius = CornerRadius(r), style = Stroke(1.2f))
    }
}

internal fun DrawScope.drawScrew(c: Offset, r: Float) {
    drawCircle(Color.Black.copy(alpha = 0.6f), r * 1.15f, c + Offset(0f, r * 0.15f))
    drawCircle(Brush.radialGradient(listOf(Hw.G4, Hw.G1), c - Offset(r * 0.3f, r * 0.3f), r * 1.4f), r, c)
    drawLine(Color.Black.copy(alpha = 0.75f), c + Offset(-r * 0.6f, r * 0.2f), c + Offset(r * 0.6f, -r * 0.2f), max(1f, r * 0.3f))
}

/** Silkscreen label printed on the panel. */
@Composable
fun HwLabel(text: String, modifier: Modifier = Modifier, color: Color = Hw.Silk, size: TextUnit = 7.sp) {
    Text(text.uppercase(), modifier, color = color, fontSize = size, fontWeight = FontWeight.SemiBold, letterSpacing = 0.5.sp, maxLines = 1, softWrap = false)
}

// ============================================================================================ press
/**
 * Acts on touch-down (no tap delay: DJ timing) with a guaranteed release callback; [content] gets the
 * pressed state for the physical feedback (the key sinks, the LED flares).
 */
@Composable
fun HwPress(onDown: () -> Unit, onUp: () -> Unit = {}, modifier: Modifier = Modifier, content: @Composable (pressed: Boolean) -> Unit) {
    val down by rememberUpdatedState(onDown)
    val up by rememberUpdatedState(onUp)
    var pressed by remember { mutableStateOf(false) }
    Box(modifier.pointerInput(Unit) {
        awaitEachGesture {
            val d = awaitFirstDown()
            d.consume()
            pressed = true
            down()
            try { waitForUpOrCancellation() } finally { pressed = false; up() }
        }
    }, contentAlignment = Alignment.Center) { content(pressed) }
}

// ============================================================================================ buttons
/**
 * Rectangular rubber/plastic key with a status LED strip. [on] lights the LED and tints the cap;
 * [pressed] sinks it. Draws only: put the label as [content] or pass [text].
 */
fun Modifier.hwKeyFace(color: Color, on: Boolean, pressed: Boolean, corner: Dp = 4.dp): Modifier = drawWithCache {
    val r = corner.toPx()
    val sink = if (pressed) 1.2.dp.toPx() else 0f
    val h = size.height; val w = size.width
    val capTop = if (pressed) Hw.G1 else Hw.G4
    val capBot = if (pressed) Hw.G0 else Hw.G1
    val tint = if (on) color.copy(alpha = 0.20f) else Color.Transparent
    val led = max(2f, 2.2.dp.toPx())
    onDrawBehind {
        drawRoundRect(Color.Black.copy(alpha = 0.7f), Offset(0f, 1.6f), Size(w, h), CornerRadius(r))                   // contact shadow
        drawRoundRect(Color.Black, Offset(0f, sink), Size(w, h - 1.2f), CornerRadius(r))                              // rim
        drawRoundRect(Brush.verticalGradient(listOf(capTop, capBot), startY = sink, endY = h), Offset(1f, sink + 1f), Size(w - 2f, h - 3.4f), CornerRadius(max(0f, r - 1f)))
        if (on) drawRoundRect(tint, Offset(1f, sink + 1f), Size(w - 2f, h - 3.4f), CornerRadius(max(0f, r - 1f)))
        drawRoundRect(Color.White.copy(alpha = if (pressed) 0.04f else 0.14f), Offset(1f, sink + 1f), Size(w - 2f, h - 3.4f), CornerRadius(max(0f, r - 1f)), style = Stroke(1f))
        // LED strip along the top edge
        val lw = w * 0.5f
        val lx = (w - lw) / 2f
        if (on) {
            drawRoundRect(color.copy(alpha = 0.22f), Offset(lx - 3f, sink + 0.5f), Size(lw + 6f, led * 2.2f), CornerRadius(led))
            drawRoundRect(color, Offset(lx, sink + 2f), Size(lw, led), CornerRadius(led / 2))
        } else {
            drawRoundRect(color.copy(alpha = 0.16f), Offset(lx, sink + 2f), Size(lw, led), CornerRadius(led / 2))
        }
    }
}

/** Big round transport button (PLAY / CUE): metal bezel, glowing ring, domed centre. */
@Composable
fun HwRoundButton(color: Color, lit: Boolean, pressed: Boolean, size: Dp, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    val ring by animateFloatAsState(if (lit || pressed) 1f else 0f, tween(if (pressed) 40 else 200), label = "roundRing")
    Box(modifier.size(size), contentAlignment = Alignment.Center) {
        Canvas(Modifier.size(size)) {
            val r = this.size.minDimension / 2f
            val c = center
            drawCircle(Color.Black.copy(alpha = 0.65f), r, c + Offset(0f, r * 0.07f))
            drawCircle(Brush.sweepGradient(
                0f to Color(0xFF4A505B), 0.15f to Color(0xFFA6ACB7), 0.3f to Color(0xFF3A3F49), 0.5f to Color(0xFF7C838F),
                0.65f to Color(0xFF30343C), 0.8f to Color(0xFFAAB0BB), 1f to Color(0xFF4A505B), center = c), r, c)
            val lr = r * 0.88f
            drawCircle(Hw.Well, lr, c)
            val sw = r * 0.10f
            drawCircle(color.copy(alpha = 0.17f + 0.0f), lr - sw / 2f, c, style = Stroke(sw))
            if (ring > 0.01f) {
                drawCircle(color.copy(alpha = 0.22f * ring), lr + sw * 0.2f, c, style = Stroke(sw * 1.9f))
                drawCircle(color.copy(alpha = ring), lr - sw / 2f, c, style = Stroke(sw))
            }
            val dr = r * (if (pressed) 0.70f else 0.74f)
            val top = if (pressed) Hw.G2 else Hw.G4
            drawCircle(Brush.radialGradient(listOf(top, Hw.G0), c - Offset(dr * 0.25f, dr * 0.35f), dr * 1.5f), dr, c)
            drawCircle(Color.White.copy(alpha = if (pressed) 0.05f else 0.16f), dr, c, style = Stroke(1.2f))
        }
        content()
    }
}

// ============================================================================================ pads
/**
 * RGB performance pad: rubber slab with a coloured light guide. [lit] = real state (cue set, loop
 * running, effect active, sample playing); [pressed] = touch feedback (flares fast, fades slowly).
 */
@Composable
fun HwPad(color: Color, lit: Boolean, pressed: Boolean, modifier: Modifier = Modifier, rgbBlink: Boolean = false, content: @Composable () -> Unit) {
    val flash by animateFloatAsState(if (pressed) 1f else 0f, tween(if (pressed) 40 else 260), label = "padFlash")
    val on by animateFloatAsState(if (lit) 1f else 0f, tween(if (lit) 60 else 180), label = "padOn")
    // [rgbBlink]: while the effect behind the pad is really running, the pad blinks red → green → blue (0.9 s per round). Only a
    // blinking pad owns an infinite animation: idle pads cost nothing.
    val phase: State<Float>? = if (rgbBlink) rememberInfiniteTransition(label = "padRgb").animateFloat(0f, 1f, infiniteRepeatable(tween(900, easing = LinearEasing)), label = "padRgbPhase") else null
    Box(modifier.drawWithCache {
        val r = 5.dp.toPx()
        val w = size.width; val h = size.height
        val inset = 2.6.dp.toPx()
        onDrawBehind {
            var color = color
            var k = max(on, flash)
            val ph = phase?.value
            if (ph != null) {
                val seg = (ph * 3f).toInt().coerceIn(0, 2)
                val within = ph * 3f - seg
                color = rgbBlinkColors[seg]
                k = max(k, if (within < 0.72f) 1f else 0.3f)
            }
            val sink = flash * 1.2.dp.toPx()
            // glow around a lit pad (stacked strokes: no blur needed)
            if (k > 0.02f) for (i in 1..3) drawRoundRect(color.copy(alpha = 0.10f * k / i), Offset(-i * 1.6f, -i * 1.6f), Size(w + i * 3.2f, h + i * 3.2f), CornerRadius(r + i * 1.6f), style = Stroke(1.6f))
            drawRoundRect(Color.Black.copy(alpha = 0.7f), Offset(0f, 1.8f), Size(w, h), CornerRadius(r))
            drawRoundRect(Brush.verticalGradient(listOf(Hw.G3, Hw.G0), startY = sink, endY = h), Offset(0f, sink), Size(w, h - 1.5f), CornerRadius(r))
            val gw = w - inset * 2; val gh = h - 1.5f - inset * 2
            val a0 = 0.16f + 0.80f * k
            val a1 = 0.08f + 0.62f * k
            drawRoundRect(Brush.verticalGradient(listOf(color.copy(alpha = a0), color.copy(alpha = a1)), startY = sink, endY = h), Offset(inset, inset + sink), Size(gw, gh), CornerRadius(r - 1.5f))
            if (k > 0.02f) drawRoundRect(Brush.radialGradient(listOf(Color.White.copy(alpha = 0.32f * k), Color.Transparent), Offset(w / 2f, h * 0.42f + sink), max(gw, gh) * 0.62f), Offset(inset, inset + sink), Size(gw, gh), CornerRadius(r - 1.5f))
            drawRoundRect(Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.13f), Color.Transparent), startY = sink, endY = h * 0.55f), Offset(inset, inset + sink), Size(gw, gh * 0.5f), CornerRadius(r - 1.5f))
            drawRoundRect(Color.Black.copy(alpha = 0.55f), Offset(inset, inset + sink), Size(gw, gh), CornerRadius(r - 1.5f), style = Stroke(1f))
            drawRoundRect(color.copy(alpha = 0.42f + 0.5f * k), Offset(inset, inset + sink), Size(gw, gh), CornerRadius(r - 1.5f), style = Stroke(1.2f))
        }
    }, contentAlignment = Alignment.Center) { content() }
}

private val rgbBlinkColors = arrayOf(Color(0xFFFF3B3B), Color(0xFF2EE58C), Color(0xFF3D8BFF))

// ============================================================================================ knob
/**
 * Rotary knob with a satin-metal cap on a knurled rubber skirt, a scale of lit marks around it and a
 * glow ring while it is being turned. Vertical drag (full range over ~150 dp), double tap resets.
 * [value] is normalised 0..1; [bipolar] lights the marks from the centre detent.
 */
@Composable
fun HwKnob(
    label: String, value: Float, bipolar: Boolean, color: Color, onChange: (Float) -> Unit, onReset: () -> Unit,
    size: Dp = 26.dp, tag: String = "dj_knob_$label", labelSize: TextUnit = 7.sp,
) {
    val cur by rememberUpdatedState(value)
    val change by rememberUpdatedState(onChange)
    var acc by remember { mutableFloatStateOf(0f) }
    var dragging by remember { mutableStateOf(false) }
    val glow by animateFloatAsState(if (dragging) 1f else 0f, tween(if (dragging) 50 else 280), label = "knobGlow")
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        if (label.isNotEmpty()) HwLabel(label, size = labelSize)
        Canvas(Modifier.size(size).pointerInput(Unit) {
            detectDragGestures(onDragStart = { acc = cur; dragging = true }, onDragEnd = { dragging = false }, onDragCancel = { dragging = false }) { ch, drag ->
                ch.consume()
                acc = (acc - drag.y / (150.dp.toPx())).coerceIn(0f, 1f)
                change(if (bipolar && abs(acc - 0.5f) < 0.02f) 0.5f else acc)  // centre detent
            }
        }.pointerInput(Unit) { detectTapGestures(onDoubleTap = { onReset() }) }.testTag(tag)) {
            drawKnob(value, bipolar, color, glow)
        }
    }
}

private val knobCap = arrayOf(
    0f to Color(0xFF4B515C), 0.10f to Color(0xFFB0B6C1), 0.22f to Color(0xFF3B404A), 0.40f to Color(0xFF7F8692),
    0.55f to Color(0xFF2F333B), 0.72f to Color(0xFFB8BEC8), 0.86f to Color(0xFF3B404A), 1f to Color(0xFF4B515C),
)

private fun polar(c: Offset, r: Float, deg: Double) = Offset(c.x + r * cos(Math.toRadians(deg)).toFloat(), c.y + r * sin(Math.toRadians(deg)).toFloat())

internal fun DrawScope.drawKnob(value: Float, bipolar: Boolean, color: Color, glow: Float) {
    val s = size.minDimension
    val c = center
    val v = value.coerceIn(0f, 1f)
    // scale marks, lit from the start (or from the centre when bipolar)
    val n = 11
    val lo = if (bipolar) min(v, 0.5f) else 0f
    val hi = if (bipolar) max(v, 0.5f) else v
    val litColor = if (bipolar && v < 0.02f) Hw.Red else color
    for (k in 0 until n) {
        val t = k / (n - 1f)
        val lit = t >= lo - 1e-3f && t <= hi + 1e-3f && !(bipolar && abs(v - 0.5f) < 0.02f && t != 0.5f)
        val deg = 135.0 + 270.0 * t
        val long = bipolar && k == n / 2
        drawLine(if (lit) litColor else Hw.G4, polar(c, s * (if (long) 0.40f else 0.43f), deg), polar(c, s * 0.495f, deg), max(1.2f, s * 0.03f), StrokeCap.Round)
    }
    val rb = s * 0.355f
    drawCircle(Color.Black.copy(alpha = 0.55f), rb * 1.06f, c + Offset(0f, s * 0.035f))
    drawCircle(Color.Black.copy(alpha = 0.25f), rb * 1.16f, c + Offset(0f, s * 0.055f))
    if (glow > 0.01f) drawCircle(color.copy(alpha = 0.34f * glow), rb * 1.2f, c, style = Stroke(max(1.5f, s * 0.035f)))
    // knurled rubber skirt
    drawCircle(Brush.radialGradient(listOf(Hw.G4, Hw.Black), c - Offset(rb * 0.3f, rb * 0.4f), rb * 1.7f), rb, c)
    for (i in 0 until 40) {
        val deg = i * 9.0
        drawLine(if (i % 2 == 0) Color.Black.copy(alpha = 0.5f) else Color.White.copy(alpha = 0.07f), polar(c, rb * 0.88f, deg), polar(c, rb, deg), 1f)
    }
    drawCircle(Color.Black, rb, c, style = Stroke(1.2f))
    // satin metal cap
    val rc = rb * 0.80f
    drawCircle(Brush.sweepGradient(*knobCap, center = c), rc, c)
    drawCircle(Brush.radialGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.38f)), c, rc), rc, c)
    drawCircle(Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.34f), Color.Transparent, Color.Black.copy(alpha = 0.5f)), c.y - rc, c.y + rc), rc, c, style = Stroke(max(1f, s * 0.02f)))
    drawCircle(Brush.radialGradient(listOf(Color.White.copy(alpha = 0.16f), Color.Transparent), c - Offset(rc * 0.35f, rc * 0.4f), rc * 0.7f), rc * 0.9f, c)
    // pointer
    val deg = 135.0 + 270.0 * v
    val tipC = lerp(Color.White, color, glow)
    drawLine(color.copy(alpha = 0.30f + 0.3f * glow), polar(c, rc * 0.36f, deg), polar(c, rc * 0.93f, deg), max(2.5f, s * 0.085f), StrokeCap.Round)
    drawLine(tipC, polar(c, rc * 0.36f, deg), polar(c, rc * 0.93f, deg), max(1.4f, s * 0.045f), StrokeCap.Round)
}

// ============================================================================================ faders
/** Slot and scale of a vertical fader in a (cx, top..bottom) strip; ticks every 1/[ticks]. */
internal fun DrawScope.drawFaderSlotV(cx: Float, top: Float, bottom: Float, scaleSide: Float, ticks: Int, centerMark: Color?, labels: Boolean = false) {
    val slotW = max(4f, size.width * 0.16f)
    drawRoundRect(Hw.Well, Offset(cx - slotW / 2f, top), Size(slotW, bottom - top), CornerRadius(slotW / 2f))
    drawRoundRect(Color.White.copy(alpha = 0.10f), Offset(cx - slotW / 2f, top), Size(slotW, bottom - top), CornerRadius(slotW / 2f), style = Stroke(1f))
    drawLine(Color.Black, Offset(cx - slotW * 0.18f, top + 2f), Offset(cx - slotW * 0.18f, bottom - 2f), max(1.5f, slotW * 0.25f))
    for (k in 0..ticks) {
        val y = bottom - (bottom - top) * k / ticks
        val major = k == 0 || k == ticks || k == ticks / 2
        val len = size.width * (if (major) 0.26f else 0.16f)
        val col = if (centerMark != null && k == ticks / 2) centerMark else if (major) Hw.Silk else Hw.SilkDim
        drawLine(col, Offset(cx - scaleSide, y), Offset(cx - scaleSide + len, y), if (major) 1.6f else 1f)
        drawLine(col, Offset(cx + scaleSide, y), Offset(cx + scaleSide - len, y), if (major) 1.6f else 1f)
    }
}

/** Fader cap (black knurled, with a lit centre line). [cy] is the cap's centre. */
internal fun DrawScope.drawFaderCapV(cx: Float, cy: Float, capW: Float, capH: Float, color: Color, glow: Float) {
    val x = cx - capW / 2f; val y = cy - capH / 2f
    val r = capH * 0.14f
    drawRoundRect(Color.Black.copy(alpha = 0.65f), Offset(x + 1f, y + capH * 0.16f), Size(capW, capH), CornerRadius(r))
    drawRoundRect(Color.Black, Offset(x, y), Size(capW, capH), CornerRadius(r))
    drawRoundRect(Brush.verticalGradient(listOf(Hw.G4, Hw.G1, Hw.G3), y, y + capH), Offset(x + 1f, y + 1f), Size(capW - 2f, capH - 2f), CornerRadius(r))
    val ridges = 5
    for (i in 0 until ridges) {
        val ry = y + capH * (0.12f + 0.76f * i / (ridges - 1))
        if (abs(ry - cy) < capH * 0.1f) continue
        drawLine(Color.Black.copy(alpha = 0.55f), Offset(x + capW * 0.08f, ry), Offset(x + capW * 0.92f, ry), 1.2f)
        drawLine(Color.White.copy(alpha = 0.09f), Offset(x + capW * 0.08f, ry + 1.2f), Offset(x + capW * 0.92f, ry + 1.2f), 1f)
    }
    drawRoundRect(Color.White.copy(alpha = 0.16f), Offset(x + 1f, y + 1f), Size(capW - 2f, capH - 2f), CornerRadius(r), style = Stroke(1f))
    if (glow > 0.01f) drawLine(color.copy(alpha = 0.35f * glow), Offset(x + capW * 0.06f, cy), Offset(x + capW * 0.94f, cy), 5f, StrokeCap.Round)
    drawLine(lerp(Color.White, color, 0.55f + 0.45f * glow), Offset(x + capW * 0.1f, cy), Offset(x + capW * 0.9f, cy), 2.4f, StrokeCap.Round)
}

/** Cap of a horizontal fader (crossfader). */
internal fun DrawScope.drawFaderCapH(cx: Float, cy: Float, capW: Float, capH: Float, color: Color, glow: Float) {
    val x = cx - capW / 2f; val y = cy - capH / 2f
    val r = capW * 0.12f
    drawRoundRect(Color.Black.copy(alpha = 0.65f), Offset(x + 1f, y + capH * 0.14f), Size(capW, capH), CornerRadius(r))
    drawRoundRect(Color.Black, Offset(x, y), Size(capW, capH), CornerRadius(r))
    drawRoundRect(Brush.horizontalGradient(listOf(Hw.G1, Hw.G4, Hw.G1), x, x + capW), Offset(x + 1f, y + 1f), Size(capW - 2f, capH - 2f), CornerRadius(r))
    for (i in 0 until 6) {
        val rx = x + capW * (0.14f + 0.72f * i / 5f)
        if (abs(rx - cx) < capW * 0.06f) continue
        drawLine(Color.Black.copy(alpha = 0.55f), Offset(rx, y + capH * 0.1f), Offset(rx, y + capH * 0.9f), 1.2f)
        drawLine(Color.White.copy(alpha = 0.09f), Offset(rx + 1.2f, y + capH * 0.1f), Offset(rx + 1.2f, y + capH * 0.9f), 1f)
    }
    drawRoundRect(Color.White.copy(alpha = 0.16f), Offset(x + 1f, y + 1f), Size(capW - 2f, capH - 2f), CornerRadius(r), style = Stroke(1f))
    if (glow > 0.01f) drawLine(color.copy(alpha = 0.35f * glow), Offset(cx, y + capH * 0.06f), Offset(cx, y + capH * 0.94f), 5f, StrokeCap.Round)
    drawLine(lerp(Color.White, color, 0.4f + 0.6f * glow), Offset(cx, y + capH * 0.1f), Offset(cx, y + capH * 0.9f), 2.4f, StrokeCap.Round)
}

// ============================================================================================ meter
/**
 * Vertical segmented LED meter. [level] is the real normalised level (0..1) read in the draw phase;
 * green up to ~70 %, amber, then the two red top segments. Lit segments carry a soft halo.
 */
@Composable
fun HwMeter(level: () -> Float, modifier: Modifier = Modifier, segments: Int = 16) {
    Canvas(modifier) {
        val v = level().coerceIn(0f, 1f)
        val gap = max(1.5f, size.width * 0.12f)
        val sh = (size.height - gap * (segments - 1)) / segments
        for (k in 0 until segments) {
            val on = (k + 1) / segments.toFloat() <= v + 1e-3f
            val c = when { k >= segments - 2 -> Hw.Red; k >= segments - 5 -> Hw.Amber; else -> Hw.Green }
            val y = size.height - (k + 1) * sh - k * gap
            if (on) drawRect(c.copy(alpha = 0.20f), Offset(-1f, y - 1f), Size(size.width + 2f, sh + 2f))
            drawRect(if (on) c else c.copy(alpha = 0.11f), Offset(0f, y), Size(size.width, sh))
            if (on) drawRect(Color.White.copy(alpha = 0.25f), Offset(0f, y), Size(size.width, max(1f, sh * 0.22f)))
        }
    }
}

// ============================================================================================ jog wheel
/** Live values the jog face draws (all from the deck's real state). */
class JogFaceState(
    val color: Color,
    val playing: Boolean,
    val touching: Boolean,
    /** Platter rotation in turns (follows the record position); only its fraction is used. */
    val turns: Double,
    /** Track progress 0..1 (position / length); < 0 = no track. */
    val progress: Float,
)

/**
 * Static part of the jog (housing, LED ring groove, grooved platter, display bezel): depends only on the size and the deck
 * colour, so it is cached and never redrawn while the deck plays. Put it in a layer below [drawJogLive].
 */
fun Modifier.hwJogBase(color: Color): Modifier = drawWithCache {
    val r = size.minDimension / 2f
    val c = Offset(size.width / 2f, size.height / 2f)
    val housing = Brush.sweepGradient(
        0f to Color(0xFF4F5560), 0.12f to Color(0xFFB9BFCA), 0.25f to Color(0xFF3A3F49), 0.38f to Color(0xFF8A919D),
        0.5f to Color(0xFF2E323A), 0.62f to Color(0xFF8A919D), 0.75f to Color(0xFFB9BFCA), 0.88f to Color(0xFF3A3F49), 1f to Color(0xFF4F5560), center = c)
    val rubber = Brush.radialGradient(listOf(Color(0xFF262A31), Color(0xFF111317), Color(0xFF0A0B0E)), c, r * 0.82f)
    val sheen = Brush.sweepGradient(
        0f to Color.Transparent, 0.05f to Color.White.copy(alpha = 0.075f), 0.10f to Color.Transparent, 0.45f to Color.Transparent,
        0.55f to Color.White.copy(alpha = 0.075f), 0.60f to Color.Transparent, 1f to Color.Transparent, center = c)
    onDrawBehind {
        // shadow on the panel
        drawCircle(Color.Black.copy(alpha = 0.55f), r * 1.01f, c + Offset(0f, r * 0.035f))
        drawCircle(Color.Black.copy(alpha = 0.25f), r * 1.04f, c + Offset(0f, r * 0.06f))
        // satin housing and its bevels
        drawCircle(housing, r, c)
        drawCircle(Color.Black.copy(alpha = 0.5f), r, c, style = Stroke(1.5f))
        drawCircle(Color.White.copy(alpha = 0.22f), r * 0.985f, c, style = Stroke(1f))
        // LED ring groove
        val gr = r * 0.915f; val gw = r * 0.095f
        drawCircle(Hw.Well, gr + gw / 2f, c)
        drawCircle(Color.Black, gr + gw / 2f, c, style = Stroke(1f))
        val segs = 72
        for (i in 0 until segs) {
            val deg = -90.0 + i * 360.0 / segs
            drawLine(color.copy(alpha = 0.10f), polar(c, gr - gw * 0.35f, deg), polar(c, gr + gw * 0.35f, deg), max(1.4f, r * 0.018f), StrokeCap.Butt)
        }
        // rubber platter with fine grooves and edge knurl
        val pr = r * 0.835f
        drawCircle(Color.Black, pr + 1.5f, c)
        drawCircle(rubber, pr, c)
        var g = r * 0.34f; var i = 0
        while (g < pr - 2f) { drawCircle(if (i % 2 == 0) Color.White.copy(alpha = 0.030f) else Color.Black.copy(alpha = 0.30f), g, c, style = Stroke(1f)); g += r * 0.030f; i++ }
        for (k in 0 until 120) {
            val deg = k * 3.0
            drawLine(if (k % 2 == 0) Color.White.copy(alpha = 0.10f) else Color.Black.copy(alpha = 0.4f), polar(c, pr * 0.935f, deg), polar(c, pr * 0.985f, deg), 1f)
        }
        drawCircle(sheen, pr, c)
        drawCircle(Color.White.copy(alpha = 0.07f), pr, c, style = Stroke(1.2f))
        // display bezel
        val dr = r * 0.50f
        drawCircle(Color.Black.copy(alpha = 0.55f), dr * 1.05f, c + Offset(0f, r * 0.012f))
        drawCircle(Brush.sweepGradient(0f to Color(0xFF3A3F49), 0.25f to Color(0xFF9AA0AB), 0.5f to Color(0xFF30343C), 0.75f to Color(0xFF9AA0AB), 1f to Color(0xFF3A3F49), center = c), dr * 1.03f, c)
        drawCircle(Hw.Well, dr, c)
        drawCircle(Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.7f), Color.Transparent), c.y - dr, c.y), dr, c)
        drawArc(Color.White.copy(alpha = 0.055f), 200f, 140f, false, Offset(c.x - dr * 0.9f, c.y - dr * 0.9f), Size(dr * 1.8f, dr * 1.8f), style = Stroke(dr * 0.12f))
    }
}

/** Dynamic part of the jog, redrawn when the position changes: LED ring (progress), platter marker, touch ring, display arc. */
fun DrawScope.drawJogLive(s: JogFaceState) {
    val r = size.minDimension / 2f
    val c = center
    val color = s.color
    // LED ring: lit up to the track progress, bright head
    val gr = r * 0.915f; val gw = r * 0.095f
    val segs = 72
    if (s.progress >= 0f) {
        val head = (s.progress.coerceIn(0f, 1f) * segs).toInt().coerceIn(0, segs - 1)
        for (i in 0..head) {
            val deg = -90.0 + i * 360.0 / segs
            val bright = if (i == head) 1f else 0.38f + 0.45f * (i / max(1f, head.toFloat()))
            val a = polar(c, gr - gw * 0.35f, deg); val b = polar(c, gr + gw * 0.35f, deg)
            if (i == head) drawLine(color.copy(alpha = 0.25f), polar(c, gr - gw * 0.5f, deg), polar(c, gr + gw * 0.5f, deg), max(3f, r * 0.045f), StrokeCap.Butt)
            drawLine(color.copy(alpha = bright), a, b, max(1.4f, r * 0.018f), StrokeCap.Butt)
        }
    }
    val pr = r * 0.835f
    if (s.touching) {
        drawCircle(color.copy(alpha = 0.25f), pr * 0.995f, c, style = Stroke(max(4f, r * 0.04f)))
        drawCircle(color, pr * 0.995f, c, style = Stroke(max(1.6f, r * 0.014f)))
    } else if (s.playing) {
        drawCircle(color.copy(alpha = 0.28f), pr * 0.995f, c, style = Stroke(max(1.2f, r * 0.010f)))
    }
    // marker follows the record
    rotate(((s.turns % 1.0) * 360.0).toFloat(), c) {
        drawLine(Color.Black.copy(alpha = 0.6f), Offset(c.x + 1.5f, c.y - pr * 0.975f), Offset(c.x + 1.5f, c.y - pr * 0.66f), max(4f, r * 0.045f), StrokeCap.Round)
        drawLine(Color.White, Offset(c.x, c.y - pr * 0.97f), Offset(c.x, c.y - pr * 0.66f), max(3f, r * 0.032f), StrokeCap.Round)
        drawCircle(color, max(2.5f, r * 0.03f), Offset(c.x, c.y - pr * 0.58f))
    }
    // progress arc around the display
    val dr = r * 0.50f
    if (s.progress >= 0f) {
        val rr = dr * 0.94f
        drawArc(color.copy(alpha = 0.16f), -90f, 360f, false, Offset(c.x - rr, c.y - rr), Size(rr * 2, rr * 2), style = Stroke(max(1.5f, r * 0.016f)))
        drawArc(color, -90f, (360f * s.progress).coerceIn(0f, 360f), false, Offset(c.x - rr, c.y - rr), Size(rr * 2, rr * 2), style = Stroke(max(2f, r * 0.026f), cap = StrokeCap.Round))
    }
}
