package com.fxstudio.app.state

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File
import java.io.RandomAccessFile
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Recording of the final DJ mix (decks + effects + sampler; never other apps or notifications: it is
 * the app's own output, tapped inside the audio engine). WAV files live in the app's music folder;
 * they can be shared or copied to the phone's Music folder from the list.
 */
class DjRecorder(
    private val bridge: DjBridge,
    private val dir: File,
    private val clock: () -> Long = System::currentTimeMillis,
    private val minFreeBytes: Long = 200L * 1024 * 1024,
) {
    private val _state = MutableStateFlow(DjRecState())
    val state: StateFlow<DjRecState> = _state.asStateFlow()
    private val _recordings = MutableStateFlow<List<DjRecording>>(emptyList())
    val recordings: StateFlow<List<DjRecording>> = _recordings.asStateFlow()
    private val status = LongArray(6)

    val active: Boolean get() = _state.value.state == REC || _state.value.state == PAUSED

    /** Starts recording; returns an error message or null. The DJ engine must be running. */
    fun start(): String? {
        if (active) return null
        dir.mkdirs()
        val free = dir.usableSpace
        if (free in 1 until minFreeBytes) return "Pouco espaço livre para gravar (mínimo ${minFreeBytes / (1024 * 1024)} MB)"
        val name = "FXStudio-Mix-" + SimpleDateFormat("yyyy-MM-dd-HHmmss", Locale.US).format(Date(clock())) + ".wav"
        val f = File(dir, name)
        val rc = bridge.recStart(f.path)
        if (rc != 0) return "Não foi possível iniciar a gravação (${errorText(-rc)})"
        _state.value = DjRecState(REC, 0.0, 0, f.path, null)
        return null
    }

    fun pause(on: Boolean) {
        if (!active) return
        bridge.recPause(on)
        _state.value = _state.value.copy(state = if (on) PAUSED else REC)
    }

    /** Finishes the file; returns it (null if nothing was recording). */
    fun stop(): DjRecording? {
        if (!active && _state.value.state != ERROR) return null
        val frames = bridge.recStop()
        val path = _state.value.file
        _state.value = DjRecState()
        refresh()
        if (frames <= 0L) { path?.let { File(it).delete() }; refresh(); return null }
        return _recordings.value.firstOrNull { it.path == path }
    }

    fun cancel() {
        if (!active && _state.value.state != ERROR) return
        bridge.recCancel()
        _state.value = DjRecState()
        refresh()
    }

    /** Polled with the DJ state: duration, drops, storage errors (the file is closed on error). */
    fun poll(): String? {
        if (_state.value.state == IDLE) return null
        bridge.recStatus(status)
        val sr = if (status[4] > 0) status[4] else 48000L
        val secs = status[1].toDouble() / sr
        val st = status[0].toInt()
        if (st == ERROR || status[5] == 1L) {
            val msg = if (status[5] == 1L) "Gravação encerrada: limite de tamanho do WAV (≈6 h) atingido"
            else "Gravação interrompida: ${errorText(status[3].toInt())}. O arquivo foi salvo até esse ponto."
            stop()
            return msg
        }
        _state.value = _state.value.copy(state = if (st == PAUSED) PAUSED else REC, seconds = secs, dropped = status[2])
        return null
    }

    fun refresh() {
        val files = dir.listFiles { f -> f.isFile && f.name.endsWith(".wav") }?.toList().orEmpty()
        _recordings.value = files.sortedByDescending { it.lastModified() }.map { f ->
            DjRecording(f.path, f.name, f.length(), wavSeconds(f), f.lastModified())
        }
    }

    fun delete(path: String) {
        if (_state.value.file == path && active) return
        File(path).delete()
        refresh()
    }

    companion object {
        const val IDLE = 0; const val REC = 1; const val PAUSED = 2; const val ERROR = 3

        fun errorText(errno: Int): String = when (errno) {
            28 -> "armazenamento cheio"
            13 -> "sem permissão de escrita"
            2 -> "pasta inexistente"
            16 -> "já está gravando"
            38 -> "motor de áudio indisponível"
            0 -> "erro desconhecido"
            else -> "erro $errno"
        }

        /** Duration from the WAV header (data bytes / byte rate). */
        fun wavSeconds(f: File): Double = runCatching {
            RandomAccessFile(f, "r").use { r ->
                if (r.length() < 44) return 0.0
                val h = ByteArray(44)
                r.readFully(h)
                fun u32(o: Int) = (h[o].toLong() and 0xFF) or ((h[o + 1].toLong() and 0xFF) shl 8) or ((h[o + 2].toLong() and 0xFF) shl 16) or ((h[o + 3].toLong() and 0xFF) shl 24)
                val rate = u32(28)
                val data = u32(40)
                if (rate <= 0) 0.0 else data.toDouble() / rate
            }
        }.getOrDefault(0.0)
    }
}
