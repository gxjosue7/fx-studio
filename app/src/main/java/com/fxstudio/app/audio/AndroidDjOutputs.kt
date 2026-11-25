package com.fxstudio.app.audio

import android.content.Context
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import com.fxstudio.app.engine.NativeEngine
import com.fxstudio.app.state.DjOutputDevice
import com.fxstudio.app.state.DjOutputs

/** Output devices from AudioManager; the route is applied to the Oboe stream (reopened if running). */
class AndroidDjOutputs(context: Context, private val onChange: () -> Unit) : DjOutputs {
    private val am = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager

    init {
        am.registerAudioDeviceCallback(object : AudioDeviceCallback() {
            override fun onAudioDevicesAdded(added: Array<out AudioDeviceInfo>) { if (added.any { it.isSink }) onChange() }
            override fun onAudioDevicesRemoved(removed: Array<out AudioDeviceInfo>) { if (removed.any { it.isSink }) onChange() }
        }, Handler(Looper.getMainLooper()))
    }

    override fun devices(): List<DjOutputDevice> = am.getDevices(AudioManager.GET_DEVICES_OUTPUTS).map { d ->
        DjOutputDevice(
            id = d.id,
            name = d.productName?.toString().orEmpty().ifBlank { "USB" },
            usb = d.type == AudioDeviceInfo.TYPE_USB_DEVICE || d.type == AudioDeviceInfo.TYPE_USB_HEADSET || d.type == AudioDeviceInfo.TYPE_USB_ACCESSORY,
            bluetooth = d.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP || d.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
                (android.os.Build.VERSION.SDK_INT >= 31 && (d.type == AudioDeviceInfo.TYPE_BLE_HEADSET || d.type == AudioDeviceInfo.TYPE_BLE_SPEAKER)),
            channelCounts = d.channelCounts.toList(),
        )
    }

    override fun apply(deviceId: Int, channels: Int) {
        if (NativeEngine.loaded) NativeEngine.nativeSetOutputRoute(deviceId, channels)
    }
}
