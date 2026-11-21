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

data class OutputRoute(val name: String, val kind: Kind, val bluetooth: Boolean) {
    enum class Kind { BLUETOOTH_A2DP, BLUETOOTH_LE, WIRED, USB, SPEAKER, OTHER }

    val label: String
        get() = when (kind) {
            Kind.BLUETOOTH_A2DP -> "BT · $name"
            Kind.BLUETOOTH_LE -> "BT LE · $name"
            Kind.WIRED -> "Fone com fio"
            Kind.USB -> "USB · $name"
            Kind.SPEAKER -> "Alto-falante"
            Kind.OTHER -> name
        }
}

/** Tracks where media audio is routed (e.g. the JBL over Bluetooth A2DP). */
class RouteMonitor(context: Context) {
    private val am = context.getSystemService(AudioManager::class.java)
    private val _route = MutableStateFlow(compute())
    val route: StateFlow<OutputRoute> = _route.asStateFlow()

    private val callback = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>?) { _route.value = compute() }
        override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>?) { _route.value = compute() }
    }

    init { runCatching { am.registerAudioDeviceCallback(callback, Handler(Looper.getMainLooper())) } }

    fun refresh() { _route.value = compute() }

    private fun compute(): OutputRoute = runCatching { computeUnsafe() }.getOrDefault(OutputRoute("Desconhecido", OutputRoute.Kind.OTHER, false))

    private fun computeUnsafe(): OutputRoute {
        val devices: List<AudioDeviceInfo> = if (Build.VERSION.SDK_INT >= 33) {
            val attrs = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build()
            am.getAudioDevicesForAttributes(attrs)
        } else {
            am.getDevices(AudioManager.GET_DEVICES_OUTPUTS).sortedByDescending { priority(it.type) }
        }
        val d = devices.firstOrNull() ?: return OutputRoute("Desconhecido", OutputRoute.Kind.OTHER, false)
        return map(d)
    }

    private fun priority(type: Int) = when (type) {
        AudioDeviceInfo.TYPE_BLUETOOTH_A2DP -> 10
        AudioDeviceInfo.TYPE_BLE_HEADSET, AudioDeviceInfo.TYPE_BLE_SPEAKER -> 9
        AudioDeviceInfo.TYPE_USB_HEADSET, AudioDeviceInfo.TYPE_USB_DEVICE -> 8
        AudioDeviceInfo.TYPE_WIRED_HEADPHONES, AudioDeviceInfo.TYPE_WIRED_HEADSET -> 7
        AudioDeviceInfo.TYPE_BUILTIN_SPEAKER -> 1
        else -> 0
    }

    private fun map(d: AudioDeviceInfo): OutputRoute {
        val name = d.productName?.toString().orEmpty().ifBlank { "Dispositivo" }
        return when (d.type) {
            AudioDeviceInfo.TYPE_BLUETOOTH_A2DP -> OutputRoute(name, OutputRoute.Kind.BLUETOOTH_A2DP, true)
            AudioDeviceInfo.TYPE_BLE_HEADSET, AudioDeviceInfo.TYPE_BLE_SPEAKER, AudioDeviceInfo.TYPE_BLE_BROADCAST ->
                OutputRoute(name, OutputRoute.Kind.BLUETOOTH_LE, true)
            AudioDeviceInfo.TYPE_WIRED_HEADPHONES, AudioDeviceInfo.TYPE_WIRED_HEADSET -> OutputRoute(name, OutputRoute.Kind.WIRED, false)
            AudioDeviceInfo.TYPE_USB_HEADSET, AudioDeviceInfo.TYPE_USB_DEVICE -> OutputRoute(name, OutputRoute.Kind.USB, false)
            AudioDeviceInfo.TYPE_BUILTIN_SPEAKER -> OutputRoute(name, OutputRoute.Kind.SPEAKER, false)
            else -> OutputRoute(name, OutputRoute.Kind.OTHER, false)
        }
    }
}

data class PlaybackInfo(
    val activeMediaPlayers: Int = 0,
    /** Players whose (anonymised) attributes say capture is NOT allowed by other apps. */
    val captureBlockedPlayers: Int = 0,
    val totalPlayers: Int = 0,
    /** AudioManager.isMusicActive(): true if any media is playing (includes FX Studio's own output). */
    val musicActive: Boolean = false,
)

/**
 * Observes other apps' playback through the public AudioPlaybackCallback. Configurations are
 * anonymised for normal apps (no package names), so this tells "something is playing media"
 * and its capture policy, not which app it is.
 */
class PlaybackMonitor(context: Context) {
    private val am = context.getSystemService(AudioManager::class.java)
    private val _info = MutableStateFlow(safeCompute())
    val info: StateFlow<PlaybackInfo> = _info.asStateFlow()

    private val callback = object : AudioManager.AudioPlaybackCallback() {
        override fun onPlaybackConfigChanged(configs: MutableList<AudioPlaybackConfiguration>?) {
            _info.value = compute(configs.orEmpty())
        }
    }

    init { runCatching { am.registerAudioPlaybackCallback(callback, Handler(Looper.getMainLooper())) } }

    fun refresh() { _info.value = safeCompute() }

    private fun safeCompute(): PlaybackInfo = runCatching { compute(am.activePlaybackConfigurations) }.getOrDefault(PlaybackInfo())

    private fun compute(configs: List<AudioPlaybackConfiguration>): PlaybackInfo {
        var active = 0
        var blocked = 0
        for (c in configs) {
            val a = c.audioAttributes
            val isMedia = a.usage == AudioAttributes.USAGE_MEDIA || a.usage == AudioAttributes.USAGE_GAME || a.usage == AudioAttributes.USAGE_UNKNOWN
            // getActivePlaybackConfigurations() already lists only current players (player state is not public API).
            if (isMedia) {
                active++
                if (a.allowedCapturePolicy != AudioAttributes.ALLOW_CAPTURE_BY_ALL) blocked++
            }
        }
        return PlaybackInfo(active, blocked, configs.size, am.isMusicActive)
    }
}
