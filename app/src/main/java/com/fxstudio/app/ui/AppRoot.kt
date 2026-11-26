package com.fxstudio.app.ui

import android.view.HapticFeedbackConstants
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Album
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Layers
import androidx.compose.material.icons.rounded.LibraryMusic
import androidx.compose.material.icons.rounded.Science
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.sp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalView
import com.fxstudio.app.AppGraph
import com.fxstudio.app.audio.SourceKind
import com.fxstudio.app.ui.theme.Fx
import kotlinx.coroutines.flow.MutableStateFlow

enum class Tab(val label: String, val icon: ImageVector) {
    RACK("Efeitos", Icons.Rounded.GraphicEq),
    PRESETS("Presets", Icons.Rounded.LibraryMusic),
    DIRECT("Direto", Icons.Rounded.Tune),
    LIBRARY("Biblioteca", Icons.Rounded.FolderOpen),
    DJ("DJ", Icons.Rounded.Album),
    STUDIO("Estúdio", Icons.Rounded.Layers),
    LAB("Validação", Icons.Rounded.Science),
}

class UiActions(
    val startSource: (SourceKind) -> Unit,
    val stopEngine: () -> Unit,
    val withMic: ((Boolean) -> Unit) -> Unit,
    val openNotificationSettings: () -> Unit,
    val share: (String) -> Unit,
    val openSpotify: () -> Unit,
    /** Opens the system file picker for one audio file (drum sample import). */
    val pickAudio: ((android.net.Uri) -> Unit) -> Unit = {},
    /** System picker, several audio files (DJ library). */
    val pickAudioFiles: ((List<android.net.Uri>) -> Unit) -> Unit = {},
    /** System folder picker (DJ library, scanned recursively). */
    val pickFolder: ((android.net.Uri) -> Unit) -> Unit = {},
    /** Share sheet for a file of the app (DJ mix recording). */
    val shareFile: (String) -> Unit = {},
    /** Copies a recording to the phone's Music folder; the callback gets a message to show. */
    val saveToMusic: (String, (String) -> Unit) -> Unit = { _, _ -> },
    /** Asks for the Bluetooth scan permissions (BLE MIDI); the callback gets whether they were granted. */
    val withBluetoothScan: ((Boolean) -> Unit) -> Unit = { it(false) },
)

/** Haptic helper honouring the user setting. */
class Haptics(private val enabled: Boolean, private val perform: (Int) -> Unit) {
    fun tick() { if (enabled) perform(HapticFeedbackConstants.VIRTUAL_KEY) }
    fun strong() { if (enabled) perform(HapticFeedbackConstants.LONG_PRESS) }
}

val LocalHaptics = staticCompositionLocalOf { Haptics(false) {} }

@Composable
fun AppRoot(graph: AppGraph, actions: UiActions, navRequest: MutableStateFlow<Tab?>) {
    var tab by rememberSaveable { mutableStateOf(Tab.RACK) }
    var beforeDj by rememberSaveable { mutableStateOf(Tab.RACK) }
    val req by navRequest.collectAsState()
    LaunchedEffect(req) { req?.let { if (it == Tab.DJ && tab != Tab.DJ) beforeDj = tab; tab = it; navRequest.value = null } }
    // The DJ Mode is landscape and full screen: MainActivity follows this flag (orientation, system bars).
    DisposableEffect(tab) {
        graph.djVisible.value = tab == Tab.DJ
        onDispose { }
    }
    val settings by graph.controller.settings.collectAsState()
    val view = LocalView.current
    val haptics = remember(settings.haptics) { Haptics(settings.haptics) { view.performHapticFeedback(it) } }

    CompositionLocalProvider(LocalHaptics provides haptics) {
        if (tab == Tab.DJ) {
            DjScreen(graph, actions, onExit = { tab = if (beforeDj == Tab.DJ) Tab.RACK else beforeDj })
            return@CompositionLocalProvider
        }
        Scaffold(
            containerColor = Fx.Bg,
            bottomBar = {
                NavigationBar(containerColor = Fx.Panel, tonalElevation = androidx.compose.ui.unit.Dp(0f)) {
                    Tab.entries.forEach { t ->
                        NavigationBarItem(
                            selected = tab == t,
                            onClick = { if (t == Tab.DJ) beforeDj = tab; tab = t; haptics.tick() },
                            icon = { Icon(t.icon, null) },
                            label = { Text(t.label, maxLines = 1, softWrap = false, fontSize = 10.sp, overflow = androidx.compose.ui.text.style.TextOverflow.Clip) },
                            colors = NavigationBarItemDefaults.colors(
                                selectedIconColor = Fx.Orange, selectedTextColor = Fx.Orange,
                                indicatorColor = Fx.Orange.copy(alpha = 0.16f),
                                unselectedIconColor = Fx.TextDim, unselectedTextColor = Fx.TextDim,
                            ),
                        )
                    }
                }
            },
        ) { pad ->
            Box(Modifier.fillMaxSize().background(Fx.Bg).padding(pad)) {
                Column(Modifier.fillMaxSize()) {
                    when (tab) {
                        Tab.RACK -> RackScreen(graph, actions)
                        Tab.PRESETS -> PresetsScreen(graph)
                        Tab.DIRECT -> DirectScreen(graph, actions)
                        Tab.LIBRARY -> LibraryScreen(graph, actions)
                        Tab.LAB -> LabScreen(graph, actions)
                        Tab.STUDIO -> StudioScreen(graph, actions)
                        Tab.DJ -> {}
                    }
                }
            }
        }
    }
}
