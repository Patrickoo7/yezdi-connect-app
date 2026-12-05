package com.yezdiconnect.app.ble

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.UUID

/** A Bluetooth device that could be what the rider is looking for. */
data class FoundDevice(
    val device: BluetoothDevice,
    val name: String,
    /** True for a Bluetooth LE entry, false for a classic (serial) entry. */
    val ble: Boolean,
    /** Looks like the thing being searched for (shown first, highlighted). */
    val likely: Boolean,
    /** Already paired with this phone. */
    val paired: Boolean,
)

/**
 * Lists Bluetooth devices: already-paired ones plus a Bluetooth LE scan. Used for OBD adapters
 * (paired classic devices matter) and for the bike (paired LE devices matter).
 * [likely] decides which devices are highlighted and listed first.
 */
@SuppressLint("MissingPermission") // the UI asks for Bluetooth permissions before scanning
class DeviceScanner(
    context: Context,
    private val pairedClassic: Boolean,
    private val pairedLe: Boolean,
    private val likely: (name: String, serviceUuids: List<UUID>) -> Boolean,
) {
    private val adapter = context.getSystemService(BluetoothManager::class.java)?.adapter

    private val _found = MutableStateFlow<List<FoundDevice>>(emptyList())
    val found: StateFlow<List<FoundDevice>> = _found.asStateFlow()

    private val _scanning = MutableStateFlow(false)
    val scanning: StateFlow<Boolean> = _scanning.asStateFlow()

    val bluetoothAvailable: Boolean get() = adapter != null
    val bluetoothOn: Boolean get() = adapter?.isEnabled == true

    private val callback = object : ScanCallback() {
        override fun onScanResult(callbackType: Int, result: ScanResult) {
            val uuids = result.scanRecord?.serviceUuids?.map { it.uuid }.orEmpty()
            val name = result.scanRecord?.deviceName ?: runCatching { result.device.name }.getOrNull()
            val isLikely = likely(name.orEmpty(), uuids)
            // Unnamed devices are mostly noise; keep them only when they look like the target.
            if (name == null && !isLikely) return
            val paired = result.device.bondState == BluetoothDevice.BOND_BONDED
            add(FoundDevice(result.device, name ?: result.device.address, ble = true, likely = isLikely, paired = paired))
        }
    }

    fun start() {
        val a = adapter ?: return
        _found.value = emptyList()
        a.bondedDevices.orEmpty().forEach { d ->
            val name = d.name ?: d.address
            when (d.type) {
                BluetoothDevice.DEVICE_TYPE_CLASSIC ->
                    if (pairedClassic) add(FoundDevice(d, name, ble = false, likely = likely(name, emptyList()), paired = true))
                BluetoothDevice.DEVICE_TYPE_LE ->
                    if (pairedLe) add(FoundDevice(d, name, ble = true, likely = likely(name, emptyList()), paired = true))
                else -> { // dual-mode or unknown: offer it in whichever form is wanted
                    if (pairedClassic) add(FoundDevice(d, name, ble = false, likely = likely(name, emptyList()), paired = true))
                    if (pairedLe) add(FoundDevice(d, name, ble = true, likely = likely(name, emptyList()), paired = true))
                }
            }
        }
        val scanner = a.bluetoothLeScanner ?: return
        val settings = ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build()
        runCatching { scanner.startScan(null, settings, callback) }.onSuccess { _scanning.value = true }
    }

    fun stop() {
        if (_scanning.value) runCatching { adapter?.bluetoothLeScanner?.stopScan(callback) }
        _scanning.value = false
    }

    private fun add(item: FoundDevice) {
        val list = _found.value
        val existing = list.indexOfFirst { it.device.address == item.device.address && it.ble == item.ble }
        val updated = if (existing < 0) {
            list + item
        } else {
            // A scan can reveal more than the paired list did (e.g. the advertised service UUIDs).
            val old = list[existing]
            if (item.likely && !old.likely) list.toMutableList().also { it[existing] = old.copy(likely = true) } else return
        }
        _found.value = updated.sortedWith(
            compareByDescending<FoundDevice> { it.likely }.thenByDescending { it.paired }.thenBy { it.name.lowercase() },
        )
    }
}
