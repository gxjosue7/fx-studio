package com.fxstudio.app.state

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File

private val djJson = Json { ignoreUnknownKeys = true; encodeDefaults = true }

/**
 * Persists the DJ Mode (library, marks, mixer) in its own file (dj.json). Saves are coalesced and
 * the JSON is encoded on the IO thread: moving a fader never serialises a big library on the UI thread.
 */
class DjStore(private val file: File, private val scope: CoroutineScope?) {
    private val lock = Any()
    private var pending: DjState? = null
    private var job: Job? = null

    fun load(): DjState = runCatching {
        if (file.exists()) decode(file.readText()) else DjState()
    }.getOrDefault(DjState())

    fun save(state: DjState) {
        if (scope == null) { writeAtomic(file, encode(state)); return }
        synchronized(lock) {
            pending = state
            if (job != null) return
            job = scope.launch(Dispatchers.IO) {
                while (true) {
                    delay(500)
                    val s = synchronized(lock) { pending.also { pending = null; if (it == null) job = null } } ?: break
                    runCatching { writeAtomic(file, encode(s)) }
                }
            }
        }
    }

    companion object {
        fun encode(state: DjState): String = djJson.encodeToString(DjState.serializer(), state)
        fun decode(text: String): DjState = djJson.decodeFromString(DjState.serializer(), text)
    }
}

/** Decoded waveform kept next to the PCM cache. */
class DjWave(val sampleRate: Int, val frames: Long, val peaks: ByteArray)

/**
 * Decoded-track cache (app cache dir): <key>.pcm (16-bit stereo, see DjTrack) + <key>.wf (peaks).
 * A decode in progress writes <key>.<n>.part and renames it when complete, so two decks loading the
 * same track never write the same file. Least recently used tracks are deleted above [maxBytes].
 */
class DjCache(val dir: File, private val maxBytes: Long = 2L * 1024 * 1024 * 1024) {
    fun pcm(key: String) = File(dir, "$key.pcm")
    fun wave(key: String) = File(dir, "$key.wf")
    fun part(key: String, n: Long) = File(dir.apply { mkdirs() }, "$key.$n.part")

    fun writeWave(key: String, w: DjWave) = runCatching {
        dir.mkdirs()
        val tmp = File(dir, "$key.wf.tmp")
        DataOutputStream(tmp.outputStream().buffered()).use { o ->
            o.writeInt(MAGIC); o.writeInt(w.sampleRate); o.writeLong(w.frames); o.writeInt(w.peaks.size); o.write(w.peaks)
        }
        moveReplacing(tmp, wave(key))
    }.isSuccess

    fun readWave(key: String): DjWave? = runCatching {
        DataInputStream(wave(key).inputStream().buffered()).use { i ->
            if (i.readInt() != MAGIC) return null
            val sr = i.readInt(); val frames = i.readLong(); val n = i.readInt()
            if (n < 0 || n > 50_000_000) return null
            DjWave(sr, frames, ByteArray(n).also { i.readFully(it) })
        }
    }.getOrNull()

    fun touch(key: String) { pcm(key).setLastModified(System.currentTimeMillis()) }

    fun delete(key: String) { pcm(key).delete(); wave(key).delete() }

    /** Interrupted decodes of a previous run. */
    fun clearParts() { dir.listFiles { f -> f.name.endsWith(".part") }?.forEach { it.delete() } }

    /** Deletes least recently used tracks until the cache fits; [keep] (loaded tracks) is never deleted. */
    fun trim(keep: Set<String>) {
        val files = dir.listFiles { f -> f.name.endsWith(".pcm") }?.sortedBy { it.lastModified() } ?: return
        var total = files.sumOf { it.length() }
        for (f in files) {
            if (total <= maxBytes) break
            val key = f.name.removeSuffix(".pcm")
            if (key in keep) continue
            total -= f.length()
            delete(key)
        }
    }

    fun sizeBytes(): Long = dir.listFiles()?.sumOf { it.length() } ?: 0L

    private companion object { const val MAGIC = 0x46585746 }  // "FXWF"
}
