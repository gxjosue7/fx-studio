package com.fxstudio.app.ui

import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import com.fxstudio.app.audio.SampleDecoder
import com.fxstudio.app.state.DecodedAudio

// Platform hooks of the screens shared with the desktop app (DJ, Library, Studio). The desktop module
// has a file with the same declarations implemented for Windows (desktop/src/main/kotlin/.../PlatformUi.kt).

/** An audio file chosen in the system picker. */
typealias PickedAudio = android.net.Uri

/** Reads picked audio files (name + decoded PCM). */
class AudioReader(private val context: Context) {
    fun name(file: PickedAudio): String = SampleDecoder.displayName(context, file)
    fun decode(file: PickedAudio, maxSeconds: Float = SampleDecoder.MAX_SECONDS): DecodedAudio = SampleDecoder.decode(context, file, maxSeconds)
}

@Composable
fun rememberAudioReader(): AudioReader {
    val ctx = LocalContext.current
    return remember(ctx) { AudioReader(ctx) }
}

/** System back (Android back gesture / button; Esc on the desktop). */
@Composable
fun PlatformBackHandler(enabled: Boolean = true, onBack: () -> Unit) = BackHandler(enabled, onBack)

/** Paint for batched line segments (waveforms). */
class LinePaint(color: Color, width: Float) {
    internal val paint = android.graphics.Paint().apply { this.color = color.toArgb(); strokeWidth = width; isAntiAlias = false }
}

/** Draws [count] / 4 segments (x0, y0, x1, y1 …) from [points] in one call. */
fun DrawScope.drawLineBatch(points: FloatArray, count: Int, paint: LinePaint) {
    if (count >= 4) drawIntoCanvas { it.nativeCanvas.drawLines(points, 0, count, paint.paint) }
}

/** Small bold label drawn on a Canvas (baseline at [at]). */
fun DrawScope.drawLabel(text: String, at: Offset, color: Color) = drawIntoCanvas {
    it.nativeCanvas.drawText(text, at.x, at.y, android.graphics.Paint().apply { this.color = color.toArgb(); textSize = 26f; isFakeBoldText = true; isAntiAlias = true })
}

/** Keeps the system edge gestures (Android back swipe) off a control (jog wheels near the edge). */
fun Modifier.noSystemGestures(): Modifier = systemGestureExclusion()
