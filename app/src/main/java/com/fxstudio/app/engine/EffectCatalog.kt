package com.fxstudio.app.engine

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlin.math.ln
import kotlin.math.exp
import kotlin.math.roundToInt

@Serializable
data class ParamDef(
    val id: String,
    val name: String,
    val min: Float,
    val max: Float,
    val def: Float,
    val unit: String = "",
    val scale: String = "linear",
    val choices: List<String> = emptyList(),
) {
    val isChoice get() = scale == "choice"
    val isInt get() = scale == "int"
    val isLog get() = scale == "log"

    /** Maps a 0..1 control position to a parameter value (log/linear/stepped). */
    fun fromNormalized(t: Float): Float {
        val c = t.coerceIn(0f, 1f)
        val v = if (isLog && min > 0f) exp(ln(min) + (ln(max) - ln(min)) * c) else min + (max - min) * c
        // coerceIn: exp(ln(max)) can exceed max by a float ulp.
        return (if (isInt || isChoice) v.roundToInt().toFloat() else v).coerceIn(min, max)
    }

    fun toNormalized(v: Float): Float {
        val x = v.coerceIn(min, max)
        return if (isLog && min > 0f) ((ln(x) - ln(min)) / (ln(max) - ln(min))) else (x - min) / (max - min)
    }

    fun format(v: Float): String = when {
        isChoice -> choices.getOrElse(v.roundToInt()) { v.roundToInt().toString() }
        isInt -> "${v.roundToInt()}${if (unit.isNotEmpty()) " $unit" else ""}"
        unit == "%" -> "${(v * 100f).roundToInt()}%"
        unit == "Hz" && v >= 1000f -> String.format("%.1f kHz", v / 1000f)
        unit == "Hz" && v < 10f -> String.format("%.2f Hz", v)
        unit == "Hz" -> "${v.roundToInt()} Hz"
        unit == "ms" -> if (v < 10f) String.format("%.1f ms", v) else "${v.roundToInt()} ms"
        unit == "s" -> String.format("%.1f s", v)
        unit == "dB" -> String.format("%+.1f dB", v)
        unit.isEmpty() -> String.format("%.2f", v)
        else -> String.format("%.1f %s", v, unit)
    }
}

@Serializable
data class EffectDef(
    val slot: Int,
    val id: String,
    val name: String,
    val category: String,
    val description: String,
    val hasTail: Boolean,
    val parallelSafe: Boolean,
    val params: List<ParamDef>,
) {
    fun paramIndex(paramId: String): Int = params.indexOfFirst { it.id == paramId }
}

@Serializable
data class Catalog(val version: Int, val effects: List<EffectDef>) {
    fun byId(id: String): EffectDef? = effects.firstOrNull { it.id == id }

    companion object {
        private val json = Json { ignoreUnknownKeys = true }
        fun parse(text: String): Catalog = json.decodeFromString(serializer(), text)
    }
}

enum class FxCategory(val key: String, val label: String) {
    DELAY("delay", "Echo & Delay"),
    REVERB("reverb", "Reverb"),
    MODULATION("modulation", "Modulação"),
    FILTER("filter", "Filtros"),
    DISTORTION("distortion", "Distorção"),
    PITCH("pitch", "Pitch & FX");

    companion object {
        fun of(key: String) = entries.firstOrNull { it.key == key } ?: PITCH
    }
}
