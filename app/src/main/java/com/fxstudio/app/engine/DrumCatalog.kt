package com.fxstudio.app.engine

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
data class DrumLimits(
    val maxPads: Int = 64,
    val maxSteps: Int = 32,
    val voices: Int = 32,
    val padSlots: Int = 3,
    val groupSlots: Int = 2,
    val masterSlots: Int = 4,
    val sampleSlots: Int = 16,
    val sampleBase: Int = 1000,
    val targetGroup: Int = 100,
    val targetMaster: Int = 200,
    val rackEffects: Int = 60,
)

@Serializable
data class DrumGroupDef(val index: Int, val id: String, val name: String)

/** A synthesised drum instrument (DrumSynth.cpp). [group] indexes [DrumCatalog.groups]. */
@Serializable
data class DrumSoundDef(
    val index: Int,
    val id: String,
    val name: String,
    val group: Int,
    val description: String = "",
    val choke: Int = 0,
    val phrase: Boolean = false,
)

@Serializable
data class DrumParamDef(val index: Int, val id: String, val name: String, val min: Float, val max: Float, val def: Float, val unit: String = "")

@Serializable
data class DrumGlobalDef(val index: Int, val id: String, val min: Float, val max: Float, val def: Float)

@Serializable
data class DrumLibraryEntry(val group: String, val effect: EffectDef)

/**
 * Drum section catalog, produced by the native engine (drumCatalogJson) so Kotlin never hard-codes
 * native indices. Effect slots use "chain indices": 0..rackEffects-1 are the 60 rack effects (same
 * order as [Catalog]), then the drum-only effects in [drumEffects].
 */
@Serializable
data class DrumCatalog(
    val version: Int = 1,
    val limits: DrumLimits = DrumLimits(),
    val groups: List<DrumGroupDef> = emptyList(),
    val sounds: List<DrumSoundDef> = emptyList(),
    val padParams: List<DrumParamDef> = emptyList(),
    val rates: List<String> = emptyList(),
    val globals: List<DrumGlobalDef> = emptyList(),
    val library: List<DrumLibraryEntry> = emptyList(),
    val drumEffects: List<EffectDef> = emptyList(),
) {
    fun sound(id: String): DrumSoundDef? = sounds.firstOrNull { it.id == id }
    fun param(id: String): Int = padParams.firstOrNull { it.id == id }?.index ?: -1
    fun global(id: String): Int = globals.firstOrNull { it.id == id }?.index ?: -1
    fun groupName(g: Int): String = groups.getOrNull(g)?.name ?: "—"

    /** Chain index of an effect id (rack or drum-only), or -1. */
    fun chainIndex(effectId: String?, rack: Catalog): Int {
        if (effectId == null) return -1
        rack.byId(effectId)?.let { return it.slot }
        return drumEffects.firstOrNull { it.id == effectId }?.slot ?: -1
    }

    /** Parameter description of any effect usable in a drum slot. */
    fun effectDef(effectId: String?, rack: Catalog): EffectDef? {
        if (effectId == null) return null
        return rack.byId(effectId) ?: drumEffects.firstOrNull { it.id == effectId }
    }

    val isEmpty get() = sounds.isEmpty()

    companion object {
        val EMPTY = DrumCatalog()
        private val json = Json { ignoreUnknownKeys = true }
        fun parse(text: String): DrumCatalog = json.decodeFromString(serializer(), text)

        const val G_KICK = 0
        const val G_SNARE = 1
        const val G_HIHAT = 2
        const val G_CYMBAL = 3
        const val G_TOM = 4
        const val G_PERC = 5
        const val G_SPECIAL = 6

        const val PERF_SNARE_ROLL = 0
        const val PERF_KICK_ROLL = 1
        const val PERF_HAT_ROLL = 2
        const val PERF_FILL = 3
    }
}
