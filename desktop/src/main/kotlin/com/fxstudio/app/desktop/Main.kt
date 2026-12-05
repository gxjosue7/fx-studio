package com.fxstudio.app.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.draw.clip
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
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import com.fxstudio.app.AppGraph
import com.fxstudio.app.audio.AudioRuntime
import com.fxstudio.app.ui.BackDispatcher
import com.fxstudio.app.ui.DjScreen
import com.fxstudio.app.ui.LibraryScreen
import com.fxstudio.app.ui.LocalBackDispatcher
import com.fxstudio.app.ui.StudioScreen
import com.fxstudio.app.ui.UiActions
import com.fxstudio.app.ui.components.Hw
import com.fxstudio.app.ui.components.LocalPadKeys
import com.fxstudio.app.ui.components.PadKeyRegistry
import com.fxstudio.app.ui.components.hwKeyFace
import com.fxstudio.app.ui.components.hwPlate
import com.fxstudio.app.ui.theme.Fx
import com.fxstudio.app.ui.theme.FxTheme
import java.io.File

enum class DesktopTab(val label: String) { DJ("DJ"), LIBRARY("BIBLIOTECA"), STUDIO("ESTÚDIO") }

/** Points the shared NativeEngine at the packaged library (fxstudio.dll next to the app's resources). */
fun locateNativeLibrary() {
    if (System.getProperty("fxstudio.library") != null) return
    val dirs = listOfNotNull(System.getProperty("compose.application.resources.dir"), System.getProperty("user.dir"))
    val names = listOf("fxstudio.dll", "libfxstudio.so")
    dirs.flatMap { d -> names.map { File(d, it) } }.firstOrNull { it.isFile }?.let { System.setProperty("fxstudio.library", it.absolutePath) }
}

fun main() {
    locateNativeLibrary()
    val graph = AppGraph()
    application {
        val windowState = rememberWindowState(size = DpSize(1360.dp, 800.dp))
        val back = remember { BackDispatcher() }
        val padKeys = remember { PadKeyRegistry() }  // computer keyboard -> MEUS pads (A S D F / Z X C V, U I O P / H J K L)
        Window(
            onCloseRequest = { graph.shutdown(); exitApplication() },
            state = windowState,
            title = "FX Studio",
            onPreviewKeyEvent = { e -> padKeys.onKey(e) || (e.type == KeyEventType.KeyDown && e.key == Key.Escape && back.dispatch()) },
        ) {
            window.minimumSize = java.awt.Dimension(1100, 640)
            val actions = remember { desktopActions(graph, window) }
            CompositionLocalProvider(LocalBackDispatcher provides back, LocalPadKeys provides padKeys) {
                FxTheme { DesktopRoot(graph, actions) }
            }
        }
    }
}

@Composable
fun DesktopRoot(graph: AppGraph, actions: UiActions) {
    var tab by remember { mutableStateOf(DesktopTab.DJ) }
    val runtime by AudioRuntime.state.collectAsState()
    LaunchedEffect(tab) { graph.djVisible.value = tab == DesktopTab.DJ }
    Column(Modifier.fillMaxSize().background(Fx.Bg)) {
        // Header strip: graphite plate, wordmark, tabs as physical keys with an orange LED, engine status LED.
        Row(Modifier.fillMaxWidth().height(36.dp).hwPlate(0.dp, top = Hw.G2, bottom = Hw.G1).padding(horizontal = 10.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Text("FX", color = Hw.Orange, fontSize = 13.sp, fontWeight = FontWeight.Black, letterSpacing = 1.sp)
            Text(" STUDIO", color = Hw.SteelHi, fontSize = 13.sp, fontWeight = FontWeight.Black, letterSpacing = 1.sp)
            Spacer(Modifier.width(18.dp))
            DesktopTab.entries.forEach { t ->
                val sel = t == tab
                val src = remember { MutableInteractionSource() }
                val pressed by src.collectIsPressedAsState()
                Box(Modifier.padding(horizontal = 3.dp).height(26.dp).hwKeyFace(Hw.Orange, sel, pressed, 4.dp)
                    .clickable(interactionSource = src, indication = null) { tab = t }
                    .padding(horizontal = 18.dp).testTag("tab_${t.name}"), contentAlignment = Alignment.Center) {
                    Text(t.label, color = if (sel) Color.White else Hw.Silk, fontSize = 11.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.6.sp)
                }
            }
            Spacer(Modifier.weight(1f))
            val bad = runtime.error != null || !graph.nativeOk
            val engine = when {
                !graph.nativeOk -> "motor de áudio indisponível (fxstudio.dll)"
                runtime.running -> "áudio: ${runtime.source?.label ?: ""}"
                runtime.error != null -> runtime.error!!
                else -> "áudio parado"
            }
            Box(Modifier.size(7.dp).clip(CircleShape).background(if (bad) Hw.Red else if (runtime.running) Hw.Green else Hw.SilkDim))
            Spacer(Modifier.width(6.dp))
            Text(engine, color = if (bad) Fx.Red else Hw.Silk, fontSize = 11.sp, maxLines = 1)
        }
        Box(Modifier.weight(1f).fillMaxWidth()) {
            when (tab) {
                DesktopTab.DJ -> DjScreen(graph, actions, onExit = { tab = DesktopTab.LIBRARY })
                DesktopTab.LIBRARY -> LibraryScreen(graph, actions)
                DesktopTab.STUDIO -> StudioScreen(graph, actions)
            }
        }
    }
}
