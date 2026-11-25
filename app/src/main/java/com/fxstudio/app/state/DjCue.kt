package com.fxstudio.app.state

import kotlinx.serialization.Serializable

/** Headphone cue (pre-listen) of the DJ Mode. */
@Serializable
data class DjCueSettings(
    /** [DjCueRouting.OFF], [DjCueRouting.SPLIT] or [DjCueRouting.MULTI]. */
    val mode: Int = DjCueRouting.OFF,
    /** 0 = cue only … 1 = master only. */
    val mix: Float = 0f,
    val levelDb: Float = 0f,
)

/** An output device as the routing logic needs it (AudioDeviceInfo on the phone, fake in tests). */
data class DjOutputDevice(
    val id: Int,
    val name: String,
    val usb: Boolean,
    val bluetooth: Boolean,
    /** Channel counts the device reports; empty = not reported (any). */
    val channelCounts: List<Int>,
) {
    val maxChannels: Int get() = channelCounts.maxOrNull() ?: 0
}

/** Lists output devices and moves the engine's stream (Android: AudioManager + Oboe). */
interface DjOutputs {
    fun devices(): List<DjOutputDevice> = emptyList()
    /** deviceId 0 = system default; channels 2 or 4. */
    fun apply(deviceId: Int, channels: Int) {}
}

/**
 * Where the cue goes (pure, unit-tested).
 *  - OFF: stereo master only (phone speaker / Bluetooth / any output).
 *  - SPLIT: one stereo output, L = master mono, R = cue mono (wired headphones or a Y cable into
 *    the speaker + the DJ's headphones). Works on any wired output; on Bluetooth it is technically
 *    possible but pointless (both sides reach the same speaker): the plan warns.
 *  - MULTI: a USB interface with >= 4 output channels: 1/2 master, 3/4 cue. Without one, the plan
 *    falls back to OFF and says why. Android does not offer two independent Bluetooth outputs
 *    reliably, so a "phones on Bluetooth + speaker on the jack" setup is not promised.
 */
object DjCueRouting {
    const val OFF = 0
    const val SPLIT = 1
    const val MULTI = 2

    data class Plan(val layout: Int, val deviceId: Int, val channels: Int, val note: String?)

    fun multiDevice(devices: List<DjOutputDevice>): DjOutputDevice? =
        devices.filter { it.usb && (it.maxChannels >= 4 || it.channelCounts.isEmpty()) }
            .maxByOrNull { if (it.channelCounts.isEmpty()) 3 else it.maxChannels }

    fun plan(mode: Int, devices: List<DjOutputDevice>, currentIsBluetooth: Boolean): Plan = when (mode) {
        SPLIT -> Plan(SPLIT, 0, 2,
            if (currentIsBluetooth) "SPLIT no Bluetooth: os dois lados vão para o mesmo aparelho. Use fone com fio ou cabo Y."
            else "SPLIT: esquerdo = master (mono), direito = pré-escuta (mono).")
        MULTI -> {
            val d = multiDevice(devices)
            if (d == null) Plan(OFF, 0, 2, "Nenhuma interface USB com 4 saídas encontrada. Pré-escuta desligada.")
            else Plan(MULTI, d.id, 4,
                if (d.channelCounts.isEmpty()) "USB ${d.name}: canais não informados; tentando 4 (1/2 master, 3/4 pré-escuta)."
                else "USB ${d.name}: 1/2 master, 3/4 pré-escuta.")
        }
        else -> Plan(OFF, 0, 2, null)
    }

    /** Text for the actual routing reported by the engine (never the requested one). */
    fun describe(requested: Int, actualLayout: Int, channels: Int): String = when {
        requested == OFF -> "Pré-escuta desligada (saída estéreo)"
        actualLayout == SPLIT -> "SPLIT ativo: L master / R pré-escuta"
        actualLayout == MULTI -> "4 canais ativos: 1/2 master, 3/4 pré-escuta"
        requested == MULTI && channels < 4 -> "Pedido 4 canais, saída tem $channels: só o master está tocando"
        else -> "Aguardando o motor de áudio"
    }
}
