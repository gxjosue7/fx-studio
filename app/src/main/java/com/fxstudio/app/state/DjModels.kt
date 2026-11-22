package com.fxstudio.app.state

import kotlinx.serialization.Serializable
import java.security.MessageDigest
import java.text.Normalizer

/** A local audio file in the DJ library (picked through the Android file/folder picker). */
@Serializable
data class DjTrackEntry(
    /** Stable id derived from the document URI. */
    val id: String,
    val uri: String,
    val title: String,
    val artist: String = "",
    val album: String = "",
    val durationMs: Long = 0L,
    val addedAt: Long = 0L,
    val lastPlayedAt: Long = 0L,
    val playCount: Int = 0,
    /** Tempo of the track when known (manual/tap now; analysis in a later stage). 0 = unknown. */
    val bpm: Float = 0f,
    /** Folder (tree URI) the track came from, if added with a folder. */
    val folder: String? = null,
)

/** Per-track performance data that survives app restarts. */
@Serializable
data class DjTrackMarks(
    val cue: Double = 0.0,
    /** 8 hot cues in seconds (-1 = empty). */
    val hotCues: List<Double> = List(8) { -1.0 },
)

@Serializable
data class DjDeckSettings(
    val pitch: Float = 0f,          // speed fraction (-0.5..0.5)
    val pitchRange: Float = 0.08f,  // fader range: 0.08 / 0.16 / 0.5
    val trimDb: Float = 0f,
    val eqLow: Float = 0f,
    val eqMid: Float = 0f,
    val eqHigh: Float = 0f,
    val filter: Float = 0f,
    val fader: Float = 1f,
    /** Crossfader side: 0 = A, 1 = THRU, 2 = B; -1 = the deck's own side (A for deck 1, B for deck 2). */
    val xfAssign: Int = -1,
) {
    fun assign(deck: Int): Int = if (xfAssign in 0..2) xfAssign else if (deck == 0) 0 else 2
}

@Serializable
data class DjState(
    val library: List<DjTrackEntry> = emptyList(),
    val folders: List<String> = emptyList(),
    /** Most recent first (track ids). */
    val history: List<String> = emptyList(),
    val marks: Map<String, DjTrackMarks> = emptyMap(),
    val decks: List<DjDeckSettings> = listOf(DjDeckSettings(), DjDeckSettings()),
    /** Track id loaded on each deck (restored lazily, never auto-played). */
    val loaded: List<String?> = listOf(null, null),
    val crossfader: Float = 0f,
    /** 0 smooth (equal power), 1 linear, 2 sharp (scratch). */
    val crossfaderCurve: Int = 0,
    val masterDb: Float = 0f,
)

/** Live state of one deck read from the engine. */
data class DeckLive(
    val position: Double = 0.0,
    val length: Double = 0.0,
    val loaded: Boolean = false,
    val playing: Boolean = false,
    val complete: Boolean = false,
    val scratching: Boolean = false,
    val loopActive: Boolean = false,
    val buffering: Boolean = false,
    val cue: Double = 0.0,
    val loopIn: Double = -1.0,
    val loopOut: Double = -1.0,
    val rate: Float = 0f,
    val peak: Float = 0f,
    val stampNs: Long = 0L,
    val masterPeak: Float = 0f,
    val hotCues: List<Double> = List(8) { -1.0 },
) {
    companion object {
        fun from(a: DoubleArray): DeckLive {
            if (a.size < 18) return DeckLive()
            val f = a[2].toInt()
            return DeckLive(a[0], a[1], f and 1 != 0, f and 2 != 0, f and 4 != 0, f and 8 != 0, f and 16 != 0, f and 32 != 0,
                a[3], a[4], a[5], a[6].toFloat(), a[7].toFloat(), a[8].toLong(), a[9].toFloat(), (10 until 18).map { a[it] })
        }
    }
}

/** Loading state of a deck (decoder side). */
data class DeckLoad(
    val trackId: String? = null,
    val title: String = "",
    val artist: String = "",
    val progress: Float = 0f,      // 0..1 decoded
    val decoding: Boolean = false,
    val error: String? = null,
    /** Waveform peaks (0..255), one per [Waveform.FRAMES_PER_PEAK] frames. */
    val peaks: ByteArray = ByteArray(0),
    val peakCount: Int = 0,
    val sampleRate: Float = 44100f,
    val durationS: Double = 0.0,
) {
    override fun equals(other: Any?) = other is DeckLoad && trackId == other.trackId && progress == other.progress &&
        decoding == other.decoding && error == other.error && peakCount == other.peakCount && title == other.title
    override fun hashCode() = (trackId?.hashCode() ?: 0) * 31 + peakCount
}

object Waveform {
    const val FRAMES_PER_PEAK = 512
}

/** Engine commands (must match DjEngine::Command). */
object DjCmd {
    const val PLAY = 0; const val PAUSE = 1; const val PLAY_PAUSE = 2; const val CUE_DOWN = 3; const val CUE_UP = 4; const val SEEK = 5
    const val HOT_SET = 6; const val HOT_JUMP = 7; const val HOT_DELETE = 8; const val LOOP_IN = 9; const val LOOP_OUT = 10
    const val LOOP_EXIT = 11; const val RELOOP = 12; const val AUTO_LOOP = 13; const val BEAT_JUMP = 14; const val JOG_TOUCH = 15
    const val JOG_MOVE = 16; const val SET_CUE = 17
}

/** Deck parameters (must match DjEngine::DeckParam) and globals. */
object DjParam {
    const val PITCH = 0; const val TRIM = 1; const val EQ_LOW = 2; const val EQ_MID = 3; const val EQ_HIGH = 4; const val FILTER = 5
    const val FADER = 6; const val XF_ASSIGN = 7; const val BPM = 8; const val FIRST_BEAT = 9
    const val G_CROSSFADER = 0; const val G_CURVE = 1; const val G_MASTER = 2
}

/** Native side of the DJ Mode (fake in JVM tests). Track handles are opaque native pointers. */
interface DjBridge {
    fun trackCreate(path: String, sampleRate: Float, capacityFrames: Long): Long = 0L
    fun trackOpen(path: String): Long = 0L
    fun trackAppend(handle: Long, data: ShortArray, frames: Int): Int = frames
    fun trackFinish(handle: Long) {}
    fun trackRelease(handle: Long) {}
    fun trackSetMarks(handle: Long, cue: Double, hotCues: DoubleArray) {}
    fun load(deck: Int, handle: Long) {}
    fun setParam(deck: Int, param: Int, value: Float) {}
    fun setGlobal(id: Int, value: Float) {}
    fun command(deck: Int, cmd: Int, index: Int = 0, value: Double = -1.0) {}
    fun pauseAll() {}
    fun collect() {}
    fun state(deck: Int, out: DoubleArray) {}
}

/**
 * Audio focus policy of the DJ Mode (pure, unit-tested): the DJ Mode takes the focus so other
 * players (Spotify) pause; a transient loss (call, navigation prompt) pauses the decks and resumes
 * the ones that were playing when the focus comes back; a permanent loss (user started another
 * player) pauses without resuming; "can duck" lowers the master by 12 dB.
 */
object DjFocusPolicy {
    sealed interface Action {
        data class Pause(val remember: Boolean) : Action
        data object Resume : Action
        data class Duck(val on: Boolean) : Action
        data object None : Action
    }
    const val LOSS = -1
    const val LOSS_TRANSIENT = -2
    const val LOSS_TRANSIENT_CAN_DUCK = -3
    const val GAIN = 1

    fun onChange(change: Int, ducked: Boolean): List<Action> = when (change) {
        GAIN -> listOfNotNull(if (ducked) Action.Duck(false) else null, Action.Resume)
        LOSS_TRANSIENT -> listOf(Action.Pause(remember = true))
        LOSS_TRANSIENT_CAN_DUCK -> listOf(Action.Duck(true))
        LOSS -> listOf(Action.Pause(remember = false))
        else -> listOf(Action.None)
    }
}

/** Progress of a library import (files or a folder). */
data class DjImport(val done: Int, val total: Int, val label: String)

enum class DjSort(val label: String) {
    RECENT("Recentes"), TITLE("Título"), ARTIST("Artista"), BPM("BPM"), DURATION("Duração"), PLAYED("Mais tocadas")
}

/** Pure library helpers (unit-tested). */
object DjLibrary {
    const val MAX_TRACKS = 5000
    const val MAX_HISTORY = 200
    private val audioExt = setOf("mp3", "m4a", "aac", "mp4", "flac", "wav", "ogg", "oga", "opus", "aif", "aiff", "3gp", "amr", "mka", "webm")

    /** Stable id of a document URI (also the base of the decoded-cache file name). */
    fun idFor(uri: String): String {
        val d = MessageDigest.getInstance("SHA-1").digest(uri.toByteArray())
        return d.take(8).joinToString("") { "%02x".format(it) }
    }

    /** Cache key: a file replaced under the same URI with another duration is decoded again. */
    fun cacheKey(e: DjTrackEntry): String = "${e.id}_${e.durationMs}"

    fun isAudio(name: String, mime: String?): Boolean =
        mime?.startsWith("audio/") == true || name.substringAfterLast('.', "").lowercase() in audioExt

    fun titleFromName(name: String): String = name.substringBeforeLast('.').ifBlank { name }

    fun normalize(s: String): String = Normalizer.normalize(s, Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "").lowercase()

    fun filter(entries: List<DjTrackEntry>, query: String, sort: DjSort): List<DjTrackEntry> {
        val terms = normalize(query).split(' ').filter { it.isNotBlank() }
        val f = if (terms.isEmpty()) entries else entries.filter { e ->
            val hay = normalize(e.title + " " + e.artist + " " + e.album)
            terms.all { it in hay }
        }
        return when (sort) {
            DjSort.RECENT -> f.sortedByDescending { it.addedAt }
            DjSort.TITLE -> f.sortedBy { normalize(it.title) }
            DjSort.ARTIST -> f.sortedWith(compareBy({ normalize(it.artist).ifBlank { "\uffff" } }, { normalize(it.title) }))
            DjSort.BPM -> f.sortedWith(compareBy({ if (it.bpm > 0f) it.bpm else Float.MAX_VALUE }, { normalize(it.title) }))
            DjSort.DURATION -> f.sortedBy { it.durationMs }
            DjSort.PLAYED -> f.sortedWith(compareByDescending<DjTrackEntry> { it.playCount }.thenByDescending { it.lastPlayedAt })
        }
    }

    /** m:ss (or h:mm:ss). */
    fun time(seconds: Double): String {
        val t = if (seconds.isFinite() && seconds > 0) seconds.toLong() else 0L
        val h = t / 3600; val m = (t / 60) % 60; val s = t % 60
        return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%d:%02d".format(m, s)
    }
}

/** Tap tempo: average of the last taps; a pause longer than 2 s starts over. */
class TapTempo(private val clock: () -> Long = System::currentTimeMillis) {
    private val taps = ArrayDeque<Long>()

    /** BPM once at least 4 taps are in (null before), rounded to 0.1. */
    fun tap(): Float? {
        val t = clock()
        if (taps.isNotEmpty() && t - taps.last() > 2000) taps.clear()
        taps.addLast(t)
        while (taps.size > 9) taps.removeFirst()
        if (taps.size < 4) return null
        val avg = (taps.last() - taps.first()).toDouble() / (taps.size - 1)
        if (avg <= 0) return null
        val bpm = 60000.0 / avg
        return if (bpm in 50.0..220.0) (Math.round(bpm * 10) / 10.0).toFloat() else null
    }
}
