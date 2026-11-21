package com.fxstudio.app.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.media.AudioPlaybackConfiguration
import android.os.Build
import android.os.Handler
import android.os.Looper
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class OutputRoute(
    val name: String,
    val kind: Kind,
    val bluetooth: Boolean,
    /** How the route was determined (shown in diagnostics). */
    val source: String = "",
    /** Why better sources were not available (e.g. "API de rota: lista vazia"). */
    val note: String = "",
) {
    enum class Kind { BLUETOOTH_A2DP, BLUETOOTH_LE, WIRED, USB, SPEAKER, OTHER, UNKNOWN }

    val label: String
        get() = when (kind) {
            Kind.BLUETOOTH_A2DP -> "BT · $name"
            Kind.BLUETOOTH_LE -> "BT LE · $name"
            Kind.WIRED -> "Fone com fio"
            Kind.USB -> "USB · $name"
            Kind.SPEAKER -> "Alto-falante"
            Kind.OTHER -> name
            Kind.UNKNOWN -> "Rota não identificada"
        }

    /** Speakers (JBL, phone speaker) can be heard by the phone microphone; headphones cannot. */
    val micCanHear: Boolean get() = kind == Kind.SPEAKER || kind == Kind.BLUETOOTH_A2DP || kind == Kind.BLUETOOTH_LE || kind == Kind.OTHER
}

/**
 * Where media audio goes. Sources, most reliable first:
 *  1. the device FX Studio's own output stream is routed to (Oboe getDeviceId) — ground truth for
 *     the Independent Mode, available while the engine runs;
 *  2. AudioManager.getAudioDevicesForAttributes(USAGE_MEDIA) (API 33; documented to return an empty
 *     list "if there was an issue with the request");
 *  3. connected output devices by priority (Bluetooth > USB > wired > speaker).
 * Note: no public API reports another app's (e.g. Spotify's) route.
 */
class RouteMonitor(context: Context) {
    private val am = context.getSystemService(AudioManager::class.java)
    @Volatile private var streamDeviceId = -1
    private val _route = MutableStateFlow(compute())
    val route: StateFlow<OutputRoute> = _route.asStateFlow()

    private val callback = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>?) { refresh() }
        override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>?) { refresh() }
    }

    init { runCatching { am.registerAudioDeviceCallback(callback, Handler(Looper.getMainLooper())) } }

    fun refresh() { _route.value = compute() }

    /** Called by the status poller with the engine's routed device id (-1 when not running). */
    fun updateFromStream(deviceId: Int) {
        if (deviceId == streamDeviceId) return
        streamDeviceId = deviceId
        refresh()
    }

    private fun compute(): OutputRoute {
        val notes = mutableListOf<String>()
        val outputs = runCatching { am.getDevices(AudioManager.GET_DEVICES_OUTPUTS).toList() }
            .onFailure { notes += "lista de dispositivos: ${it.javaClass.simpleName}" }.getOrDefault(emptyList())
        // 1. FX Studio's own stream
        val id = streamDeviceId
        if (id > 0) {
            val d = outputs.firstOrNull { it.id == id }
            if (d != null) return map(d, "stream do FX Studio", notes)
            notes += "stream do FX Studio: id $id não encontrado"
        }
        // 2. routing API
        if (Build.VERSION.SDK_INT >= 33) {
            val attrs = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build()
            val r = runCatching { am.getAudioDevicesForAttributes(attrs) }
            when {
                r.isFailure -> notes += "API de rota: ${r.exceptionOrNull()?.javaClass?.simpleName}"
                r.getOrNull().isNullOrEmpty() -> notes += "API de rota: lista vazia"
                else -> return map(r.getOrThrow().first(), "API de rota (mídia)", notes)
            }
        }
        // 3. connected devices by priority
        val best = outputs.filter { priority(it.type) > 0 }.maxByOrNull { priority(it.type) }
        if (best != null) return map(best, "dispositivos conectados (prioridade)", notes)
        return OutputRoute("", OutputRoute.Kind.UNKNOWN, false, "nenhuma", notes.joinToString("; "))
    }

    private fun priority(type: Int) = when (type) {
        AudioDeviceInfo.TYPE_BLUETOOTH_A2DP -> 10
        AudioDeviceInfo.TYPE_BLE_HEADSET, AudioDeviceInfo.TYPE_BLE_SPEAKER -> 9
        AudioDeviceInfo.TYPE_USB_HEADSET, AudioDeviceInfo.TYPE_USB_DEVICE -> 8
        AudioDeviceInfo.TYPE_WIRED_HEADPHONES, AudioDeviceInfo.TYPE_WIRED_HEADSET -> 7
        AudioDeviceInfo.TYPE_BUILTIN_SPEAKER -> 1
        else -> 0
    }

    private fun map(d: AudioDeviceInfo, source: String, notes: List<String>): OutputRoute {
        val name = d.productName?.toString().orEmpty().ifBlank { "Dispositivo" }
        val note = notes.joinToString("; ")
        return when (d.type) {
            AudioDeviceInfo.TYPE_BLUETOOTH_A2DP -> OutputRoute(name, OutputRoute.Kind.BLUETOOTH_A2DP, true, source, note)
            AudioDeviceInfo.TYPE_BLE_HEADSET, AudioDeviceInfo.TYPE_BLE_SPEAKER, AudioDeviceInfo.TYPE_BLE_BROADCAST ->
                OutputRoute(name, OutputRoute.Kind.BLUETOOTH_LE, true, source, note)
            AudioDeviceInfo.TYPE_WIRED_HEADPHONES, AudioDeviceInfo.TYPE_WIRED_HEADSET -> OutputRoute(name, OutputRoute.Kind.WIRED, false, source, note)
            AudioDeviceInfo.TYPE_USB_HEADSET, AudioDeviceInfo.TYPE_USB_DEVICE -> OutputRoute(name, OutputRoute.Kind.USB, false, source, note)
            AudioDeviceInfo.TYPE_BUILTIN_SPEAKER -> OutputRoute(name, OutputRoute.Kind.SPEAKER, false, source, note)
            else -> OutputRoute(name, OutputRoute.Kind.OTHER, false, source, note)
        }
    }
}

data class PlaybackInfo(
    /**
     * Players registered with a media/game/unknown usage, IN ANY STATE (playing, paused, idle).
     * May include FX Studio's own output. The public API does not expose whether a player is
     * playing (AudioPlaybackConfiguration has no public isActive/getPlayerState).
     */
    val registeredMediaPlayers: Int = 0,
    /**
     * Players whose (anonymised) attributes declare a restrictive capture policy. This does NOT
     * see an app-level opt-out declared in the manifest (android:allowAudioPlaybackCapture=false),
     * which the system enforces per app — so 0 here does not prove capture is allowed.
     */
    val playersWithRestrictedPolicy: Int = 0,
    val totalPlayers: Int = 0,
    /** AudioManager.isMusicActive(): true if any media is playing (includes FX Studio's own output). */
    val musicActive: Boolean = false,
)

/** Observes other apps' playback through the public AudioPlaybackCallback (anonymised data). */
class PlaybackMonitor(context: Context) {
    private val am = context.getSystemService(AudioManager::class.java)
    private val _info = MutableStateFlow(safeCompute())
    val info: StateFlow<PlaybackInfo> = _info.asStateFlow()

    private val callback = object : AudioManager.AudioPlaybackCallback() {
        override fun onPlaybackConfigChanged(configs: MutableList<AudioPlaybackConfiguration>?) {
            _info.value = runCatching { compute(configs.orEmpty()) }.getOrDefault(PlaybackInfo())
        }
    }

    init { runCatching { am.registerAudioPlaybackCallback(callback, Handler(Looper.getMainLooper())) } }

    fun refresh() { _info.value = safeCompute() }

    private fun safeCompute(): PlaybackInfo = runCatching { compute(am.activePlaybackConfigurations) }.getOrDefault(PlaybackInfo())

    private fun compute(configs: List<AudioPlaybackConfiguration>): PlaybackInfo {
        var media = 0
        var restricted = 0
        for (c in configs) {
            val a = c.audioAttributes
            if (a.usage == AudioAttributes.USAGE_MEDIA || a.usage == AudioAttributes.USAGE_GAME || a.usage == AudioAttributes.USAGE_UNKNOWN) {
                media++
                if (a.allowedCapturePolicy != AudioAttributes.ALLOW_CAPTURE_BY_ALL) restricted++
            }
        }
        return PlaybackInfo(media, restricted, configs.size, am.isMusicActive)
    }
}
