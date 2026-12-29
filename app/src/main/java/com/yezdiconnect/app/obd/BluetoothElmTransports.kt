package com.yezdiconnect.app.obd

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothGattService
import android.bluetooth.BluetoothProfile
import android.bluetooth.BluetoothSocket
import android.bluetooth.BluetoothStatusCodes
import android.content.Context
import android.os.Build
import com.yezdiconnect.app.ble.GattText
import com.yezdiconnect.app.protocol.BikeUuids
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException
import java.util.UUID

private const val PROMPT = '>'

internal const val BIKE_REFUSED =
    "That's the bike itself, not an OBD adapter, so nothing was sent to it. Choose the small adapter plugged into the bike."

/**
 * ELM327 over Bluetooth LE. Adapters don't agree on UUIDs (FFF0/FFF1/FFF2, FFE0/FFE1, vendor ones),
 * so after discovery this picks, in a non-standard service, one characteristic that can notify
 * (adapter → phone) and one that can be written (phone → adapter); they may be the same one.
 *
 * Note: timeouts use withTimeoutOrNull, never withTimeout. withTimeout's exception is a kind of
 * coroutine cancellation and would silently end the connection instead of reporting an error.
 */
@SuppressLint("MissingPermission") // callers check BLUETOOTH_CONNECT first
class BleElmTransport private constructor(
    private val gatt: BluetoothGatt,
    private val callback: Callback,
    private val write: BluetoothGattCharacteristic,
) : ElmTransport {

    private val lock = Mutex()

    override suspend fun request(command: String, timeoutMs: Long): String = lock.withLock {
        callback.clearBuffer()
        val bytes = (command + "\r").toByteArray(Charsets.US_ASCII)
        bytes.toList().chunked(20).forEach { chunk -> callback.write(gatt, write, chunk.toByteArray()) }
        withTimeoutOrNull(timeoutMs) { callback.awaitPrompt() }
            ?: throw ObdTimeoutException("The adapter didn't answer \"$command\" in time.")
    }

    override fun close() {
        gatt.disconnect()
        gatt.close()
    }

    internal class Callback(private val log: (String) -> Unit) : BluetoothGattCallback() {
        val connected = CompletableDeferred<Boolean>()
        val discovered = CompletableDeferred<Boolean>()
        val mtuChanged = CompletableDeferred<Unit>()
        @Volatile private var descriptorWritten = CompletableDeferred<Int>()
        @Volatile private var written = CompletableDeferred<Boolean>()
        private val buffer = StringBuilder()
        private val promptSignal = Channel<Unit>(Channel.CONFLATED)
        @Volatile var lost = false

        override fun onConnectionStateChange(gatt: BluetoothGatt, status: Int, newState: Int) {
            if (newState == BluetoothProfile.STATE_CONNECTED && status == BluetoothGatt.GATT_SUCCESS) {
                log("Adapter link up")
                connected.complete(true)
            } else {
                log("Adapter link down: ${GattText.status(status)}")
                lost = true
                connected.complete(false)
                promptSignal.trySend(Unit)
            }
        }

        override fun onMtuChanged(gatt: BluetoothGatt, mtu: Int, status: Int) {
            log("MTU $mtu (${GattText.status(status)})")
            mtuChanged.complete(Unit)
        }

        override fun onServicesDiscovered(gatt: BluetoothGatt, status: Int) {
            discovered.complete(status == BluetoothGatt.GATT_SUCCESS)
        }

        override fun onDescriptorWrite(gatt: BluetoothGatt, descriptor: BluetoothGattDescriptor, status: Int) {
            if (status != BluetoothGatt.GATT_SUCCESS) log("Enabling notifications failed: ${GattText.status(status)}")
            descriptorWritten.complete(status)
        }

        override fun onCharacteristicWrite(gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic, status: Int) {
            if (status != BluetoothGatt.GATT_SUCCESS) log("Write failed: ${GattText.status(status)}")
            written.complete(status == BluetoothGatt.GATT_SUCCESS)
        }

        // Android 13+
        override fun onCharacteristicChanged(gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic, value: ByteArray) {
            received(value)
        }

        // Android 12 and older (e.g. Galaxy M31)
        @Deprecated("Deprecated in Java")
        override fun onCharacteristicChanged(gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic) {
            @Suppress("DEPRECATION")
            received(characteristic.value ?: return)
        }

        private fun received(value: ByteArray) {
            val text = String(value, Charsets.US_ASCII)
            synchronized(buffer) { buffer.append(text) }
            if (PROMPT in text) promptSignal.trySend(Unit)
        }

        fun clearBuffer() {
            synchronized(buffer) { buffer.setLength(0) }
            promptSignal.tryReceive()
        }

        suspend fun awaitPrompt(): String {
            while (true) {
                synchronized(buffer) { if (PROMPT in buffer) return buffer.substring(0, buffer.indexOf(PROMPT)) }
                if (lost) throw ObdException("The adapter disconnected.")
                promptSignal.receive()
            }
        }

        @Suppress("DEPRECATION")
        suspend fun write(gatt: BluetoothGatt, ch: BluetoothGattCharacteristic, data: ByteArray) {
            if (lost) throw ObdException("The adapter disconnected.")
            val type = if (ch.properties and BluetoothGattCharacteristic.PROPERTY_WRITE != 0) {
                BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
            } else {
                BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
            }
            written = CompletableDeferred()
            val started = if (Build.VERSION.SDK_INT >= 33) {
                gatt.writeCharacteristic(ch, data, type) == BluetoothStatusCodes.SUCCESS
            } else {
                ch.writeType = type
                ch.value = data
                gatt.writeCharacteristic(ch)
            }
            if (!started) throw ObdException("Couldn't send to the adapter.")
            // An error status is only logged (see onCharacteristicWrite): some cheap adapters report one and still obey.
            withTimeoutOrNull(2_000) { written.await() }
                ?: throw ObdTimeoutException("The adapter didn't confirm a write in time.")
        }

        @Suppress("DEPRECATION")
        suspend fun enableNotifications(gatt: BluetoothGatt, ch: BluetoothGattCharacteristic) {
            gatt.setCharacteristicNotification(ch, true)
            val cccd = ch.getDescriptor(CCCD) ?: return
            val value = if (ch.properties and BluetoothGattCharacteristic.PROPERTY_NOTIFY != 0) {
                BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
            } else {
                BluetoothGattDescriptor.ENABLE_INDICATION_VALUE
            }
            descriptorWritten = CompletableDeferred()
            val started = if (Build.VERSION.SDK_INT >= 33) {
                gatt.writeDescriptor(cccd, value) == BluetoothStatusCodes.SUCCESS
            } else {
                cccd.value = value
                gatt.writeDescriptor(cccd)
            }
            if (!started) throw ObdException("Couldn't turn on the adapter's replies.")
            val status = withTimeoutOrNull(3_000) { descriptorWritten.await() }
                // Android repeats the write while its pairing question is open, so this can end first.
                ?: throw ObdException(
                    "The adapter didn't confirm turning on its replies. If your phone shows a pairing request, accept it, then try again.",
                )
            // Other errors are tolerated: some cheap adapters report one and still work.
            if (GattText.needsPairing(status)) {
                throw ObdException("The adapter wants to be paired first. Accept the pairing request on your phone, then try again.")
            }
        }
    }

    companion object {
        private val CCCD: UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")
        /** Generic Access, Generic Attribute, Device Information, Battery: never the data channel. */
        private val standardServices = setOf("1800", "1801", "180a", "180f")

        /** True when any service or characteristic belongs to the bike's own family (see BikeUuids). */
        internal fun isBike(services: List<BluetoothGattService>): Boolean = services.any { s ->
            BikeUuids.isBikeUuid(s.uuid) || s.characteristics.any { BikeUuids.isBikeUuid(it.uuid) }
        }

        suspend fun connect(context: Context, device: BluetoothDevice, log: (String) -> Unit = {}): BleElmTransport {
            log("Connecting over Bluetooth LE to ${runCatching { device.name }.getOrNull() ?: "?"} (${device.address})")
            val cb = Callback(log)
            val gatt = device.connectGatt(context, false, cb, BluetoothDevice.TRANSPORT_LE)
                ?: throw ObdException("Couldn't start a Bluetooth connection.")
            try {
                if (withTimeoutOrNull(15_000) { cb.connected.await() } != true) {
                    throw ObdException("Couldn't connect to the adapter. Is it plugged in and powered?")
                }
                // One GATT operation at a time: wait for the MTU reply (or give up) before discovery.
                if (gatt.requestMtu(185)) withTimeoutOrNull(3_000) { cb.mtuChanged.await() }
                if (withTimeoutOrNull(10_000) { gatt.discoverServices(); cb.discovered.await() } != true) {
                    throw ObdException("Connected, but the adapter didn't list its services.")
                }
                gatt.services.forEach { s ->
                    log("Service ${s.uuid}")
                    s.characteristics.forEach { c -> log("  ${c.uuid} [${GattText.properties(c.properties)}]") }
                }
                // The adapter list can show the bike; adapter commands must never reach its electronics.
                if (isBike(gatt.services)) {
                    throw ObdException(BIKE_REFUSED)
                }
                val (notify, write) = pickCharacteristics(gatt)
                    ?: throw ObdException("This Bluetooth device doesn't look like an OBD adapter.")
                log("Using notify ${notify.uuid}, write ${write.uuid}")
                cb.enableNotifications(gatt, notify)
                return BleElmTransport(gatt, cb, write)
            } catch (e: Throwable) {
                log("Connection failed: ${e.message ?: e.javaClass.simpleName}")
                gatt.disconnect()
                gatt.close()
                throw e
            }
        }

        private fun pickCharacteristics(gatt: BluetoothGatt): Pair<BluetoothGattCharacteristic, BluetoothGattCharacteristic>? {
            val candidates = gatt.services.filter { s ->
                val short = s.uuid.toString().substring(4, 8)
                !(s.uuid.toString().endsWith("-0000-1000-8000-00805f9b34fb") && short in standardServices)
            }
            for (service in candidates) {
                val chars = service.characteristics
                val notify = chars.firstOrNull {
                    it.properties and (BluetoothGattCharacteristic.PROPERTY_NOTIFY or BluetoothGattCharacteristic.PROPERTY_INDICATE) != 0
                }
                val write = chars.firstOrNull {
                    it.properties and (BluetoothGattCharacteristic.PROPERTY_WRITE or BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE) != 0
                }
                if (notify != null && write != null) return notify to write
            }
            return null
        }
    }
}

/** ELM327 over classic Bluetooth (serial port profile), used by many older adapters. */
@SuppressLint("MissingPermission")
class ClassicElmTransport private constructor(private val socket: BluetoothSocket) : ElmTransport {
    private val lock = Mutex()
    private val input = socket.inputStream
    private val output = socket.outputStream

    override suspend fun request(command: String, timeoutMs: Long): String = lock.withLock {
        withContext(Dispatchers.IO) {
            try {
                while (input.available() > 0) input.read() // drop leftovers
                output.write((command + "\r").toByteArray(Charsets.US_ASCII))
                output.flush()
                val sb = StringBuilder()
                val deadline = System.currentTimeMillis() + timeoutMs
                while (true) {
                    if (input.available() > 0) {
                        val c = input.read()
                        if (c < 0) throw ObdException("The adapter disconnected.")
                        if (c.toChar() == PROMPT) break
                        sb.append(c.toChar())
                    } else {
                        if (System.currentTimeMillis() > deadline) throw ObdTimeoutException("The adapter didn't answer \"$command\" in time.")
                        delay(10) // unlike a sleep, ends at once when the rider cancels
                    }
                }
                sb.toString()
            } catch (e: IOException) {
                throw ObdException("The adapter disconnected.")
            }
        }
    }

    override fun close() {
        runCatching { socket.close() }
    }

    companion object {
        private val SPP: UUID = UUID.fromString("00001101-0000-1000-8000-00805f9b34fb")

        suspend fun connect(device: BluetoothDevice, log: (String) -> Unit = {}): ClassicElmTransport = withContext(Dispatchers.IO) {
            log("Connecting over classic Bluetooth to ${runCatching { device.name }.getOrNull() ?: "?"} (${device.address})")
            val socket = device.createRfcommSocketToServiceRecord(SPP)
            try {
                socket.connect() // blocking; can't be interrupted by coroutine cancellation
            } catch (e: Exception) {
                log("Connection failed: ${e.message ?: e.javaClass.simpleName}")
                runCatching { socket.close() }
                throw ObdException("Couldn't connect to the adapter. Pair it in Android's Bluetooth settings first (PIN is usually 1234 or 0000).")
            }
            // If the connection was cancelled while connect() was blocking, don't leak the open socket.
            if (!currentCoroutineContext().isActive) {
                runCatching { socket.close() }
                throw kotlinx.coroutines.CancellationException("Cancelled while connecting")
            }
            log("Adapter link up")
            ClassicElmTransport(socket)
        }
    }
}
