package com.fxstudio.app.engine

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** A procedural sound source of the Independent Mode (synthesised in C++, see Sources.cpp). */
@Serializable
data class SourceDef(
    val index: Int,
    val id: String,
    val name: String,
    val description: String,
    val sustained: Boolean,
    val holdSustains: Boolean,
    val params: List<ParamDef>,
) {
    fun paramIndex(paramId: String): Int = params.indexOfFirst { it.id == paramId }
}

@Serializable
data class EffectPadDef(val slot: Int, val id: String, val defaultSource: String)

/**
 * Pads of the Independent Mode. Native pad index: effect pads use the effect slot (0..59); sound
 * pads use firstSourcePad + source index. Kotlin pad ids: the effect id ("echo") or "src:<id>".
 */
@Serializable
data class PadCatalog(val version: Int = 1, val firstSourcePad: Int = 0, val sources: List<SourceDef> = emptyList(), val effectPads: List<EffectPadDef> = emptyList()) {
    fun source(id: String): SourceDef? = sources.firstOrNull { it.id == id }
    fun defaultSourceFor(effectId: String): String? = effectPads.firstOrNull { it.id == effectId }?.defaultSource

    companion object {
        const val SOUND_PREFIX = "src:"
        val EMPTY = PadCatalog()
        private val json = Json { ignoreUnknownKeys = true }
        fun parse(text: String): PadCatalog = json.decodeFromString(serializer(), text)
        fun isSoundPad(padId: String) = padId.startsWith(SOUND_PREFIX)
        fun soundPadId(sourceId: String) = SOUND_PREFIX + sourceId
    }
}
