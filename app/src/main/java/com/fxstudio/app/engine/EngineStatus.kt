package com.fxstudio.app.engine

/** Snapshot of the native engine (indices mirror fx::StatusIndex in FxEngine.h). */
data class EngineStatus(
    val running: Boolean = false,
    val sampleRate: Int = 0,
    val framesPerBurst: Int = 0,
    val bufferFrames: Int = 0,
    val outputLatencyMs: Float = -1f,
    val cpuLoadPercent: Float = 0f,
    val inPeak: Float = 0f,
    val outPeak: Float = 0f,
    val limiterGain: Float = 1f,
    val clipEvents: Int = 0,
    val underruns: Int = 0,
    val skips: Int = 0,
    val nanResets: Int = 0,
    val activeCount: Int = 0,
    val ringFillMs: Float = 0f,
    val audioApi: String = "-",
    val exclusive: Boolean = false,
    val restarts: Int = 0,
    val internalDelayMs: Float = -1f,
    val framesPushedK: Float = 0f,
    val xruns: Int = -1,
    val source: Int = 0,
    val micRunning: Boolean = false,
) {
    companion object {
        const val SIZE = 23
        fun from(a: FloatArray) = EngineStatus(
            running = a[0] > 0.5f,
            sampleRate = a[1].toInt(),
            framesPerBurst = a[2].toInt(),
            bufferFrames = a[3].toInt(),
            outputLatencyMs = a[4],
            cpuLoadPercent = a[5],
            inPeak = a[6],
            outPeak = a[7],
            limiterGain = a[8],
            clipEvents = a[9].toInt(),
            underruns = a[10].toInt(),
            skips = a[11].toInt(),
            nanResets = a[12].toInt(),
            activeCount = a[13].toInt(),
            ringFillMs = a[14],
            audioApi = when (a[15].toInt()) { 2 -> "AAudio"; 1 -> "OpenSL ES"; else -> "-" },
            exclusive = a[16] > 0.5f,
            restarts = a[17].toInt(),
            internalDelayMs = a[18],
            framesPushedK = a[19],
            xruns = a[20].toInt(),
            source = a[21].toInt(),
            micRunning = a[22] > 0.5f,
        )
    }
}
