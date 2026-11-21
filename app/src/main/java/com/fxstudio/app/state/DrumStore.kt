package com.fxstudio.app.state

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

private val drumJson = Json { ignoreUnknownKeys = true; encodeDefaults = true }

/**
 * Persists the Drums section in its own file (drums.json), debounced. The rack state (state.json)
 * and the presets (presets.json) are never touched by it.
 */
class DrumStore(private val file: File, private val scope: CoroutineScope?) {
    private var job: Job? = null

    fun load(): DrumState = runCatching {
        if (file.exists()) drumJson.decodeFromString(DrumState.serializer(), file.readText()) else DrumState()
    }.getOrDefault(DrumState())

    @Synchronized
    fun save(state: DrumState) {
        val text = drumJson.encodeToString(DrumState.serializer(), state)
        if (scope == null) { writeAtomic(file, text); return }
        job?.cancel()
        job = scope.launch(Dispatchers.IO) {
            delay(400)
            writeAtomic(file, text)
        }
    }

    fun saveNow(state: DrumState) = writeAtomic(file, drumJson.encodeToString(DrumState.serializer(), state))

    companion object {
        fun encode(state: DrumState): String = drumJson.encodeToString(DrumState.serializer(), state)
        fun decode(text: String): DrumState = drumJson.decodeFromString(DrumState.serializer(), text)
    }
}

/** User samples stored as raw float32 little-endian interleaved PCM in app-private storage. */
class FileSampleStore(private val dir: File) : SampleStore {
    override fun write(slot: Int, audio: DecodedAudio): String {
        dir.mkdirs()
        val f = File(dir, "sample_$slot.f32")
        val bb = ByteBuffer.allocate(audio.frames * audio.channels * 4).order(ByteOrder.LITTLE_ENDIAN)
        for (i in 0 until audio.frames * audio.channels) bb.putFloat(audio.data[i])
        f.writeBytes(bb.array())
        return f.name
    }

    override fun read(sample: UserSample): DecodedAudio? = runCatching {
        val f = File(dir, sample.file)
        val bytes = f.readBytes()
        val n = minOf(bytes.size / 4, sample.frames * sample.channels)
        val bb = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        val data = FloatArray(n) { bb.getFloat() }
        DecodedAudio(data, n / sample.channels, sample.channels, sample.sampleRate)
    }.getOrNull()

    override fun delete(sample: UserSample) { File(dir, sample.file).delete() }
}
