package com.yezdiconnect.app.bike

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothProfile
import android.content.Context
import android.os.Build
import com.yezdiconnect.app.BuildConfig
import com.yezdiconnect.app.ble.GattText
import com.yezdiconnect.app.ble.subscribe
import com.yezdiconnect.app.diag.DiagLog
import com.yezdiconnect.app.protocol.BikeUuids
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.io.BufferedWriter
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

sealed interface RecorderState {
    data object Idle : RecorderState
    data class Connecting(val bikeName: String, val step: String) : RecorderState
    data class Recording(val bikeName: String, val startedAt: Long, val file: File) : RecorderState
    data class Finished(val bikeName: String, val file: File, val notifications: Int, val reason: String) : RecorderState
    data class Failed(val bikeName: String, val message: String, val file: File?) : RecorderState
}

/** One of the bike's characteristics as shown live in the recorder. */
data class CharacteristicStat(
    val id: String,
    val properties: String,
    val notifications: Int = 0,
    val lastValue: String? = null,
    val problem: String? = null,
    val name: String? = null,
)

/**
 * Records what the bike sends over Bluetooth, for working out its protocol.
 *
 * Read-only by design: it reads readable characteristics and 2901 names outside service 9000, and
 * turns on notifications (the standard descriptor write every Bluetooth app does). It never writes
 * to the bike's own characteristics and leaves service 9000 alone. Everything goes to a text file
 * in `files/recordings/` via [RecordingWriter]; the rider adds markers ("Rain mode", …) so values
 * can be matched to what happened.
 */
@SuppressLint("MissingPermission") // the UI asks for Bluetooth permissions before starting
class BikeRecorder(
    private val context: Context,
    private val scope: CoroutineScope,
    private val diag: DiagLog,
    private val pollMs: Long = 300,
    private val opTimeoutMs: Long = 5_000,
) {

    private val _state = MutableStateFlow<RecorderState>(RecorderState.Idle)
    val state: StateFlow<RecorderState> = _state.asStateFlow()

    private val _stats = MutableStateFlow<List<CharacteristicStat>>(emptyList())
    val stats: StateFlow<List<CharacteristicStat>> = _stats.asStateFlow()

    /** True when the bike refused a read/subscribe until it's paired (PIN). */
    private val _needsPairing = MutableStateFlow(false)
    val needsPairing: StateFlow<Boolean> = _needsPairing.asStateFlow()

    private val _lastMarker = MutableStateFlow<String?>(null)
    val lastMarker: StateFlow<String?> = _lastMarker.asStateFlow()

    /** When the recording or the last step began; null once the bike has told something new. */
    private val _waitingSince = MutableStateFlow<Long?>(null)
    val waitingSince: StateFlow<Long?> = _waitingSince.asStateFlow()

    private val lock = Any()
    private var job: Job? = null
    private var gatt: BluetoothGatt? = null
    private var writer: RecordingWriter? = null
    private var out: BufferedWriter? = null
    private var file: File? = null
    private val live = ConcurrentHashMap<UUID, CharacteristicStat>()
    private val seen = HashMap<Pair<UUID, Boolean>, List<Byte>>()
    private val readyRound = HashSet<UUID>()
    private var primed = false
    private var real8430 = false
    /** Whether the current step is about the buttons. In the others they only switch what the bike tells much later. */
    private var buttonStep = false
    @Volatile private var dirty = false
    @Volatile private var generation = 0L
    private var pairingRequested = false

    /** The saved recording files, newest first. */
    fun recordings(): List<File> = File(context.filesDir, "recordings").listFiles().orEmpty().sortedByDescending { it.lastModified() }

    fun start(device: BluetoothDevice) {
        stop("Restarted")
        val gen = ++generation
        val name = runCatching { device.name }.getOrNull() ?: device.address
        _needsPairing.value = false
        _lastMarker.value = null
        synchronized(lock) {
            seen.clear()
            readyRound.clear()
            primed = false
            real8430 = false
            _waitingSince.value = null
        }
        live.clear()
        _stats.value = emptyList()
        pairingRequested = false
        _state.value = RecorderState.Connecting(name, "Connecting to the bike…")
        job = scope.launch(Dispatchers.IO) { record(device, name, gen) }
    }

    /** Adds a rider marker ("Rain mode", …) to the recording and waits for the bike's answer. Pressed [buttons] are one only for their own step. */
    fun mark(label: String, buttons: Boolean = false) {
        val st = _state.value as? RecorderState.Recording ?: return
        val now = System.currentTimeMillis()
        synchronized(lock) {
            writer?.marker(label, now)
            primed = true
            buttonStep = buttons
            _waitingSince.value = now
        }
        val secs = (now - st.startedAt) / 1000
        _lastMarker.value = "$label · %d:%02d".format(secs / 60, secs % 60)
    }

    fun stop(reason: String = "Stopped by rider") {
        val st = _state.value
        generation++
        job?.cancel()
        job = null
        closeGatt()
        val count = finishFile(reason)
        synchronized(lock) { _waitingSince.value = null }
        _state.value = when (st) {
            is RecorderState.Recording -> RecorderState.Finished(st.bikeName, st.file, count, reason)
            is RecorderState.Connecting -> RecorderState.Idle
            else -> st
        }
        if (st is RecorderState.Recording || st is RecorderState.Connecting) diag.log("BIKE", "Recorder stopped: $reason ($count notifications)")
    }

    private suspend fun record(device: BluetoothDevice, name: String, gen: Long) {
        val started = System.currentTimeMillis()
        val f = openFile(started, device, name, gen) ?: return
        diag.log("BIKE", "Recorder connecting to $name (${device.address}), ${bondName(device.bondState)}")
        val cb = Callback(gen, device)
        val g = device.connectGatt(context, false, cb, BluetoothDevice.TRANSPORT_LE)
        if (g == null) return fail(gen, name, "Couldn't start a Bluetooth connection.", f)
        synchronized(lock) {
            if (gen != generation) {
                // Stopped while connectGatt was starting: don't leave this connection open.
                runCatching { g.close() }
                return
            }
            gatt = g
        }
        try {
            if (withTimeoutOrNull(20_000) { cb.connected.await() } != true) {
                return fail(gen, name, "Couldn't connect to the bike. Is the ignition on and the official app force-stopped?", f)
            }
            setState(gen, RecorderState.Connecting(name, "Reading what the bike offers…"))
            if (g.requestMtu(247)) withTimeoutOrNull(3_000) { cb.mtu.await() }
            if (withTimeoutOrNull(15_000) { g.discoverServices(); cb.discovered.await() } != true) {
                return fail(gen, name, "Connected, but the bike didn't list its services.", f)
            }
            writeGattTable(g)
            setState(gen, RecorderState.Connecting(name, "Subscribing to the bike's data…"))
            setup(g, cb)
            if (cb.lost) return fail(gen, name, "The bike disconnected during setup. Try again.", f)
            if (gen != generation) return
            val recordingStarted = System.currentTimeMillis()
            synchronized(lock) {
                readyRound.clear()
                primed = false
                real8430 = false
                _waitingSince.value = recordingStarted
            }
            _state.value = RecorderState.Recording(name, recordingStarted, f)
            note("Recording")
            val readable = bikeChars(g).filter { it.properties and BluetoothGattCharacteristic.PROPERTY_READ != 0 }
            var polling = readable.isNotEmpty()
            var next = 0
            while (currentCoroutineContext().isActive && gen == generation) {
                // The link may have dropped before the state said Recording, when the callback had nothing to end.
                if (cb.lost) {
                    onLinkLost(gen, cb.lostStatus)
                    break
                }
                if (polling) {
                    val ch = readable[next]
                    next = (next + 1) % readable.size
                    val (status, value) = cb.op(ch.uuid) { g.readCharacteristic(ch) }
                    val now = System.currentTimeMillis()
                    when {
                        cb.lost -> {
                            onLinkLost(gen, cb.lostStatus)
                            break
                        }
                        status == BluetoothGatt.GATT_SUCCESS && value != null -> onPollRead(ch.uuid, value, now, readable.size)
                        status == -1 || status == -2 -> {
                            // Once Android has an unanswered request, further reads are refused; keep listening to messages.
                            polling = false
                            val msg = "No answer from ${RecordingWriter.shortId(ch.uuid)}; stopped reading, listening only"
                            note(msg)
                            diag.log("BIKE", msg)
                        }
                        else -> markRoundVisited(ch.uuid, readable.size)
                    }
                }
                if (dirty) {
                    dirty = false
                    publishStats()
                }
                delay(pollMs)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            fail(gen, name, e.message ?: "Recording failed.", f)
        } finally {
            // If this recording was stopped or replaced, make sure its own connection is closed
            // (closing twice is harmless).
            if (gen != generation) {
                runCatching { g.disconnect() }
                runCatching { g.close() }
            }
        }
    }

    /** Everything outside service 9000 (probably firmware), which the recorder leaves alone. */
    private fun bikeChars(g: BluetoothGatt): List<BluetoothGattCharacteristic> =
        g.services.filter { it.uuid != FIRMWARE_SERVICE }.flatMap { it.characteristics }

    private fun writeGattTable(g: BluetoothGatt) {
        val services = g.services
        diag.log("BIKE", "Bike lists ${services.size} services, ${services.sumOf { it.characteristics.size }} characteristics")
        services.forEach { s ->
            write { it.service(s.uuid) }
            s.characteristics.forEach { c ->
                write { it.characteristic(c.uuid, c.properties, c.descriptors.map { d -> d.uuid }) }
                live[c.uuid] = CharacteristicStat(RecordingWriter.shortId(c.uuid), GattText.properties(c.properties))
            }
        }
        publishStats()
    }

    /** Reads every readable characteristic once, turns on notifications, then reads each 2901 name. One at a time. */
    private suspend fun setup(g: BluetoothGatt, cb: Callback) {
        val chars = bikeChars(g)
        var reads = 0
        var subscribed = 0
        var failed = 0
        for (ch in chars) {
            if (cb.lost) break
            if (ch.properties and BluetoothGattCharacteristic.PROPERTY_READ == 0) continue
            val (status, value) = cb.op(ch.uuid) { g.readCharacteristic(ch) }
            val now = System.currentTimeMillis()
            if (status == BluetoothGatt.GATT_SUCCESS && value != null) {
                write { it.read(ch.uuid, value, now) }
                live.computeIfPresent(ch.uuid) { _, s -> s.copy(lastValue = GattText.hex(value)) }
                synchronized(lock) { watchedPart(ch.uuid, value, message = false)?.let { seen[ch.uuid to false] = it } }
                reads++
            } else {
                problem(cb.device, ch.uuid, "read", status, now)
                failed++
            }
        }
        for (ch in chars) {
            if (cb.lost) break
            val notify = ch.properties and BluetoothGattCharacteristic.PROPERTY_NOTIFY != 0
            val indicate = ch.properties and BluetoothGattCharacteristic.PROPERTY_INDICATE != 0
            if (!notify && !indicate) continue
            var asked: Boolean? = false
            val (status, _) = cb.op(ch.uuid) { g.subscribe(ch).also { asked = it } == true }
            if (asked == null || status == BluetoothGatt.GATT_SUCCESS) subscribed++ else {
                problem(cb.device, ch.uuid, "subscribe", status, System.currentTimeMillis())
                failed++
            }
        }
        val names = mutableListOf<String>()
        for (ch in chars) {
            if (cb.lost) break
            val desc = ch.getDescriptor(USER_DESCRIPTION) ?: continue
            val (status, value) = cb.op(ch.uuid) { g.readDescriptor(desc) }
            val now = System.currentTimeMillis()
            if (status == BluetoothGatt.GATT_SUCCESS && value != null) {
                val text = value.toString(Charsets.UTF_8).trim { it <= ' ' }
                if (text.isNotEmpty()) {
                    write { it.name(ch.uuid, text, now) }
                    live.computeIfPresent(ch.uuid) { _, s -> s.copy(name = text) }
                    names += "${RecordingWriter.shortId(ch.uuid)}=$text"
                }
            } else {
                write { it.failed("name", ch.uuid, statusText(status), now) }
            }
        }
        if (names.isNotEmpty()) diag.log("BIKE", "Names: ${names.joinToString(", ")}")
        val summary = "Setup: $reads read, $subscribed subscribed, $failed failed"
        note(summary)
        diag.log("BIKE", summary)
        publishStats()
    }

    private fun onPollRead(uuid: UUID, value: ByteArray, now: Long, totalReadable: Int) {
        write { it.read(uuid, value, now) }
        val hex = GattText.hex(value)
        live.computeIfPresent(uuid) { _, s ->
            if (s.lastValue == hex) s else {
                dirty = true
                s.copy(lastValue = hex)
            }
        }
        synchronized(lock) {
            val part = watchedPart(uuid, value, message = false)
            val prev = if (part != null) seen.put(uuid to false, part) else null
            if (!primed) {
                if (uuid == BikeUuids.FUEL_AND_GEAR) {
                    if (value.any { it.toInt() != 0 }) {
                        real8430 = true
                    } else {
                        real8430 = false
                        readyRound.clear()
                    }
                }
                if (real8430) {
                    readyRound += uuid
                    if (readyRound.size >= totalReadable) {
                        primed = true
                        _waitingSince.value = null
                    }
                }
            } else if (part != null && prev != part && (prev != null || part.any { it.toInt() != 0 })) {
                _waitingSince.value = null
            }
        }
    }

    private fun markRoundVisited(uuid: UUID, totalReadable: Int) {
        synchronized(lock) {
            if (!primed && real8430) {
                readyRound += uuid
                if (readyRound.size >= totalReadable) {
                    primed = true
                    _waitingSince.value = null
                }
            }
        }
    }

    /** Bytes whose change counts as an answer from the bike: 8430 without fuel, first five bytes of 8460, 8450, 8610, and in the step for the buttons 8480 (also messages). */
    private fun watchedPart(uuid: UUID, value: ByteArray, message: Boolean): List<Byte>? = when {
        uuid == BUTTONS && !buttonStep -> null
        message -> if (uuid == BUTTONS) value.toList() else null
        uuid == BikeUuids.FUEL_AND_GEAR -> value.drop(1)
        uuid == BikeUuids.LAMPS -> value.take(5)
        uuid == TRIPS || uuid == BUTTONS || uuid == UNKNOWN_8610 -> value.toList()
        else -> null
    }

    private fun problem(device: BluetoothDevice, uuid: UUID, what: String, status: Int, time: Long) {
        val text = statusText(status)
        write { it.failed(what, uuid, text, time) }
        live.computeIfPresent(uuid) { _, s -> s.copy(problem = if (GattText.needsPairing(status)) "pairing needed" else "$what failed") }
        if (GattText.needsPairing(status)) {
            _needsPairing.value = true
            // Usually Android shows the pairing request by itself; ask once in case it doesn't.
            if (!pairingRequested && device.bondState == BluetoothDevice.BOND_NONE) {
                pairingRequested = true
                diag.log("BIKE", "Bike needs pairing; asking Android to pair")
                runCatching { device.createBond() }
            }
        }
    }

    private fun onNotification(uuid: UUID, value: ByteArray) {
        val now = System.currentTimeMillis()
        write { it.notification(uuid, value, now) }
        live.compute(uuid) { _, s ->
            val base = s ?: CharacteristicStat(RecordingWriter.shortId(uuid), "?")
            base.copy(notifications = base.notifications + 1, lastValue = GattText.hex(value))
        }
        synchronized(lock) {
            val part = watchedPart(uuid, value, message = true)
            if (part != null) {
                val prev = seen.put(uuid to true, part)
                if (primed && prev != part && (prev != null || part.any { it.toInt() != 0 })) {
                    _waitingSince.value = null
                }
            }
        }
        dirty = true
    }

    private fun onLinkLost(gen: Long, status: Int) {
        // Called by both the callback thread and the recording loop: only one may end the recording.
        val st = synchronized(lock) {
            val s = _state.value
            if (gen != generation || s !is RecorderState.Recording) return
            generation++
            _waitingSince.value = null
            s
        }
        val reason = "The bike disconnected (${GattText.status(status)})"
        closeGatt()
        val count = finishFile(reason)
        _state.value = RecorderState.Finished(st.bikeName, st.file, count, reason)
        diag.log("BIKE", "$reason after $count notifications")
    }

    private fun fail(gen: Long, name: String, message: String, f: File) {
        if (gen != generation) return
        diag.log("BIKE", "Recorder failed: $message")
        note(message)
        closeGatt()
        finishFile("Failed")
        synchronized(lock) { _waitingSince.value = null }
        _state.value = RecorderState.Failed(name, message, f)
    }

    private fun setState(gen: Long, s: RecorderState) {
        if (gen == generation) _state.value = s
    }

    private fun publishStats() {
        _stats.value = live.values.sortedBy { it.id }
    }

    // --- file ---

    /** Opens the recording file, unless this recording ([gen]) was already stopped. */
    private fun openFile(now: Long, device: BluetoothDevice, name: String, gen: Long): File? {
        val dir = File(context.filesDir, "recordings").apply { mkdirs() }
        // Keep the 20 newest recordings, this one included: every failed try makes one too.
        recordings().drop(19).forEach { it.delete() }
        val f = File(dir, "bike-${SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date(now))}.txt")
        synchronized(lock) {
            if (gen != generation) return null
            val o = f.bufferedWriter()
            out = o
            file = f
            writer = RecordingWriter(now) { line ->
                runCatching {
                    o.write(line)
                    o.newLine()
                    o.flush() // survive the app being closed mid-recording
                }
            }.also {
                it.header(
                    listOf(
                        "Started: ${SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date(now))}",
                        "App: ${BuildConfig.VERSION_NAME}; phone: ${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE}",
                        "Bike: $name (${device.address}), ${bondName(device.bondState)}",
                        "Read-only: this recorder read values and turned on notifications. It wrote nothing else to the bike.",
                    ),
                )
            }
        }
        return f
    }

    private fun write(block: (RecordingWriter) -> Unit) {
        synchronized(lock) { writer?.let(block) }
    }

    private fun note(text: String) = write { it.note(text, System.currentTimeMillis()) }

    /** Ends the file; returns the number of notifications recorded. */
    private fun finishFile(reason: String): Int = synchronized(lock) {
        val w = writer ?: return 0
        w.finish(reason, System.currentTimeMillis())
        runCatching { out?.close() }
        writer = null
        out = null
        w.notifications
    }

    private fun closeGatt() {
        val g = synchronized(lock) { gatt.also { gatt = null } } ?: return
        runCatching { g.disconnect() }
        runCatching { g.close() }
    }

    // --- Bluetooth callbacks ---

    private inner class Callback(private val gen: Long, val device: BluetoothDevice) : BluetoothGattCallback() {
        val connected = CompletableDeferred<Boolean>()
        val discovered = CompletableDeferred<Boolean>()
        val mtu = CompletableDeferred<Unit>()
        @Volatile private var pending: CompletableDeferred<Pair<Int, ByteArray?>>? = null
        @Volatile private var pendingUuid: UUID? = null
        @Volatile var lost = false
        @Volatile var lostStatus = 0

        /** Runs one GATT operation and waits for its callback. Status -1 = couldn't start, -2 = no reply. */
        suspend fun op(uuid: UUID, start: () -> Boolean): Pair<Int, ByteArray?> {
            if (lost) return -3 to null
            val d = CompletableDeferred<Pair<Int, ByteArray?>>()
            pendingUuid = uuid
            pending = d
            if (!start()) {
                pending = null
                return -1 to null
            }
            return withTimeoutOrNull(opTimeoutMs) { d.await() } ?: (-2 to null).also { pending = null }
        }

        private fun complete(uuid: UUID, status: Int, value: ByteArray?) {
            // Ignore a late reply for an earlier operation that already timed out.
            if (uuid == pendingUuid) pending?.complete(status to value)
        }

        override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) {
            if (newState == BluetoothProfile.STATE_CONNECTED && status == BluetoothGatt.GATT_SUCCESS) {
                diag.log("BIKE", "Bike link up")
                connected.complete(true)
            } else {
                diag.log("BIKE", "Bike link down: ${GattText.status(status)}")
                lostStatus = status
                lost = true
                pending?.complete(-3 to null)
                connected.complete(false)
                onLinkLost(gen, status)
            }
        }

        override fun onMtuChanged(g: BluetoothGatt, mtu: Int, status: Int) {
            diag.log("BIKE", "MTU $mtu (${GattText.status(status)})")
            this.mtu.complete(Unit)
        }

        override fun onServicesDiscovered(g: BluetoothGatt, status: Int) {
            discovered.complete(status == BluetoothGatt.GATT_SUCCESS)
        }

        // Android 13+
        override fun onCharacteristicRead(g: BluetoothGatt, ch: BluetoothGattCharacteristic, value: ByteArray, status: Int) {
            complete(ch.uuid, status, value)
        }

        // Android 12 and older (e.g. Galaxy M31)
        @Deprecated("Deprecated in Java")
        override fun onCharacteristicRead(g: BluetoothGatt, ch: BluetoothGattCharacteristic, status: Int) {
            @Suppress("DEPRECATION")
            complete(ch.uuid, status, ch.value)
        }

        // Android 13+
        override fun onDescriptorRead(g: BluetoothGatt, descriptor: BluetoothGattDescriptor, status: Int, value: ByteArray) {
            complete(descriptor.characteristic.uuid, status, value)
        }

        // Android 12 and older
        @Deprecated("Deprecated in Java")
        override fun onDescriptorRead(g: BluetoothGatt, descriptor: BluetoothGattDescriptor, status: Int) {
            @Suppress("DEPRECATION")
            complete(descriptor.characteristic.uuid, status, descriptor.value)
        }

        override fun onDescriptorWrite(g: BluetoothGatt, descriptor: BluetoothGattDescriptor, status: Int) {
            complete(descriptor.characteristic.uuid, status, null)
        }

        // Android 13+
        override fun onCharacteristicChanged(g: BluetoothGatt, ch: BluetoothGattCharacteristic, value: ByteArray) {
            if (gen == generation) onNotification(ch.uuid, value)
        }

        // Android 12 and older
        @Deprecated("Deprecated in Java")
        override fun onCharacteristicChanged(g: BluetoothGatt, ch: BluetoothGattCharacteristic) {
            @Suppress("DEPRECATION")
            if (gen == generation) onNotification(ch.uuid, ch.value ?: return)
        }
    }

    /** For screenshot tests. */
    internal fun showSample(
        state: RecorderState,
        stats: List<CharacteristicStat>,
        marker: String?,
        needsPairing: Boolean = false,
        waitingSince: Long? = null,
    ) {
        _state.value = state
        _stats.value = stats
        _lastMarker.value = marker
        _needsPairing.value = needsPairing
        _waitingSince.value = waitingSince
    }

    companion object {
        private val USER_DESCRIPTION: UUID = UUID.fromString("00002901-0000-1000-8000-00805f9b34fb")
        private val FIRMWARE_SERVICE: UUID = BikeUuids.of(0x9000)
        private val TRIPS: UUID = BikeUuids.of(0x8450)
        private val BUTTONS: UUID = BikeUuids.of(0x8480)
        private val UNKNOWN_8610: UUID = BikeUuids.of(0x8610)

        fun statusText(status: Int): String = when (status) {
            -1 -> "couldn't start"
            -2 -> "no reply (timeout)"
            -3 -> "bike disconnected"
            else -> GattText.status(status)
        }

        fun bondName(state: Int): String = when (state) {
            BluetoothDevice.BOND_BONDED -> "paired"
            BluetoothDevice.BOND_BONDING -> "pairing…"
            else -> "not paired"
        }

        /** Names and advertised services that suggest the rider's bike. */
        fun looksLikeBike(name: String, serviceUuids: List<UUID>): Boolean =
            serviceUuids.any { BikeUuids.isBikeUuid(it) } ||
                name.uppercase().let { n -> listOf("YEZDI", "JAWA", "BSA", "CLASSIC LEGENDS").any { it in n } }
    }
}
