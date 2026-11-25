package com.fxstudio.app

import com.fxstudio.app.engine.NativeEngine
import com.fxstudio.app.state.DjBridge
import com.fxstudio.app.state.DrumBridge
import com.fxstudio.app.state.EngineBridge

// JNI-backed bridges of the controllers (shared by the Android and desktop apps: same native library API).

object NativeBridge : EngineBridge {
    private inline fun ok(block: () -> Unit) { if (NativeEngine.loaded) block() }
    override fun setEnabled(slot: Int, on: Boolean) = ok { NativeEngine.nativeSetEnabled(slot, on) }
    override fun setIntensity(slot: Int, value: Float) = ok { NativeEngine.nativeSetIntensity(slot, value) }
    override fun setParam(slot: Int, param: Int, value: Float) = ok { NativeEngine.nativeSetParam(slot, param, value) }
    override fun setOrder(order: IntArray) = ok { NativeEngine.nativeSetOrder(order) }
    override fun setGlobal(id: Int, value: Float) = ok { NativeEngine.nativeSetGlobal(id, value) }
    override fun allOff() = ok { NativeEngine.nativeAllOff() }
    override fun padConfigure(pad: Int) = ok { NativeEngine.nativePadConfigure(pad) }
    override fun padSetSource(pad: Int, source: Int) = ok { NativeEngine.nativePadSetSource(pad, source) }
    override fun padSetSourceParam(pad: Int, index: Int, value: Float) = ok { NativeEngine.nativePadSetSourceParam(pad, index, value) }
    override fun padSetEffectParam(pad: Int, index: Int, value: Float) = ok { NativeEngine.nativePadSetEffectParam(pad, index, value) }
    override fun padSetIntensity(pad: Int, value: Float) = ok { NativeEngine.nativePadSetIntensity(pad, value) }
    override fun padSetGain(pad: Int, db: Float) = ok { NativeEngine.nativePadSetGain(pad, db) }
    override fun padSetHold(pad: Int, hold: Boolean) = ok { NativeEngine.nativePadSetHold(pad, hold) }
    override fun padTrigger(pad: Int) = ok { NativeEngine.nativePadTrigger(pad) }
    override fun padRelease(pad: Int) = ok { NativeEngine.nativePadRelease(pad) }
    override fun padStopAll(cutTails: Boolean) = ok { NativeEngine.nativePadStopAll(cutTails) }
}

object NativeDrumBridge : DrumBridge {
    private inline fun ok(block: () -> Unit) { if (NativeEngine.loaded) block() }
    override fun setSound(pad: Int, sound: Int) = ok { NativeEngine.nativeDrumSetSound(pad, sound) }
    override fun setParam(pad: Int, param: Int, value: Float) = ok { NativeEngine.nativeDrumSetParam(pad, param, value) }
    override fun trigger(pad: Int, velocity: Float) = ok { NativeEngine.nativeDrumTrigger(pad, velocity) }
    override fun release(pad: Int) = ok { NativeEngine.nativeDrumRelease(pad) }
    override fun stopAll() = ok { NativeEngine.nativeDrumStopAll() }
    override fun resetPadStates() = ok { NativeEngine.nativeDrumResetPadStates() }
    override fun perform(action: Int, velocity: Float) = ok { NativeEngine.nativeDrumPerform(action, velocity) }
    override fun setSlot(target: Int, slot: Int, effect: Int): Boolean = !NativeEngine.loaded || NativeEngine.nativeDrumSetSlot(target, slot, effect)
    override fun setSlotEnabled(target: Int, slot: Int, on: Boolean) = ok { NativeEngine.nativeDrumSetSlotEnabled(target, slot, on) }
    override fun setSlotMix(target: Int, slot: Int, mix: Float) = ok { NativeEngine.nativeDrumSetSlotMix(target, slot, mix) }
    override fun setSlotParam(target: Int, slot: Int, param: Int, value: Float) = ok { NativeEngine.nativeDrumSetSlotParam(target, slot, param, value) }
    override fun setGlobal(id: Int, value: Float) = ok { NativeEngine.nativeDrumSetGlobal(id, value) }
    override fun setPattern(values: IntArray) = ok { NativeEngine.nativeDrumSetPattern(values) }
    override fun getPattern(out: IntArray) = ok { NativeEngine.nativeDrumGetPattern(out) }
    override fun setTrack(track: Int, mute: Boolean, solo: Boolean) = ok { NativeEngine.nativeDrumSetTrack(track, mute, solo) }
    override fun loadSample(slot: Int, data: FloatArray, frames: Int, channels: Int, sampleRate: Float): Boolean =
        !NativeEngine.loaded || NativeEngine.nativeDrumLoadSample(slot, data, frames, channels, sampleRate)
    override fun clearSample(slot: Int) = ok { NativeEngine.nativeDrumClearSample(slot) }
}

object NativeDjBridge : DjBridge {
    private inline fun ok(block: () -> Unit) { if (NativeEngine.loaded) block() }
    override fun trackCreate(path: String, sampleRate: Float, capacityFrames: Long): Long =
        if (NativeEngine.loaded) NativeEngine.nativeDjTrackCreate(path, sampleRate, capacityFrames) else 0L
    override fun trackOpen(path: String): Long = if (NativeEngine.loaded) NativeEngine.nativeDjTrackOpen(path) else 0L
    override fun trackAppend(handle: Long, data: ShortArray, frames: Int): Int =
        if (NativeEngine.loaded) NativeEngine.nativeDjTrackAppend(handle, data, frames) else 0
    override fun trackFinish(handle: Long) = ok { NativeEngine.nativeDjTrackFinish(handle) }
    override fun trackRelease(handle: Long) = ok { NativeEngine.nativeDjTrackRelease(handle) }
    override fun trackSetMarks(handle: Long, cue: Double, hotCues: DoubleArray) = ok { NativeEngine.nativeDjTrackSetMarks(handle, cue, hotCues) }
    override fun load(deck: Int, handle: Long) = ok { NativeEngine.nativeDjLoad(deck, handle) }
    override fun setParam(deck: Int, param: Int, value: Float) = ok { NativeEngine.nativeDjSetParam(deck, param, value) }
    override fun setGlobal(id: Int, value: Float) = ok { NativeEngine.nativeDjSetGlobal(id, value) }
    override fun command(deck: Int, cmd: Int, index: Int, value: Double) = ok { NativeEngine.nativeDjCommand(deck, cmd, index, value) }
    override fun pauseAll() = ok { NativeEngine.nativeDjPauseAll() }
    override fun collect() = ok { NativeEngine.nativeDjCollect() }
    override fun state(deck: Int, out: DoubleArray) = ok { NativeEngine.nativeDjState(deck, out) }
    override fun analyze(handle: Long, out: DoubleArray): Boolean = NativeEngine.loaded && NativeEngine.nativeDjAnalyze(handle, out)
    override fun setFx(target: Int, slot: Int, effect: Int): Boolean = !NativeEngine.loaded || NativeEngine.nativeDjSetFx(target, slot, effect)
    override fun setFxEnabled(target: Int, slot: Int, on: Boolean) = ok { NativeEngine.nativeDjSetFxEnabled(target, slot, on) }
    override fun setFxMix(target: Int, slot: Int, mix: Float) = ok { NativeEngine.nativeDjSetFxMix(target, slot, mix) }
    override fun setFxParam(target: Int, slot: Int, param: Int, value: Float) = ok { NativeEngine.nativeDjSetFxParam(target, slot, param, value) }
    override fun setSamplerGain(db: Float) = ok { NativeEngine.nativeDjSetSamplerGain(db) }
    override fun recStart(path: String): Int = if (NativeEngine.loaded) NativeEngine.nativeRecStart(path) else -38
    override fun recPause(on: Boolean) = ok { NativeEngine.nativeRecPause(on) }
    override fun recStop(): Long = if (NativeEngine.loaded) NativeEngine.nativeRecStop() else 0L
    override fun recCancel() = ok { NativeEngine.nativeRecCancel() }
    override fun recStatus(out: LongArray) = ok { NativeEngine.nativeRecStatus(out) }
}
