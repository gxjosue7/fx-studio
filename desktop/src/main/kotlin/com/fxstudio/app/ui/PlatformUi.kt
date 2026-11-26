package com.fxstudio.app.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.dp
import com.fxstudio.app.audio.DesktopSampleDecoder
import com.fxstudio.app.audio.SourceKind
import com.fxstudio.app.state.DecodedAudio
import org.jetbrains.skia.Font
import org.jetbrains.skia.FontMgr
import org.jetbrains.skia.FontStyle
import org.jetbrains.skia.Paint
import org.jetbrains.skia.PaintMode
import java.io.File

// Desktop implementation of the platform hooks used by the shared DJ / Library / Studio screens
// (Android: app/src/main/java/com/fxstudio/app/ui/PlatformUi.kt + UiActions in AppRoot.kt).

/** An audio file chosen in the Windows file dialog. */
typealias PickedAudio = File

class AudioReader {
    fun name(file: PickedAudio): String = file.name
    fun decode(file: PickedAudio, maxSeconds: Float = 10f): DecodedAudio = DesktopSampleDecoder.decode(file, maxSeconds)
}

@Composable
fun rememberAudioReader(): AudioReader = remember { AudioReader() }

/** Actions the screens ask the platform for (same members as the phone's UiActions). */
class UiActions(
    val startSource: (SourceKind) -> Unit,
    val stopEngine: () -> Unit,
    val pickAudio: ((PickedAudio) -> Unit) -> Unit = {},
    val pickAudioFiles: ((List<PickedAudio>) -> Unit) -> Unit = {},
    val pickFolder: ((PickedAudio) -> Unit) -> Unit = {},
    /** Shows the file in Windows Explorer. */
    val shareFile: (String) -> Unit = {},
    /** Recordings are already in Music\FX Studio: shows the folder; the callback gets a message. */
    val saveToMusic: (String, (String) -> Unit) -> Unit = { _, _ -> },
    /** No permission on Windows: MIDI rescans directly. */
    val withBluetoothScan: ((Boolean) -> Unit) -> Unit = { it(true) },
)

/** No vibration on a computer. */
class Haptics(private val enabled: Boolean = false, private val perform: (Int) -> Unit = {}) {
    fun tick() {}
    fun strong() {}
}

val LocalHaptics = staticCompositionLocalOf { Haptics() }

// ---- back (Esc) ----
class BackEntry { var enabled = true; var onBack: () -> Unit = {} }

/** Esc goes to the innermost enabled handler (the last one composed), like the phone's back gesture. */
class BackDispatcher {
    private val entries = mutableStateListOf<BackEntry>()
    fun add(e: BackEntry) { entries.add(e) }
    fun remove(e: BackEntry) { entries.remove(e) }
    fun dispatch(): Boolean {
        val e = entries.lastOrNull { it.enabled } ?: return false
        e.onBack()
        return true
    }
}

val LocalBackDispatcher = staticCompositionLocalOf { BackDispatcher() }

@Composable
fun PlatformBackHandler(enabled: Boolean = true, onBack: () -> Unit) {
    val d = LocalBackDispatcher.current
    val current = rememberUpdatedState(onBack)
    val entry = remember { BackEntry() }
    entry.enabled = enabled
    entry.onBack = { current.value() }
    DisposableEffect(d) {
        d.add(entry)
        onDispose { d.remove(entry) }
    }
}

// ---- canvas helpers (Skia) ----
class LinePaint(color: Color, width: Float) {
    internal val paint = Paint().apply { this.color = color.toArgb(); strokeWidth = width; isAntiAlias = false; mode = PaintMode.STROKE }
    internal var scratch = FloatArray(0)
}

fun DrawScope.drawLineBatch(points: FloatArray, count: Int, paint: LinePaint) {
    if (count < 4) return
    val n = count - count % 4
    if (paint.scratch.size != n) paint.scratch = FloatArray(n)
    System.arraycopy(points, 0, paint.scratch, 0, n)
    drawIntoCanvas { it.nativeCanvas.drawLines(paint.scratch, paint.paint) }
}

/**
 * Bold UI typeface for the labels drawn on the canvas (crossfader A/B, meter scale). A null family is not guaranteed to match
 * anything (it matched nothing on a machine without a default font, so the labels vanished): try the usual families first.
 */
private val labelTypeface by lazy {
    listOf("Segoe UI", "Arial", "DejaVu Sans", "Liberation Sans", "Noto Sans", "Helvetica", "sans-serif")
        .firstNotNullOfOrNull { FontMgr.default.matchFamilyStyle(it, FontStyle.BOLD) }
        ?: FontMgr.default.legacyMakeTypeface("", FontStyle.BOLD)
}

fun DrawScope.drawLabel(text: String, at: Offset, color: Color) {
    val font = Font(labelTypeface, 9.5.dp.toPx())
    val p = Paint().apply { this.color = color.toArgb(); isAntiAlias = true }
    drawIntoCanvas { it.nativeCanvas.drawString(text, at.x, at.y, font, p) }
}

/** No system edge gestures on a computer. */
fun Modifier.noSystemGestures(): Modifier = this
