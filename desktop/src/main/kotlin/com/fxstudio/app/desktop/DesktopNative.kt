package com.fxstudio.app.desktop

/** Desktop-only part of the native library (desktop/native/src/DesktopJni.cpp). */
object DesktopNative {
    /** "index|name|maxChannels" per line; index is the device id of the output route (1-based). */
    @JvmStatic external fun nativeOutputDevices(): String
    /** Opens an audio file (WAV, MP3, FLAC) decoded to stereo int16; info = [sampleRate, totalFrames]. 0 = failure. */
    @JvmStatic external fun nativeDecOpen(path: String, info: LongArray): Long
    /** Reads up to buf.size / 2 frames; returns frames read (0 = end). */
    @JvmStatic external fun nativeDecRead(handle: Long, buf: ShortArray): Int
    @JvmStatic external fun nativeDecClose(handle: Long)
    /** Tests: stops the output device as a device change would; the engine's watchdog reopens it. */
    @JvmStatic external fun nativeDebugStopDevice(): Boolean
    /** How many times the watchdog reopened the output (device change, stall). */
    @JvmStatic external fun nativeDeviceRestarts(): Int
}
