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
    /** Beat grid: seconds of the first downbeat (with [bpm]). */
    val firstBeat: Double = 0.0,
    /** 0..1 confidence of the automatic detection (0 when manual / unknown). */
    val bpmConfidence: Float = 0f,
    /** Where the tempo came from: 0 unknown, 1 analysis, 2 manual (tap / typed / x2). */
    val bpmSource: Int = 0,
    /** Tempo changes along the track: the grid is an average (shown as such). */
    val variableTempo: Boolean = false,
    /** The user moved the grid (first beat): a new analysis keeps it. */
    val gridEdited: Boolean = false,
    val analysisVersion: Int = 0,
    /** Musical key: 0..11 = C..B major, 12..23 = C..B minor, -1 = unknown (see [DjKeys]). */
    val key: Int = -1,
    val keyConfidence: Float = 0f,
    /**
     * Where the user filed the track: id of a [DjCollection], a folder (tree URI) of the library,
     * "" for "no folder" or null for "wherever it came from" (its [folder], if any).
     */
    val collection: String? = null,
)

/** A folder the user created inside the app (a label for tracks: files are never moved or copied). */
@Serializable
data class DjCollection(val id: String, val name: String, val createdAt: Long = 0L)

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
    val sync: Boolean = false,
    /** Tempo changes keep the pitch (WSOLA key lock; direct while scratching). */
    val keyLock: Boolean = false,
    /** Sent to the headphone cue (pre-fader listen). */
    val pfl: Boolean = false,
) {
    fun assign(deck: Int): Int = if (xfAssign in 0..2) xfAssign else if (deck == 0) 0 else 2
}

@Serializable
data class DjState(
    val library: List<DjTrackEntry> = emptyList(),
    val folders: List<String> = emptyList(),
    /** Folders created by the user. */
    val collections: List<DjCollection> = emptyList(),
    /** Names the user gave to imported folders (tree URI -> name). */
    val folderNames: Map<String, String> = emptyMap(),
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
    val quantize: Boolean = true,
    /** Deck that leads SYNC (0 = A, 1 = B). */
    val syncMaster: Int = 0,
    /** FX slots: deck A 0-1, deck B 0-1, master 0-1 (see [DjFx.index]). Never restored "on". */
    val fx: List<DjFxSlot> = List(6) { DjFxSlot() },
    val sampler: DjSamplerSettings = DjSamplerSettings(),
    val cue: DjCueSettings = DjCueSettings(),
    /** Performance effects on the 16 PERF pads of each deck ([DjPerf] ids); empty / missing = [DjPerf.DEFAULT_PADS]. */
    val perfPads: List<List<Int>> = emptyList(),
    /** HOLD effects stay on after the finger leaves (press again to stop). */
    val perfLatch: Boolean = false,
    /** Effects on the 8 FX pads of each deck (effect ids); empty / missing = the defaults of [DjFx.QUICK]. */
    val quickFx: List<List<String>> = emptyList(),
    /** 0 = saved before REV took the 8th FX pad (1.7.1): a saved 8th pad that is still the old default (tape_stop) becomes REV once. */
    val quickFxVersion: Int = 0,
    /**
     * The free bank (MEUS): 16 pads per deck (two pages of 8, SHIFT = the second), empty by default, each one holding whatever the user picked: a chain effect id,
     * [DjFx.REV], or "perf:<id>" ([DjPerf] performance effect). "" / missing = empty pad.
     */
    val customPads: List<List<String>> = emptyList(),
)

@Serializable
data class DjFxSlot(
    val effectId: String? = null,
    val enabled: Boolean = false,
    val mix: Float = 1f,
    /** Parameter values by parameter id (defaults when missing). */
    val params: Map<String, Float> = emptyMap(),
    /** Beat division for time/rate parameters (0 = free, in Hz / ms). */
    val beats: Float = 0f,
)

@Serializable
data class DjSamplerSettings(
    val gainDb: Float = 0f,
    /** Live pad quantize on the deck grid: 0 off, 1 = 1/16, 2 = 1/8, 3 = 1/4, 4 = 1 bar. */
    val quantize: Int = 2,
    /** The drum machine follows the decks' tempo and bar phase. */
    val syncMachine: Boolean = true,
)

/** Recorder state shown in the DJ screen. */
data class DjRecState(
    val state: Int = 0,          // 0 idle, 1 recording, 2 paused, 3 error
    val seconds: Double = 0.0,
    val dropped: Long = 0,
    val file: String? = null,
    val error: String? = null,
)

/** A finished mix recording. */
data class DjRecording(val path: String, val name: String, val bytes: Long, val seconds: Double, val modified: Long)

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
    /** Beat position on the grid (beats since the first beat), null without grid. */
    val beat: Double? = null,
    /** Pitch actually applied (the master's tempo while synced). */
    val effPitch: Float = 0f,
    /** Seconds where the track continues underneath a roll / censor, null if none. */
    val slip: Double? = null,
    val phaseError: Float = 0f,
    val synced: Boolean = false,
    val rolling: Boolean = false,
    val reverse: Boolean = false,
    /** Running motion performance effect ([DjPerf] id), -1 = none. */
    val motion: Int = -1,
    /** Bit k = post performance effect [DjPerf.GATE_8] + k is on. */
    val perfPost: Int = 0,
    /** An echo / reverb OUT tail is ringing. */
    val tail: Boolean = false,
) {
    fun perfActive(id: Int): Boolean = motion == id || (id >= DjPerf.GATE_8 && (perfPost shr (id - DjPerf.GATE_8)) and 1 != 0)
    companion object {
        const val SIZE = 25
        fun from(a: DoubleArray): DeckLive {
            if (a.size < 18) return DeckLive()
            val f = a[2].toInt()
            val ext = a.size >= SIZE
            return DeckLive(a[0], a[1], f and 1 != 0, f and 2 != 0, f and 4 != 0, f and 8 != 0, f and 16 != 0, f and 32 != 0,
                a[3], a[4], a[5], a[6].toFloat(), a[7].toFloat(), a[8].toLong(), a[9].toFloat(), (10 until 18).map { a[it] },
                beat = if (ext && a[18] > -1e8) a[18] else null,
                effPitch = if (ext) a[19].toFloat() else 0f,
                slip = if (ext && a[20] >= 0.0) a[20] else null,
                phaseError = if (ext) a[21].toFloat() else 0f,
                synced = f and 64 != 0, rolling = f and 128 != 0, reverse = f and 256 != 0,
                motion = if (a.size >= 25) a[22].toInt() - 1 else -1,
                perfPost = if (a.size >= 25) a[23].toInt() else 0,
                tail = a.size >= 25 && a[24] > 0.5)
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
    val analyzing: Boolean = false,
) {
    override fun equals(other: Any?) = other is DeckLoad && trackId == other.trackId && progress == other.progress &&
        decoding == other.decoding && error == other.error && peakCount == other.peakCount && title == other.title &&
        analyzing == other.analyzing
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
    const val JOG_MOVE = 16; const val SET_CUE = 17; const val ROLL_START = 18; const val ROLL_END = 19; const val REVERSE = 20; const val PERF = 21
}

/** Deck parameters (must match DjEngine::DeckParam) and globals. */
object DjParam {
    const val PITCH = 0; const val TRIM = 1; const val EQ_LOW = 2; const val EQ_MID = 3; const val EQ_HIGH = 4; const val FILTER = 5
    const val FADER = 6; const val XF_ASSIGN = 7; const val BPM = 8; const val FIRST_BEAT = 9; const val SYNC = 10; const val KEY_LOCK = 11
    const val PFL = 12
    const val G_CROSSFADER = 0; const val G_CURVE = 1; const val G_MASTER = 2; const val G_QUANTIZE = 3; const val G_SYNC_MASTER = 4
    const val G_CUE_MIX = 5; const val G_CUE_LEVEL = 6; const val G_CUE_MODE = 7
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
    /** Analysis of a decoded track: [bpm, firstBeat, confidence, variable, bpmMin, bpmMax, beatsPerBar, version, key, keyConfidence]. */
    fun analyze(handle: Long, out: DoubleArray): Boolean = false
    fun setFx(target: Int, slot: Int, effect: Int): Boolean = true
    fun setFxEnabled(target: Int, slot: Int, on: Boolean) {}
    fun setFxMix(target: Int, slot: Int, mix: Float) {}
    fun setFxParam(target: Int, slot: Int, param: Int, value: Float) {}
    fun setSamplerGain(db: Float) {}
    /** 0 = recording, negative errno otherwise. */
    fun recStart(path: String): Int = -38
    fun recPause(on: Boolean) {}
    fun recStop(): Long = 0L
    fun recCancel() {}
    /** [state, frames, dropped, errno, sampleRate, limitReached] */
    fun recStatus(out: LongArray) {}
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

    private val diacritics = Regex("\\p{M}+")

    fun normalize(s: String): String = Normalizer.normalize(s, Normalizer.Form.NFD).replace(diacritics, "").lowercase()

    /** Where a track is shown: the folder key (user folder id or imported tree URI), null = loose. */
    fun collectionOf(e: DjTrackEntry): String? = when (e.collection) { null -> e.folder; "" -> null; else -> e.collection }

    /** One folder of the library as the browser shows it. */
    data class Folder(val key: String, val name: String, val user: Boolean, val count: Int)

    /** "primary:Music/Sets" for a tree URI. */
    fun folderLabel(tree: String): String {
        val raw = tree.substringAfterLast("/tree/", tree)
        val id = runCatching { java.net.URLDecoder.decode(raw.replace("+", "%2B"), "UTF-8") }.getOrDefault(raw)
        return id.substringAfter(':', id).ifBlank { id }
    }

    fun folderName(s: DjState, key: String): String =
        s.collections.firstOrNull { it.id == key }?.name ?: s.folderNames[key]?.takeIf { it.isNotBlank() } ?: folderLabel(key)

    /** Every folder (the user's and the imported ones) with its track count, by name. */
    fun folders(s: DjState): List<Folder> {
        val counts = HashMap<String, Int>()
        for (e in s.library) collectionOf(e)?.let { counts.merge(it, 1, Int::plus) }
        val all = s.collections.map { Folder(it.id, it.name, true, counts[it.id] ?: 0) } +
            s.folders.map { Folder(it, folderName(s, it), false, counts[it] ?: 0) }
        return all.sortedBy { normalize(it.name) }
    }

    fun isFolderKey(s: DjState, key: String): Boolean = s.collections.any { it.id == key } || key in s.folders

    fun filter(entries: List<DjTrackEntry>, query: String, sort: DjSort): List<DjTrackEntry> {
        val terms = normalize(query).split(' ').filter { it.isNotBlank() }
        val f = if (terms.isEmpty()) entries else entries.filter { e ->
            val hay = normalize(e.title + " " + e.artist + " " + e.album)
            terms.all { it in hay }
        }
        // sort keys are computed once per track, not once per comparison
        return when (sort) {
            DjSort.RECENT -> f.sortedByDescending { it.addedAt }
            DjSort.TITLE -> f.map { normalize(it.title) to it }.sortedBy { it.first }.map { it.second }
            DjSort.ARTIST -> f.map { Triple(normalize(it.artist).ifBlank { "\uffff" }, normalize(it.title), it) }
                .sortedWith(compareBy({ it.first }, { it.second })).map { it.third }
            DjSort.BPM -> f.map { Triple(if (it.bpm > 0f) it.bpm else Float.MAX_VALUE, normalize(it.title), it) }
                .sortedWith(compareBy({ it.first }, { it.second })).map { it.third }
            DjSort.DURATION -> f.sortedBy { it.durationMs }
            DjSort.PLAYED -> f.sortedWith(compareByDescending<DjTrackEntry> { it.playCount }.thenByDescending { it.lastPlayedAt })
        }
    }

    /** Which entries of the library the browser lists. */
    enum class Filter(val label: String) { ALL("TODOS"), FOLDERS("PASTAS"), FILES("ARQUIVOS") }

    sealed interface Item {
        data class Dir(val folder: Folder) : Item
        data class Track(val entry: DjTrackEntry) : Item
    }

    /**
     * What the library browser shows. [open] = inside a folder: its tracks. Otherwise: ARQUIVOS = every
     * track; PASTAS = the folders; TODOS = the folders, then the tracks that are in no folder. A search
     * looks at folder names (TODOS, PASTAS) and at every track (TODOS, ARQUIVOS).
     */
    fun browse(s: DjState, filter: Filter, query: String, sort: DjSort, open: String?): List<Item> {
        if (open != null) return filter(s.library.filter { collectionOf(it) == open }, query, sort).map { Item.Track(it) }
        val terms = normalize(query).split(' ').filter { it.isNotBlank() }
        val dirs = folders(s).filter { f -> terms.isEmpty() || normalize(f.name).let { n -> terms.all { it in n } } }.map { Item.Dir(it) }
        return when (filter) {
            Filter.FILES -> filter(s.library, query, sort).map { Item.Track(it) }
            Filter.FOLDERS -> dirs
            Filter.ALL -> dirs + filter(if (terms.isEmpty()) s.library.filter { collectionOf(it) == null } else s.library, query, sort).map { Item.Track(it) }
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


/** Musical keys in standard and Camelot notation (pure). */
object DjKeys {
    private val names = listOf("C", "C#", "D", "Eb", "E", "F", "F#", "G", "Ab", "A", "Bb", "B")
    fun name(key: Int): String = if (key !in 0..23) "—" else names[key % 12] + if (key >= 12) "m" else ""
    /** Camelot code (C major = 8B, A minor = 8A). */
    fun camelot(key: Int): String {
        if (key !in 0..23) return "—"
        val pc = key % 12
        val major = if (key < 12) pc else (pc + 3) % 12
        val n = ((7 * major) % 12 + 7) % 12 + 1
        return "$n" + if (key >= 12) "A" else "B"
    }
    /** Key heard after a speed change without key lock (semitones = 12·log2(1 + pitch), rounded). */
    fun shifted(key: Int, pitch: Float, keyLock: Boolean): Int {
        if (key !in 0..23 || keyLock) return key
        val semis = kotlin.math.round(12.0 * kotlin.math.ln(1.0 + pitch) / kotlin.math.ln(2.0)).toInt()
        val pc = ((key % 12 + semis) % 12 + 12) % 12
        return pc + if (key >= 12) 12 else 0
    }
    /** Harmonic mixing on the Camelot wheel: same code, ±1 number, or the relative major/minor. */
    fun compatible(a: Int, b: Int): Boolean {
        if (a !in 0..23 || b !in 0..23) return false
        val ca = camelot(a); val cb = camelot(b)
        val na = ca.dropLast(1).toInt(); val nb = cb.dropLast(1).toInt()
        val sameMode = ca.last() == cb.last()
        val d = ((na - nb) % 12 + 12) % 12
        return (sameMode && (d == 0 || d == 1 || d == 11)) || (!sameMode && d == 0)
    }
}
