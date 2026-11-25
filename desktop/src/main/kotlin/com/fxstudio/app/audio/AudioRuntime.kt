package com.fxstudio.app.audio

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

// Desktop counterpart of the Android runtime (audio/FxAudioService.kt): same names, read by the shared
// DJ and Studio screens. There is no service on the desktop: DesktopEngine starts the native stream.

enum class SourceKind(val label: String) {
    PADS("Modo Independente"),
    TEST("Sinal de teste interno"),
    DJ("DJ Mode"),
    STUDIO("Estúdio (Remix)");
}

data class RuntimeState(
    val running: Boolean = false,
    val source: SourceKind? = null,
    val error: String? = null,
    val startedAtMs: Long = 0L,
)

object AudioRuntime {
    private val _state = MutableStateFlow(RuntimeState())
    val state: StateFlow<RuntimeState> = _state.asStateFlow()
    internal fun update(s: RuntimeState) { _state.value = s }
}
