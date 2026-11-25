package com.fxstudio.app.midi

/** A channel voice message. [value] is data2 (0..127), or the 14-bit value (0..16383) for pitch bend. */
data class MidiMsg(val kind: Int, val channel: Int, val number: Int, val value: Int) {
    companion object {
        const val NOTE_OFF = 0
        const val NOTE_ON = 1
        const val CC = 2
        const val PITCH_BEND = 3
        const val PROGRAM = 4
    }
    /** Identity of the physical control (kind + channel + number); note on/off share one control. */
    val control: Int get() = ((if (kind == NOTE_OFF) NOTE_ON else kind) shl 16) or (channel shl 8) or number
    val pressed: Boolean get() = kind == NOTE_ON || (kind == CC && value >= 64)
}

/**
 * Byte stream → messages (pure, unit-tested). Handles running status, note-on with velocity 0 as
 * note-off, real-time bytes (clock, active sensing) interleaved anywhere, and skips SysEx and the
 * system common messages. A controller may split a message across packets: state is kept between
 * [feed] calls.
 */
class MidiParser {
    private var status = 0
    private val data = IntArray(2)
    private var count = 0
    private var inSysex = false
    private var skip = 0  // data bytes of a system common message still to skip

    fun feed(bytes: ByteArray, offset: Int = 0, length: Int = bytes.size, out: (MidiMsg) -> Unit) {
        for (k in offset until offset + length) {
            val b = bytes[k].toInt() and 0xFF
            if (b >= 0xF8) continue                       // real-time: never breaks running status
            if (b == 0xF0) { inSysex = true; status = 0; continue }
            if (b == 0xF7) { inSysex = false; continue }
            if (inSysex) { if (b < 0x80) continue else inSysex = false }
            if (b >= 0x80) {
                if (b >= 0xF0) {                             // system common: cancels running status
                    status = 0
                    skip = when (b) { 0xF1, 0xF3 -> 1; 0xF2 -> 2; else -> 0 }
                    continue
                }
                status = b
                count = 0
                skip = 0
                continue
            }
            if (skip > 0) { skip--; continue }
            if (status == 0) continue                        // data without status: ignore
            data[count++] = b
            val type = status and 0xF0
            val need = if (type == 0xC0 || type == 0xD0) 1 else 2
            if (count < need) continue
            count = 0
            val ch = status and 0x0F
            when (type) {
                0x80 -> out(MidiMsg(MidiMsg.NOTE_OFF, ch, data[0], data[1]))
                0x90 -> out(MidiMsg(if (data[1] == 0) MidiMsg.NOTE_OFF else MidiMsg.NOTE_ON, ch, data[0], data[1]))
                0xB0 -> out(MidiMsg(MidiMsg.CC, ch, data[0], data[1]))
                0xE0 -> out(MidiMsg(MidiMsg.PITCH_BEND, ch, 0, data[0] or (data[1] shl 7)))
                0xC0 -> out(MidiMsg(MidiMsg.PROGRAM, ch, data[0], 0))
                else -> {}                                   // poly / channel pressure: unused
            }
        }
    }
}
