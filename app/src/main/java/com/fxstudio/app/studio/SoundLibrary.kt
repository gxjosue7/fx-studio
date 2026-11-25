package com.fxstudio.app.studio

import com.fxstudio.app.state.DecodedAudio
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.coroutines.CoroutineContext

/** One of the 4 loop slots of the DJ Mode. */
data class LoopSlot(val itemId: String? = null, val name: String = "", val playing: Boolean = false, val waiting: Boolean = false,
                    val phase: Float = 0f, val gainDb: Float = 0f, val keyLock: Boolean = true, val quant: Int = QUANT_BAR) {
    companion object { const val QUANT_FREE = 0; const val QUANT_BEAT = 1; const val QUANT_BAR = 2 }
}

/**
 * Sound Packs: factory packs (rendered by the native SoundFactory on demand), user packs with
 * imported sounds, search / filters, preview, a sound on a Drum Pad (same sample slots as the
 * Drums), and 4 loop slots on the DJ Mode's beat clock. No new engine and no second sample store:
 * pads go through DrumController.importSample, loops through the DjEngine's LoopPlayer.
 */
class SoundLibrary(
    private val bridge: StudioBridge,
    initial: SoundStoreState,
    private val persist: (SoundStoreState) -> Unit,
    private val userDir: File,
    private val preview: SoundPreview,
    private val scope: CoroutineScope,
    private val io: CoroutineContext = Dispatchers.IO,
    /** Drum pads: (name, audio, pad) → sample slot, -1 when the sample slots are full. */
    private val toPad: (String, DecodedAudio, Int) -> Int = { _, _, _ -> -1 },
    /** Reads back an imported WAV (SampleDecoder.parseWav on the phone). */
    private val readWav: (File) -> DecodedAudio? = { null },
    private val sampleRate: () -> Int = { 48000 },
    /** DJ Sound FX of the native catalog (packs per category). */
    sfxCatalog: List<SfxEntry> = emptyList(),
) {
    private val sfxPacks = SfxPacks.build(sfxCatalog)
    private val _store = MutableStateFlow(initial)
    val store: StateFlow<SoundStoreState> = _store.asStateFlow()
    private val _filter = MutableStateFlow(SoundFilter())
    val filter: StateFlow<SoundFilter> = _filter.asStateFlow()
    private val _loops = MutableStateFlow(List(SLOTS) { LoopSlot() })
    val loops: StateFlow<List<LoopSlot>> = _loops.asStateFlow()
    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message.asStateFlow()
    private val _previewing = MutableStateFlow<String?>(null)
    val previewing: StateFlow<String?> = _previewing.asStateFlow()
    private val cache = LinkedHashMap<String, DecodedAudio>(16, 0.75f, true)
    private var cacheBytes = 0L

    fun consumeMessage() { _message.value = null }

    val packs: List<SoundPack> get() = FactoryPacks.packs + sfxPacks + _store.value.packs

    fun pack(id: String): SoundPack? = packs.firstOrNull { it.id == id }
    fun item(id: String?): SoundItem? = id?.let { i -> packs.firstNotNullOfOrNull { p -> p.items.firstOrNull { it.id == i } } }

    fun setFilter(f: SoundFilter) { _filter.value = f }

    fun results(f: SoundFilter = _filter.value): List<SoundItem> = packs.flatMap { p -> p.items.filter { f.matches(it, p.name) } }

    // ------------------------------------------------------------------ audio
    /** Stereo/mono float audio of an item (rendered or read from storage); null if unavailable. */
    suspend fun audio(i: SoundItem): DecodedAudio? {
        synchronized(cache) { cache[i.id]?.let { return it } }
        val a = withContext(io) {
            if (i.file != null) readWav(File(i.file))
            else if (i.sfx != null) {
                val sr = sampleRate()
                val d = bridge.renderSfx(i.sfx, sr.toFloat())
                if (d.isEmpty()) null else DecodedAudio(d, d.size / 2, 2, sr.toFloat())
            } else {
                val g = i.packGenre ?: return@withContext null
                val k = i.soundKind ?: return@withContext null
                val sr = sampleRate()
                val d = bridge.render(g.ordinal, k.ordinal, i.bpm, i.bars, i.root, i.minor, i.variant, i.seed, sr.toFloat())
                if (d.isEmpty()) null else DecodedAudio(d, d.size / 2, 2, sr.toFloat())
            }
        } ?: return null
        synchronized(cache) {
            cache[i.id] = a
            cacheBytes += a.data.size * 4L
            val it = cache.entries.iterator()
            while (cacheBytes > CACHE_BYTES && it.hasNext()) { val e = it.next(); if (e.key == i.id) continue; cacheBytes -= e.value.data.size * 4L; it.remove() }
        }
        return a
    }

    fun preview(i: SoundItem) {
        if (_previewing.value == i.id) { stopPreview(); return }
        scope.launch {
            val a = audio(i) ?: run { _message.value = "Som indisponível"; return@launch }
            val stereo = if (a.channels == 2) a.data else FloatArray(a.frames * 2) { a.data[it / 2] }
            preview.play(stereo, a.frames, a.sampleRate.toInt())
            _previewing.value = i.id
        }
    }

    fun stopPreview() { preview.stop(); _previewing.value = null }

    // ------------------------------------------------------------------ pads
    fun assignToPad(i: SoundItem, pad: Int) {
        scope.launch {
            val a = audio(i) ?: run { _message.value = "Som indisponível"; return@launch }
            val slot = toPad(i.name, a, pad)
            _message.value = if (slot >= 0) "${i.name} → pad ${pad + 1}" else "Sem espaço para mais samples (apague um nos Drums)"
        }
    }

    // ------------------------------------------------------------------ DJ loops
    fun loadLoop(i: SoundItem, slot: Int) {
        if (slot !in 0 until SLOTS) return
        if (!i.isLoop) { _message.value = "Só loops vão para os slots de loop"; return }
        scope.launch {
            val a = audio(i) ?: run { _message.value = "Som indisponível"; return@launch }
            val stereo = if (a.channels == 2) a.data else FloatArray(a.frames * 2) { a.data[it / 2] }
            bridge.loopSet(slot, stereo, a.frames, a.sampleRate, i.beats)
            val s = _loops.value[slot]
            bridge.loopGain(slot, s.gainDb)
            bridge.loopKeyLock(slot, s.keyLock)
            editLoop(slot) { it.copy(itemId = i.id, name = i.name, playing = false, waiting = false) }
            _message.value = "${i.name} no loop ${slot + 1}"
        }
    }

    fun clearLoop(slot: Int) {
        if (slot !in 0 until SLOTS) return
        bridge.loopSet(slot, null, 0, 0f, 0f)
        editLoop(slot) { LoopSlot(gainDb = it.gainDb, keyLock = it.keyLock, quant = it.quant) }
    }

    /** Starts on the next bar / beat of the playing deck (or at once without a deck clock). */
    fun playLoop(slot: Int) { val s = _loops.value.getOrNull(slot) ?: return; if (s.itemId != null) bridge.loopPlay(slot, s.quant) }
    fun stopLoop(slot: Int, atEnd: Boolean = true) { if (slot in 0 until SLOTS) bridge.loopStop(slot, atEnd) }
    fun toggleLoop(slot: Int) { val s = _loops.value.getOrNull(slot) ?: return; if (s.playing || s.waiting) stopLoop(slot) else playLoop(slot) }
    fun setLoopGain(slot: Int, db: Float) { val v = db.coerceIn(-40f, 6f); bridge.loopGain(slot, v); editLoop(slot) { it.copy(gainDb = v) } }
    fun setLoopKeyLock(slot: Int, on: Boolean) { bridge.loopKeyLock(slot, on); editLoop(slot) { it.copy(keyLock = on) } }
    fun setLoopQuant(slot: Int, q: Int) = editLoop(slot) { it.copy(quant = q.coerceIn(0, 2)) }

    private val loopBuf = FloatArray(SLOTS * 3)
    /** Reads the loop slots from the engine (UI poll). */
    fun poll() {
        bridge.loopState(loopBuf)
        val l = _loops.value
        val n = l.mapIndexed { k, s ->
            val f = loopBuf[k * 3].toInt()
            s.copy(playing = f and 2 != 0, waiting = f and 4 != 0, phase = loopBuf[k * 3 + 1])
        }
        if (n != l) _loops.value = n
    }

    private fun editLoop(slot: Int, f: (LoopSlot) -> LoopSlot) {
        _loops.value = _loops.value.toMutableList().also { it[slot] = f(it[slot]) }
    }

    // ------------------------------------------------------------------ user packs and import
    private fun edit(f: (SoundStoreState) -> SoundStoreState) {
        val n = f(_store.value)
        if (n == _store.value) return
        _store.value = n
        persist(n)
    }

    fun createPack(name: String): String? {
        val n = name.trim().take(40)
        if (n.isEmpty()) return null
        val id = "user_${System.nanoTime().toString(36)}"
        edit { it.copy(packs = it.packs + SoundPack(id, n, PackOrigin.USER, license = "Sons importados pelo usuário")) }
        return id
    }

    fun deletePack(id: String) {
        val p = _store.value.packs.firstOrNull { it.id == id } ?: return
        p.items.mapNotNull { it.file }.forEach { File(it).delete() }
        edit { it.copy(packs = it.packs.filterNot { x -> x.id == id }) }
    }

    fun deleteItem(id: String) {
        val it0 = _store.value.packs.flatMap { it.items }.firstOrNull { it.id == id } ?: return
        it0.file?.let { File(it).delete() }
        edit { s -> s.copy(packs = s.packs.map { p -> p.copy(items = p.items.filterNot { it.id == id }) }) }
    }

    fun toggleFavorite(id: String) = edit { s -> s.copy(favorites = if (id in s.favorites) s.favorites - id else s.favorites + id) }

    /**
     * Adds a decoded file to a user pack. Rejects what the engine cannot use well (with a reason):
     * silence, shorter than 50 ms, longer than [MAX_IMPORT_S]. Loops: the tempo is inferred from the
     * length (1/2/4/8 bars between 70 and 180 BPM) when [bpm] is not given.
     */
    fun import(name: String, audio: DecodedAudio?, error: String?, packId: String?, asLoop: Boolean, bpm: Float = 0f): SoundItem? {
        if (audio == null) { _message.value = "Formato incompatível: ${error ?: "arquivo não reconhecido"}"; return null }
        val secs = audio.frames / audio.sampleRate
        val reason = when {
            audio.channels !in 1..2 -> "canais não suportados (${audio.channels})"
            secs < 0.05f -> "curto demais (${(secs * 1000).toInt()} ms)"
            secs > MAX_IMPORT_S -> "longo demais para um sample (${secs.toInt()} s; máximo ${MAX_IMPORT_S.toInt()} s)"
            audio.data.all { kotlin.math.abs(it) < 1e-4f } -> "o arquivo está em silêncio"
            else -> null
        }
        if (reason != null) { _message.value = "Não importado: $reason"; return null }
        val pid = packId?.takeIf { p -> _store.value.packs.any { it.id == p } } ?: (_store.value.packs.firstOrNull { it.name == USER_PACK }?.id ?: createPack(USER_PACK)!!)
        val id = "u_${System.nanoTime().toString(36)}"
        userDir.mkdirs()
        val file = File(userDir, "$id.wav")
        if (!bridge.writeWav(file.path, audio.data, audio.channels, audio.sampleRate.toInt())) { _message.value = "Não foi possível salvar o som (espaço?)"; return null }
        val loopBpm = if (!asLoop) 0f else if (bpm > 0f) bpm else guessBpm(secs)
        val bars = if (loopBpm > 0f) maxOf(1, kotlin.math.round(secs * loopBpm / 240f).toInt()) else 1
        val item = SoundItem(id, pid, name.take(40).ifBlank { "Som" }, genre = "", kind = (if (asLoop) SoundKind.DRUM_LOOP else SoundKind.PERC).name,
            bpm = loopBpm, bars = bars, file = file.path, durationS = secs, tags = listOf("importado"))
        edit { s -> s.copy(packs = s.packs.map { p -> if (p.id == pid) p.copy(items = p.items + item) else p }) }
        _message.value = "Importado: ${item.name}" + if (asLoop) " · ${"%.1f".format(loopBpm)} BPM, $bars compasso(s)" else ""
        return item
    }

    companion object {
        const val SLOTS = 4
        const val MAX_IMPORT_S = 60f
        const val USER_PACK = "Meus sons"
        private const val CACHE_BYTES = 64L * 1024 * 1024

        /** Tempo of a loop from its length: the bar count (1, 2, 4, 8) that gives a BPM in 70..180, closest to 120. */
        fun guessBpm(seconds: Float): Float {
            if (seconds <= 0f) return 0f
            return listOf(1, 2, 4, 8).map { it * 240f / seconds }.filter { it in 70f..180f }.minByOrNull { kotlin.math.abs(it - 120f) } ?: 0f
        }
    }
}
