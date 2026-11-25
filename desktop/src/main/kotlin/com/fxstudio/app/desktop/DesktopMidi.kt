package com.fxstudio.app.desktop

import com.fxstudio.app.midi.MidiDeviceInfo
import com.fxstudio.app.midi.MidiPorts
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import javax.sound.midi.MidiDevice
import javax.sound.midi.MidiMessage
import javax.sound.midi.MidiSystem
import javax.sound.midi.Receiver

/**
 * MIDI on Windows through Java Sound (WinMM): every input of a USB controller (class compliant or with
 * the maker's driver) appears here and is connected automatically. The same parser / mapper / LEARN
 * as the phone. Bluetooth MIDI controllers work once Windows pairs them as a MIDI device.
 * Java Sound reads the device list when it starts: [scanBluetooth] ("PROCURAR") rescans.
 */
class DesktopMidi(private val onBytes: (String, ByteArray, Int, Int) -> Unit) : MidiPorts {
    private val open = HashMap<String, MidiDevice>()
    private val infos = LinkedHashMap<String, MidiDevice.Info>()
    private val _devices = MutableStateFlow<List<MidiDeviceInfo>>(emptyList())
    override val devices: StateFlow<List<MidiDeviceInfo>> = _devices.asStateFlow()
    private val _scanning = MutableStateFlow(false)
    override val scanning: StateFlow<Boolean> = _scanning.asStateFlow()

    init { rescan(autoConnect = true) }

    private fun idOf(i: MidiDevice.Info) = "jmidi:${i.name}|${i.vendor}|${i.description}"

    @Synchronized fun rescan(autoConnect: Boolean) {
        val found = runCatching { MidiSystem.getMidiDeviceInfo().toList() }.getOrDefault(emptyList()).filter { i ->
            runCatching { MidiSystem.getMidiDevice(i).let { d -> d.maxTransmitters != 0 && d !is javax.sound.midi.Sequencer && d !is javax.sound.midi.Synthesizer } }
                .getOrDefault(false)
        }
        val ids = found.associateBy(::idOf)
        (infos.keys - ids.keys).toList().forEach { close(it); infos.remove(it) }
        ids.forEach { (id, i) -> if (id !in infos) { infos[id] = i; if (autoConnect) connect(id) } }
        refresh()
    }

    @Synchronized override fun connect(id: String) {
        if (id in open) return
        val info = infos[id] ?: return
        runCatching {
            val d = MidiSystem.getMidiDevice(info)
            d.open()
            d.transmitter.receiver = object : Receiver {
                override fun send(message: MidiMessage, timeStamp: Long) { onBytes(id, message.message, 0, message.length) }
                override fun close() {}
            }
            open[id] = d
        }
        refresh()
    }

    @Synchronized override fun disconnect(id: String) { close(id); refresh() }

    private fun close(id: String) { open.remove(id)?.let { runCatching { it.close() } } }

    override fun scanBluetooth() {
        _scanning.value = true
        rescan(autoConnect = true)
        _scanning.value = false
    }

    override fun stopScan() { _scanning.value = false }

    private fun refresh() {
        _devices.value = infos.map { (id, i) -> MidiDeviceInfo(id, i.name, if ("bluetooth" in i.description.lowercase()) "Bluetooth" else "USB", id in open) }
    }
}
