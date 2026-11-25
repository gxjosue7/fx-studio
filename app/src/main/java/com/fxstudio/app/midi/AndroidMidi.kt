package com.fxstudio.app.midi

import android.annotation.SuppressLint
import android.bluetooth.BluetoothManager
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.content.pm.PackageManager
import android.media.midi.MidiDevice
import android.media.midi.MidiDeviceInfo as AMidiDeviceInfo
import android.media.midi.MidiManager
import android.media.midi.MidiOutputPort
import android.media.midi.MidiReceiver
import android.os.Handler
import android.os.Looper
import android.os.ParcelUuid
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * android.media.midi: USB controllers (class compliant) appear by themselves; Bluetooth LE MIDI
 * controllers are found with a BLE scan for the MIDI service and opened through MidiManager.
 * Every output port of a connected device feeds [onBytes] (MIDI thread).
 */
class AndroidMidi(private val context: Context, private val onBytes: (String, ByteArray, Int, Int) -> Unit) : MidiPorts {
    private val main = Handler(Looper.getMainLooper())
    private val mm: MidiManager? = if (context.packageManager.hasSystemFeature(PackageManager.FEATURE_MIDI))
        context.getSystemService(Context.MIDI_SERVICE) as? MidiManager else null
    private val open = HashMap<String, Pair<MidiDevice, List<MidiOutputPort>>>()
    private val known = LinkedHashMap<String, AMidiDeviceInfo>()
    private val ble = LinkedHashMap<String, android.bluetooth.BluetoothDevice>()
    private val _devices = MutableStateFlow<List<MidiDeviceInfo>>(emptyList())
    override val devices: StateFlow<List<MidiDeviceInfo>> = _devices.asStateFlow()
    private val _scanning = MutableStateFlow(false)
    override val scanning: StateFlow<Boolean> = _scanning.asStateFlow()

    val available: Boolean get() = mm != null

    init {
        mm?.let { m ->
            @Suppress("DEPRECATION")
            m.devices.forEach { add(it) }
            @Suppress("DEPRECATION")
            m.registerDeviceCallback(object : MidiManager.DeviceCallback() {
                override fun onDeviceAdded(device: AMidiDeviceInfo) { add(device); autoConnect(device) }
                override fun onDeviceRemoved(device: AMidiDeviceInfo) {
                    val id = idOf(device)
                    known.remove(id)
                    close(id)
                    refresh()
                }
            }, main)
            known.values.toList().forEach(::autoConnect)
        }
    }

    private fun idOf(d: AMidiDeviceInfo) = "midi:${d.id}"
    private fun nameOf(d: AMidiDeviceInfo): String = d.properties.getString(AMidiDeviceInfo.PROPERTY_NAME)
        ?: d.properties.getString(AMidiDeviceInfo.PROPERTY_PRODUCT) ?: "MIDI ${d.id}"
    private fun add(d: AMidiDeviceInfo) {
        if (d.outputPortCount == 0) return  // nothing to read from (synth-only device)
        known[idOf(d)] = d
        refresh()
    }
    private fun autoConnect(d: AMidiDeviceInfo) { if (d.type == AMidiDeviceInfo.TYPE_USB) connect(idOf(d)) }

    private fun refresh() {
        val list = known.map { (id, d) ->
            MidiDeviceInfo(id, nameOf(d), when (d.type) { AMidiDeviceInfo.TYPE_USB -> "USB"; AMidiDeviceInfo.TYPE_BLUETOOTH -> "Bluetooth"; else -> "Virtual" },
                open.containsKey(id))
        } + ble.filterKeys { k -> known.values.none { it.type == AMidiDeviceInfo.TYPE_BLUETOOTH && nameOf(it) == ble[k]?.name } }
            .map { (addr, dev) -> MidiDeviceInfo("ble:$addr", runCatching { dev.name }.getOrNull() ?: addr, "Bluetooth (encontrado)", open.containsKey("ble:$addr")) }
        _devices.value = list
    }

    override fun connect(id: String) {
        val m = mm ?: return
        if (open.containsKey(id)) return
        val cb = MidiManager.OnDeviceOpenedListener { dev ->
            if (dev == null) return@OnDeviceOpenedListener
            val ports = (0 until dev.info.outputPortCount).mapNotNull { i ->
                dev.openOutputPort(i)?.also { p ->
                    p.connect(object : MidiReceiver() {
                        override fun onSend(msg: ByteArray, offset: Int, count: Int, timestamp: Long) = onBytes(id, msg, offset, count)
                    })
                }
            }
            open[id] = dev to ports
            if (id.startsWith("ble:")) add(dev.info)
            refresh()
        }
        if (id.startsWith("ble:")) {
            val dev = ble[id.removePrefix("ble:")] ?: return
            runCatching { m.openBluetoothDevice(dev, cb, main) }
        } else {
            val info = known[id] ?: return
            m.openDevice(info, cb, main)
        }
    }

    override fun disconnect(id: String) { close(id); refresh() }

    private fun close(id: String) {
        open.remove(id)?.let { (dev, ports) -> ports.forEach { runCatching { it.close() } }; runCatching { dev.close() } }
    }

    private var scanCb: ScanCallback? = null

    @SuppressLint("MissingPermission")  // BLUETOOTH_SCAN / location are requested by the UI before calling
    override fun scanBluetooth() {
        val adapter = (context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter ?: return
        val scanner = runCatching { adapter.bluetoothLeScanner }.getOrNull() ?: return
        stopScan()
        val cb = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult) {
                ble[result.device.address] = result.device
                refresh()
            }
        }
        scanCb = cb
        val filter = ScanFilter.Builder().setServiceUuid(ParcelUuid(BLE_MIDI_SERVICE)).build()
        runCatching {
            scanner.startScan(listOf(filter), ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build(), cb)
            _scanning.value = true
            main.postDelayed({ stopScan() }, 15_000)
        }
    }

    @SuppressLint("MissingPermission")
    override fun stopScan() {
        val cb = scanCb ?: return
        scanCb = null
        val adapter = (context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter
        runCatching { adapter?.bluetoothLeScanner?.stopScan(cb) }
        _scanning.value = false
    }

    companion object {
        /** Bluetooth LE MIDI service (MIDI over Bluetooth LE specification). */
        val BLE_MIDI_SERVICE: java.util.UUID = java.util.UUID.fromString("03B80E5A-EDE8-4B33-A751-6CE34EC4C700")
    }
}

/** midi.json: the user's mapping. */
class MidiStore(private val file: java.io.File) {
    fun load(): MidiMap = runCatching { if (file.exists()) MidiMap.decode(file.readText()) else MidiMap() }.getOrDefault(MidiMap())
    fun save(m: MidiMap) {
        runCatching {
            val tmp = java.io.File(file.parentFile, file.name + ".tmp")
            tmp.writeText(m.encode())
            tmp.renameTo(file)
        }
    }
}
