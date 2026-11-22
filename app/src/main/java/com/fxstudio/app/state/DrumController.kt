package com.fxstudio.app.state

import com.fxstudio.app.engine.Catalog
import com.fxstudio.app.engine.DrumCatalog
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Decoded PCM (interleaved float, 1 or 2 channels). */
class DecodedAudio(val data: FloatArray, val frames: Int, val channels: Int, val sampleRate: Float)

/** Persistence of user samples (files in private storage; in-memory fake in tests). */
interface SampleStore {
    fun write(slot: Int, audio: DecodedAudio): String
    fun read(sample: UserSample): DecodedAudio?
    fun delete(sample: UserSample)
}

/**
 * State and actions of the Drums section (drum pads, kits, drum machine, drum effects).
 * The native engine is updated by diff (only changed values are sent), so editing one knob never
 * re-sends the whole kit and never re-creates effect instances that did not change.
 */
class DrumController(
    val catalog: DrumCatalog,
    private val rack: Catalog,
    private val bridge: DrumBridge,
    initial: DrumState,
    private val persist: (DrumState) -> Unit,
    private val samples: SampleStore? = null,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val lim = catalog.limits
    private val _state = MutableStateFlow(normalize(initial))
    val state: StateFlow<DrumState> = _state.asStateFlow()
    private val _playing = MutableStateFlow(false)
    val playing: StateFlow<Boolean> = _playing.asStateFlow()
    private val _recording = MutableStateFlow(false)
    val recording: StateFlow<Boolean> = _recording.asStateFlow()

    val kit: DrumKit get() = _state.value.working ?: DrumKit("none", "—")
    val pads: List<DrumPadState> get() = kit.pads

    // ---- shadows of what the native engine has -------------------------------------------------
    private val pushedSound = IntArray(lim.maxPads) { Int.MIN_VALUE }
    private val pushedParam = Array(lim.maxPads) { FloatArray(PAD_PARAMS) { Float.NaN } }
    private class SlotShadow(var effect: Int = Int.MIN_VALUE, var enabled: Boolean? = null, var mix: Float = Float.NaN,
                             val params: FloatArray = FloatArray(8) { Float.NaN })
    private val pushedSlots = HashMap<Int, SlotShadow>()
    private val pushedGlobals = HashMap<Int, Float>()
    private var pushedPattern: IntArray? = null
    private val pushedTrack = arrayOfNulls<Pair<Boolean, Boolean>>(lim.maxPads)
    private var lastPatternVersion = -1

    init { sync() }

    // ================================================================ normalisation / persistence
    private fun normalize(s0: DrumState): DrumState {
        val factory = DrumFactory.allKits(catalog)
        var kits = s0.kits.ifEmpty { factory }
        for (f in factory) if (kits.none { it.id == f.id }) kits = kits + f  // kits added by an update
        val kitId = s0.kitId.takeIf { id -> kits.any { it.id == id } } ?: kits.first().id
        val working = (s0.working?.takeIf { it.id == kitId } ?: kits.first { it.id == kitId }).let { it.copy(pads = it.pads.take(lim.maxPads)) }
        var patterns = s0.patterns.ifEmpty { DrumFactory.patterns }
        for (f in DrumFactory.patterns) if (patterns.none { it.id == f.id }) patterns = patterns + f
        var s = s0.copy(kits = kits, kitId = kitId, working = working, patterns = patterns)
        if (s0.version < 2) {
            // 1.0 sliders also reacted to vertical scrolling: Random Percussion / Humanize may have been
            // switched on by accident while scrolling the Drum Machine. Start them from zero once.
            s = s.copy(version = 2, seq = s.seq.copy(randomPerc = 0f, humanize = 0f))
        }
        if (s0.patternId == null && s0.pattern.tracks.isEmpty()) {
            val first = patterns.first()
            s = s.copy(patternId = first.id, pattern = DrumFactory.resolvePattern(first, working, catalog).copy(id = "work"),
                seq = s.seq.copy(bpm = first.bpm, swing = first.swing, steps = first.steps))
        }
        return s
    }

    private fun edit(f: (DrumState) -> DrumState) {
        val old = _state.value
        val n = f(old)
        if (n == old) return
        _state.value = n
        // Native pads are indexed by position: when the layout changes (other kit, reorder, delete,
        // duplicate) any running Repeat/Retrigger or scheduled roll would land on another instrument.
        if (layoutChanged(old, n)) bridge.resetPadStates()
        sync()
        persist(n)
    }

    private fun layoutChanged(a: DrumState, b: DrumState): Boolean =
        a.kitId != b.kitId || a.working?.pads?.map { it.id } != b.working?.pads?.map { it.id }

    private fun editKit(f: (DrumKit) -> DrumKit) = edit { it.copy(working = f(it.working ?: kit)) }

    // ================================================================ native sync
    /** Forgets what the engine has and sends everything again (engine restart / process start). */
    fun pushAll() {
        pushedSound.fill(Int.MIN_VALUE)
        pushedParam.forEach { it.fill(Float.NaN) }
        pushedSlots.clear()
        pushedGlobals.clear()
        pushedPattern = null
        pushedTrack.fill(null)
        sync()
    }

    private fun sync() {
        val s = _state.value
        val k = s.working ?: return
        for (i in 0 until lim.maxPads) syncPad(i, k.pads.getOrNull(i))
        for (g in 0 until catalog.groups.size) {
            val b = k.groups["$g"] ?: DrumBusState()
            val gid = catalog.groups[g].id
            global("group_volume_$gid", b.volumeDb)
            global("group_mute_$gid", if (b.mute) 1f else 0f)
            for (sl in 0 until lim.groupSlots) syncSlot(lim.targetGroup + g, sl, b.chain.getOrNull(sl))
        }
        for (sl in 0 until lim.masterSlots) syncSlot(lim.targetMaster, sl, k.master.chain.getOrNull(sl))
        global("master_volume", (k.master.volumeDb + s.masterVolumeDb).coerceIn(-40f, 6f))
        val se = k.sends
        global("reverb_return", se.reverbReturn); global("reverb_size", se.reverbSize); global("reverb_decay", se.reverbDecay)
        global("reverb_damping", se.reverbDamping); global("delay_return", se.delayReturn); global("delay_division", se.delayDivision.toFloat())
        global("delay_feedback", se.delayFeedback); global("delay_tone", se.delayTone)
        val q = s.seq
        global("bpm", q.bpm); global("swing", q.swing); global("steps", q.steps.toFloat()); global("loop", if (q.loop) 1f else 0f)
        global("quantize", q.quantize.toFloat()); global("humanize", q.humanize); global("random_perc", q.randomPerc)
        val pat = patternArray(s)
        if (!pat.contentEquals(pushedPattern)) { bridge.setPattern(pat); pushedPattern = pat }
        for (i in 0 until lim.maxPads) {
            val id = k.pads.getOrNull(i)?.id
            val t = (id != null && id in s.mute) to (id != null && id in s.solo)
            if (pushedTrack[i] != t) { bridge.setTrack(i, t.first, t.second); pushedTrack[i] = t }
        }
    }

    private fun global(id: String, v: Float) {
        val idx = catalog.global(id)
        if (idx < 0) return
        if (pushedGlobals[idx] != v) { bridge.setGlobal(idx, v); pushedGlobals[idx] = v }
    }

    fun soundIndex(sound: String): Int {
        if (sound.startsWith(SAMPLE_PREFIX)) {
            val slot = sound.removePrefix(SAMPLE_PREFIX).toIntOrNull() ?: return -1
            return if (_state.value.samples.any { it.slot == slot }) lim.sampleBase + slot else -1
        }
        return catalog.sound(sound)?.index ?: -1
    }

    private fun syncPad(i: Int, p: DrumPadState?) {
        val snd = p?.let { soundIndex(it.sound) } ?: -1
        if (snd != pushedSound[i]) { bridge.setSound(i, snd); pushedSound[i] = snd }
        if (p != null) {
            val def = catalog.sound(p.sound)
            val values = floatArrayOf(p.volumeDb, p.pan, p.pitch, p.decay, p.tone, p.attackMs, p.velSens,
                (if (p.choke >= 0) p.choke else def?.choke ?: 0).toFloat(), p.mode.ordinal.toFloat(), p.repeatRate.toFloat(),
                p.reverbSend, p.delaySend, p.group.toFloat(), p.noteFx.ordinal.toFloat(), p.noteRate.toFloat(), p.noteAmount)
            for (k in values.indices) {
                val idx = catalog.param(PARAM_IDS[k])
                if (idx < 0) continue
                if (pushedParam[i][k] != values[k]) { bridge.setParam(i, idx, values[k]); pushedParam[i][k] = values[k] }
            }
        }
        for (sl in 0 until lim.padSlots) syncSlot(i, sl, p?.chain?.getOrNull(sl))
    }

    private fun syncSlot(target: Int, slot: Int, st: FxSlotState?) {
        val key = target * 16 + slot
        val sh = pushedSlots.getOrPut(key) { SlotShadow() }
        val def = catalog.effectDef(st?.effectId, rack)
        val eff = if (def != null) catalog.chainIndex(def.id, rack) else -1
        if (eff != sh.effect) {
            if (sh.effect != Int.MIN_VALUE || eff != -1) bridge.setSlot(target, slot, eff)
            sh.effect = eff
            sh.enabled = null
            sh.mix = Float.NaN
            sh.params.fill(Float.NaN)
        }
        if (def == null || st == null) return
        if (sh.enabled != st.enabled) { bridge.setSlotEnabled(target, slot, st.enabled); sh.enabled = st.enabled }
        if (sh.mix != st.mix) { bridge.setSlotMix(target, slot, st.mix); sh.mix = st.mix }
        def.params.forEachIndexed { k, pd ->
            if (k >= sh.params.size) return@forEachIndexed
            val v = (st.params[pd.id] ?: pd.def).coerceIn(pd.min, pd.max)
            if (sh.params[k] != v) { bridge.setSlotParam(target, slot, k, v); sh.params[k] = v }
        }
    }

    private fun patternArray(s: DrumState): IntArray {
        val out = IntArray(lim.maxPads * lim.maxSteps)
        val k = s.working ?: return out
        k.pads.forEachIndexed { i, p ->
            val tr = s.pattern.tracks[p.id] ?: return@forEachIndexed
            for (st in 0 until minOf(lim.maxSteps, tr.size)) out[i * lim.maxSteps + st] = tr[st].coerceIn(0, 127)
        }
        return out
    }

    // ================================================================ playing
    fun trigger(pad: Int, velocity: Float = 1f) { if (pad in pads.indices) bridge.trigger(pad, velocity.coerceIn(0.05f, 1f)) }
    fun release(pad: Int) { if (pad in pads.indices) bridge.release(pad) }
    fun stopAll() = bridge.stopAll()
    fun perform(action: Int) = bridge.perform(action, 1f)

    // ================================================================ pads
    fun displayName(p: DrumPadState): String = p.name ?: soundName(p.sound)
    fun soundName(sound: String): String {
        if (sound.startsWith(SAMPLE_PREFIX)) {
            val slot = sound.removePrefix(SAMPLE_PREFIX).toIntOrNull()
            return _state.value.samples.firstOrNull { it.slot == slot }?.name ?: "Sample removido"
        }
        return catalog.sound(sound)?.name ?: sound
    }
    fun groupOf(p: DrumPadState): Int = if (p.group >= 0) p.group else if (p.sound.startsWith(SAMPLE_PREFIX)) DrumCatalog.G_PERC else catalog.sound(p.sound)?.group ?: DrumCatalog.G_PERC

    fun updatePad(i: Int, f: (DrumPadState) -> DrumPadState) = editKit { k ->
        if (i !in k.pads.indices) k else k.copy(pads = k.pads.mapIndexed { j, p -> if (j == i) f(p) else p })
    }

    fun setPadSound(i: Int, sound: String) = updatePad(i) { it.copy(sound = sound, choke = -1, group = -1) }

    private fun newPadId(k: DrumKit): String {
        var n = k.pads.size + 1
        while (k.pads.any { it.id == "p$n" }) n++
        return "p$n"
    }

    fun addPad(sound: String): Boolean {
        if (pads.size >= lim.maxPads) return false
        editKit { k -> k.copy(pads = k.pads + DrumPadState(id = newPadId(k), sound = sound)) }
        return true
    }

    fun duplicatePad(i: Int): Boolean {
        if (pads.size >= lim.maxPads || i !in pads.indices) return false
        editKit { k ->
            val src = k.pads[i]
            val copy = src.copy(id = newPadId(k), name = displayName(src) + " 2")
            k.copy(pads = k.pads.toMutableList().apply { add(i + 1, copy) })
        }
        return true
    }

    fun deletePad(i: Int) {
        val id = pads.getOrNull(i)?.id ?: return
        edit { s ->
            val k = s.working ?: return@edit s
            s.copy(working = k.copy(pads = k.pads.filterIndexed { j, _ -> j != i }), pattern = s.pattern.copy(tracks = s.pattern.tracks - id),
                mute = s.mute - id, solo = s.solo - id)
        }
    }

    fun movePad(i: Int, delta: Int) = editKit { k ->
        val j = i + delta
        if (i !in k.pads.indices || j !in k.pads.indices) k
        else k.copy(pads = k.pads.toMutableList().apply { val t = this[i]; this[i] = this[j]; this[j] = t })
    }

    /** Restores one pad as it is in the saved kit (or the factory kit). */
    fun resetPad(i: Int) {
        val p = pads.getOrNull(i) ?: return
        val s = _state.value
        val saved = s.kits.firstOrNull { it.id == s.kitId }?.pads?.firstOrNull { it.id == p.id }
            ?: DrumFactory.allKits(catalog).firstOrNull { it.id == s.kitId }?.pads?.firstOrNull { it.id == p.id }
            ?: DrumPadState(id = p.id, sound = p.sound)
        updatePad(i) { saved }
    }

    // ================================================================ effect slots
    private fun chainOf(t: SlotTarget, k: DrumKit): List<FxSlotState> = when (t) {
        is SlotTarget.Pad -> k.pads.getOrNull(t.index)?.chain.orEmpty()
        is SlotTarget.Group -> k.groups["${t.group}"]?.chain.orEmpty()
        SlotTarget.Master -> k.master.chain
    }

    fun slotCount(t: SlotTarget) = when (t) { is SlotTarget.Pad -> lim.padSlots; is SlotTarget.Group -> lim.groupSlots; SlotTarget.Master -> lim.masterSlots }
    fun slots(t: SlotTarget): List<FxSlotState> = chainOf(t, kit)

    private fun editChain(t: SlotTarget, f: (MutableList<FxSlotState>) -> Unit) = editKit { k ->
        val chain = chainOf(t, k).toMutableList().also(f).filter { it.effectId != null }.take(slotCount(t))
        when (t) {
            is SlotTarget.Pad -> if (t.index !in k.pads.indices) k else k.copy(pads = k.pads.mapIndexed { j, p -> if (j == t.index) p.copy(chain = chain) else p })
            is SlotTarget.Group -> k.copy(groups = k.groups + ("${t.group}" to (k.groups["${t.group}"] ?: DrumBusState()).copy(chain = chain)))
            SlotTarget.Master -> k.copy(master = k.master.copy(chain = chain))
        }
    }

    fun setSlotEffect(t: SlotTarget, slot: Int, effectId: String?) = editChain(t) { c ->
        val st = FxSlotState(effectId = effectId)
        if (effectId == null) { if (slot in c.indices) c.removeAt(slot) }
        else if (slot in c.indices) c[slot] = st else c.add(st)
    }

    fun setSlotEnabled(t: SlotTarget, slot: Int, on: Boolean) = editChain(t) { c -> if (slot in c.indices) c[slot] = c[slot].copy(enabled = on) }
    fun setSlotMix(t: SlotTarget, slot: Int, mix: Float) = editChain(t) { c -> if (slot in c.indices) c[slot] = c[slot].copy(mix = mix.coerceIn(0f, 1f)) }
    fun setSlotParam(t: SlotTarget, slot: Int, paramId: String, v: Float) = editChain(t) { c ->
        if (slot in c.indices) c[slot] = c[slot].copy(params = c[slot].params + (paramId to v))
    }
    fun resetSlotParams(t: SlotTarget, slot: Int) = editChain(t) { c -> if (slot in c.indices) c[slot] = c[slot].copy(params = emptyMap()) }
    fun moveSlot(t: SlotTarget, slot: Int, delta: Int) = editChain(t) { c ->
        val j = slot + delta
        if (slot in c.indices && j in c.indices) { val x = c[slot]; c[slot] = c[j]; c[j] = x }
    }

    /** Drum "All Off": every drum effect slot (pads, groups, master) switched off; settings kept. */
    fun drumFxAllOff() = editKit { k ->
        fun off(c: List<FxSlotState>) = c.map { it.copy(enabled = false) }
        k.copy(pads = k.pads.map { it.copy(chain = off(it.chain), noteFx = NoteFx.NONE) },
            groups = k.groups.mapValues { (_, b) -> b.copy(chain = off(b.chain)) }, master = k.master.copy(chain = off(k.master.chain)))
    }

    fun activeFxCount(): Int {
        val k = kit
        return k.pads.sumOf { p -> p.chain.count { it.enabled } + if (p.noteFx != NoteFx.NONE) 1 else 0 } +
            k.groups.values.sumOf { b -> b.chain.count { it.enabled } } + k.master.chain.count { it.enabled }
    }

    // ================================================================ buses / sends
    fun setGroupVolume(g: Int, db: Float) = editKit { k -> k.copy(groups = k.groups + ("$g" to (k.groups["$g"] ?: DrumBusState()).copy(volumeDb = db.coerceIn(-40f, 6f)))) }
    fun setGroupMute(g: Int, mute: Boolean) = editKit { k -> k.copy(groups = k.groups + ("$g" to (k.groups["$g"] ?: DrumBusState()).copy(mute = mute))) }
    fun setKitMasterVolume(db: Float) = editKit { k -> k.copy(master = k.master.copy(volumeDb = db.coerceIn(-40f, 6f))) }
    fun setDrumsVolume(db: Float) = edit { it.copy(masterVolumeDb = db.coerceIn(-40f, 6f)) }
    fun updateSends(f: (DrumSends) -> DrumSends) = editKit { k -> k.copy(sends = f(k.sends)) }
    fun setTouchVelocity(on: Boolean) = edit { it.copy(touchVelocity = on) }

    // ================================================================ kits
    fun kitDirty(): Boolean { val s = _state.value; return s.working != s.kits.firstOrNull { it.id == s.kitId } }
    fun factoryKit(id: String): DrumKit? = DrumFactory.allKits(catalog).firstOrNull { it.id == id }

    fun selectKit(id: String) = edit { s ->
        val k = s.kits.firstOrNull { it.id == id } ?: return@edit s
        s.copy(kitId = id, working = k)
    }

    fun saveKit() = edit { s ->
        val w = s.working ?: return@edit s
        s.copy(kits = s.kits.map { if (it.id == s.kitId) w.copy(id = it.id, builtIn = it.builtIn) else it })
    }

    fun saveKitAs(name: String): String {
        val id = newId("k")
        edit { s ->
            val w = (s.working ?: return@edit s).copy(id = id, name = uniqueKitName(name.trim().ifEmpty { "Meu kit" }, s), builtIn = false)
            s.copy(kits = s.kits + w, kitId = id, working = w)
        }
        return id
    }

    fun renameKit(id: String, name: String) {
        val clean = name.trim().take(40)
        if (clean.isEmpty()) return
        edit { s ->
            s.copy(kits = s.kits.map { if (it.id == id) it.copy(name = clean) else it },
                working = s.working?.let { if (it.id == id) it.copy(name = clean) else it })
        }
    }

    fun duplicateKit(id: String): String? {
        val src = _state.value.kits.firstOrNull { it.id == id } ?: return null
        val nid = newId("k")
        edit { s -> s.copy(kits = s.kits + src.copy(id = nid, name = uniqueKitName("${src.name} (cópia)", s), builtIn = false)) }
        return nid
    }

    /** Only user kits can be deleted. */
    fun deleteKit(id: String): Boolean {
        val k = _state.value.kits.firstOrNull { it.id == id } ?: return false
        if (k.builtIn) return false
        edit { s ->
            val kits = s.kits.filterNot { it.id == id }
            if (s.kitId == id) s.copy(kits = kits, kitId = kits.first().id, working = kits.first()) else s.copy(kits = kits)
        }
        return true
    }

    /** Discards unsaved changes of the current kit. */
    fun revertKit() = edit { s -> s.copy(working = s.kits.firstOrNull { it.id == s.kitId } ?: s.working) }

    /** Factory kits back to their original content (user kits are kept). */
    fun restoreFactoryKits() = edit { s ->
        val f = DrumFactory.allKits(catalog)
        val user = s.kits.filterNot { it.builtIn }
        val kits = f + user
        val w = if (f.any { it.id == s.kitId }) f.first { it.id == s.kitId } else s.working
        s.copy(kits = kits, working = w)
    }

    /** Current kit back to its factory version (factory kits) or last saved state (user kits). */
    fun restoreOriginalKit() = edit { s ->
        val f = DrumFactory.allKits(catalog).firstOrNull { it.id == s.kitId }
        if (f == null) s.copy(working = s.kits.firstOrNull { it.id == s.kitId } ?: s.working)
        else s.copy(working = f, kits = s.kits.map { if (it.id == f.id) f else it })
    }

    private fun uniqueKitName(base: String, s: DrumState): String {
        val names = s.kits.map { it.name }.toSet()
        if (base !in names) return base
        var i = 2
        while ("$base $i" in names) i++
        return "$base $i"
    }

    private fun newId(prefix: String) = prefix + clock().toString(36) + (0..9999).random().toString(36)

    // ================================================================ sequencer
    fun stepValue(padId: String, step: Int): Int = _state.value.pattern.tracks[padId]?.getOrNull(step) ?: 0

    fun setStep(padId: String, step: Int, velocity: Int) {
        if (step !in 0 until lim.maxSteps) return
        edit { s ->
            val cur = (s.pattern.tracks[padId] ?: List(lim.maxSteps) { 0 }).let { if (it.size < lim.maxSteps) it + List(lim.maxSteps - it.size) { 0 } else it }
            val nt = cur.toMutableList().also { it[step] = velocity.coerceIn(0, 127) }
            val tracks = if (nt.all { it == 0 }) s.pattern.tracks - padId else s.pattern.tracks + (padId to nt)
            s.copy(pattern = s.pattern.copy(tracks = tracks))
        }
    }

    /** Tap on a step: off -> normal -> accent -> ghost -> off. */
    fun cycleStep(padId: String, step: Int) {
        val v = stepValue(padId, step)
        setStep(padId, step, when { v == 0 -> 100; v in 81..126 -> 127; v == 127 -> 60; else -> 0 })
    }

    fun clearPattern() = edit { it.copy(pattern = it.pattern.copy(tracks = emptyMap())) }

    /** Replaces the working pattern tracks (Validation Lab test patterns). */
    fun setPatternTracks(tracks: Map<String, List<Int>>) = edit { it.copy(pattern = it.pattern.copy(tracks = tracks)) }

    /** Whole Drums state, to be put back with [restore] (the Lab restores the user's pattern/BPM). */
    fun snapshot(): DrumState = _state.value
    fun restore(s: DrumState) = edit { s }
    fun clearTrack(padId: String) = edit { it.copy(pattern = it.pattern.copy(tracks = it.pattern.tracks - padId)) }

    fun setSeq(f: (SequencerSettings) -> SequencerSettings) = edit { s ->
        val q = f(s.seq)
        s.copy(seq = q.copy(bpm = q.bpm.coerceIn(40f, 300f), swing = q.swing.coerceIn(0f, 1f), steps = q.steps.coerceIn(1, lim.maxSteps),
            quantize = q.quantize.coerceIn(0, 2), humanize = q.humanize.coerceIn(0f, 1f), randomPerc = q.randomPerc.coerceIn(0f, 1f)))
    }

    fun play() {
        val id = catalog.global("playing")
        if (id >= 0) { bridge.setGlobal(id, 1f); pushedGlobals[id] = 1f }
        _playing.value = true
    }

    fun stop() {
        val id = catalog.global("playing")
        if (id >= 0) { bridge.setGlobal(id, 0f); pushedGlobals[id] = 0f }
        _playing.value = false
        setRecord(false)
    }

    fun togglePlay() = if (_playing.value) stop() else play()

    fun setRecord(on: Boolean) {
        val id = catalog.global("record")
        if (id >= 0) { bridge.setGlobal(id, if (on) 1f else 0f); pushedGlobals[id] = if (on) 1f else 0f }
        _recording.value = on
    }

    fun toggleMute(padId: String) = edit { s -> s.copy(mute = if (padId in s.mute) s.mute - padId else s.mute + padId) }
    fun toggleSolo(padId: String) = edit { s -> s.copy(solo = if (padId in s.solo) s.solo - padId else s.solo + padId) }

    /** Engine snapshot: recorded hits (pattern version) and end of a non-looping run. */
    fun onPoll(p: DrumPoll) {
        if (_playing.value && !p.playing && !_state.value.seq.loop && p.step < 0) {
            _playing.value = false
            val id = catalog.global("playing")
            if (id >= 0) pushedGlobals[id] = 0f
        }
        if (p.patternVersion != lastPatternVersion) {
            val first = lastPatternVersion < 0
            lastPatternVersion = p.patternVersion
            if (!first) pullPattern()
        }
    }

    /** Reads the pattern back from the engine (after live recording) into the working pattern. */
    fun pullPattern() {
        val arr = IntArray(lim.maxPads * lim.maxSteps)
        bridge.getPattern(arr)
        edit { s ->
            val k = s.working ?: return@edit s
            val tracks = s.pattern.tracks.toMutableMap()
            k.pads.forEachIndexed { i, p ->
                val row = (0 until lim.maxSteps).map { arr[i * lim.maxSteps + it] }
                if (row.all { it == 0 }) tracks.remove(p.id) else tracks[p.id] = row
            }
            s.copy(pattern = s.pattern.copy(tracks = tracks))
        }
        pushedPattern = patternArray(_state.value)
    }

    // ================================================================ patterns
    fun loadPattern(id: String) = edit { s ->
        val p = s.patterns.firstOrNull { it.id == id } ?: return@edit s
        val k = s.working ?: return@edit s
        s.copy(patternId = id, pattern = DrumFactory.resolvePattern(p, k, catalog).copy(id = "work"),
            seq = s.seq.copy(bpm = p.bpm, swing = p.swing, steps = p.steps))
    }

    fun savePattern(): String {
        val s = _state.value
        val cur = s.patterns.firstOrNull { it.id == s.patternId }
        if (cur == null || cur.builtIn) return savePatternAs(cur?.name?.let { "$it (meu)" } ?: "Meu padrão")
        edit { st -> st.copy(patterns = st.patterns.map { if (it.id == cur.id) snapshotPattern(st, it.id, it.name) else it }) }
        return cur.id
    }

    fun savePatternAs(name: String): String {
        val id = newId("pt")
        edit { st ->
            val names = st.patterns.map { it.name }.toSet()
            var n = name.trim().ifEmpty { "Meu padrão" }
            if (n in names) { var i = 2; while ("$n $i" in names) i++; n = "$n $i" }
            st.copy(patterns = st.patterns + snapshotPattern(st, id, n), patternId = id)
        }
        return id
    }

    private fun snapshotPattern(s: DrumState, id: String, name: String) =
        s.pattern.copy(id = id, name = name, builtIn = false, steps = s.seq.steps, bpm = s.seq.bpm, swing = s.seq.swing)

    fun renamePattern(id: String, name: String) {
        val clean = name.trim().take(40)
        if (clean.isEmpty()) return
        edit { s -> s.copy(patterns = s.patterns.map { if (it.id == id && !it.builtIn) it.copy(name = clean) else it }) }
    }

    fun deletePattern(id: String): Boolean {
        val p = _state.value.patterns.firstOrNull { it.id == id } ?: return false
        if (p.builtIn) return false
        edit { s -> s.copy(patterns = s.patterns.filterNot { it.id == id }, patternId = if (s.patternId == id) null else s.patternId) }
        return true
    }

    fun duplicatePattern(id: String): String? {
        val p = _state.value.patterns.firstOrNull { it.id == id } ?: return null
        val nid = newId("pt")
        val resolved = if (p.builtIn) DrumFactory.resolvePattern(p, kit, catalog) else p
        edit { s -> s.copy(patterns = s.patterns + resolved.copy(id = nid, name = "${p.name} (cópia)", builtIn = false)) }
        return nid
    }

    fun patternName(): String {
        val s = _state.value
        return s.patterns.firstOrNull { it.id == s.patternId }?.name ?: "Padrão sem nome"
    }

    // ================================================================ samples
    /** Imports decoded audio into a free sample slot. Returns the slot, or -1 when none is free. */
    fun importSample(name: String, audio: DecodedAudio, assignToPad: Int? = null): Int {
        val used = _state.value.samples.map { it.slot }.toSet()
        val slot = (0 until lim.sampleSlots).firstOrNull { it !in used } ?: return -1
        val file = samples?.write(slot, audio) ?: "mem:$slot"
        if (!bridge.loadSample(slot, audio.data, audio.frames, audio.channels, audio.sampleRate)) return -1
        val us = UserSample(slot, name.take(40).ifEmpty { "Sample ${slot + 1}" }, file, audio.frames, audio.channels, audio.sampleRate)
        edit { s -> s.copy(samples = s.samples + us) }
        // sound index of pads using this slot changed from -1 to a real sample
        pushedSound.fill(Int.MIN_VALUE)
        sync()
        if (assignToPad != null) setPadSound(assignToPad, SAMPLE_PREFIX + slot)
        return slot
    }

    fun deleteSample(slot: Int) {
        val us = _state.value.samples.firstOrNull { it.slot == slot } ?: return
        bridge.clearSample(slot)
        samples?.delete(us)
        edit { s -> s.copy(samples = s.samples.filterNot { it.slot == slot }) }
        pushedSound.fill(Int.MIN_VALUE)
        sync()
    }

    /** Loads every stored user sample into the engine (call off the main thread at start-up). */
    fun loadStoredSamples(): Int {
        var ok = 0
        for (us in _state.value.samples) {
            val a = samples?.read(us) ?: continue
            if (bridge.loadSample(us.slot, a.data, a.frames, a.channels, a.sampleRate)) ok++
        }
        return ok
    }

    companion object {
        const val SAMPLE_PREFIX = "sample:"
        private val PARAM_IDS = arrayOf("volume", "pan", "pitch", "decay", "tone", "attack", "vel_sens", "choke", "mode", "repeat_div",
            "reverb_send", "delay_send", "group", "note_fx", "note_rate", "note_amount")
        private val PAD_PARAMS = PARAM_IDS.size
    }
}
