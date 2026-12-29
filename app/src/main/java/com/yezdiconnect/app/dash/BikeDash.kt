package com.yezdiconnect.app.dash

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.Context
import android.os.SystemClock
import com.yezdiconnect.app.bike.BikeRecorder
import com.yezdiconnect.app.bike.RecordingWriter
import com.yezdiconnect.app.ble.GattText
import com.yezdiconnect.app.ble.subscribe
import com.yezdiconnect.app.ble.write
import com.yezdiconnect.app.diag.DiagLog
import com.yezdiconnect.app.nav.Maneuver
import com.yezdiconnect.app.protocol.BikeUuids
import com.yezdiconnect.app.ui.Permissions
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import java.time.LocalTime
import java.util.UUID

enum class DashState { Off, NoBike, Searching, Connected }

/** Who wants the bike's own numbers. */
enum class Watcher { BikeTab, Ride }

/**
 * The connection to the bike's dash. It shows the next turn there, with the messages of the official app, and hears what the
 * bike says about itself. It connects by itself when there is a turn to show or someone watches, tries again as long as that is
 * so, and lets go of the bike afterwards.
 *
 * It writes only to the four addresses named in [BikeUuids] (arrow, two distances and the clock), and only for a turn.
 * All of it runs on the main thread, where the turns arrive. Only the bike's answers come on others.
 */
@SuppressLint("MissingPermission") // bike() finds nothing without the permission
class BikeDash(
    private val context: Context, private val scope: CoroutineScope, private val diag: DiagLog, val arrows: DashArrows,
    private val now: () -> LocalTime = LocalTime::now,
) {
    private val _state = MutableStateFlow(DashState.Off)
    val state: StateFlow<DashState> = _state.asStateFlow()

    private val _live = MutableStateFlow<BikeLive?>(null)
    /** What the bike says about itself. Null while it isn't connected or nobody watches. */
    val live: StateFlow<BikeLive?> = _live.asStateFlow()

    private val _wanted = MutableStateFlow<DashFrame?>(null)
    /** What the dash should show; null when nobody navigates. */
    val wanted: StateFlow<DashFrame?> = _wanted.asStateFlow()

    private val watchers = MutableStateFlow(emptySet<Watcher>())
    private val needed get() = _wanted.value != null || watchers.value.isNotEmpty()
    private var job: Job? = null
    private var lastNote: String? = null
    /** False while a turn may be left on the dash from a connection that broke. */
    private var clean = true

    /** The bike paired with this phone. shortcut: the first one; let the rider choose if someone pairs two. */
    fun bike(): BluetoothDevice? {
        if (!Permissions.hasBluetooth(context)) return null
        val paired = context.getSystemService(BluetoothManager::class.java)?.adapter?.bondedDevices.orEmpty()
        return paired.firstOrNull { BikeRecorder.looksLikeBike(it.name.orEmpty(), emptyList()) }
    }

    /** As long as [who] watches, the bike's own numbers are in [live]. */
    fun watch(who: Watcher, on: Boolean) {
        watchers.update { if (on) it + who else it - who }
        if (on) connect()
    }

    fun showManeuver(maneuver: Maneuver) {
        val frame = arrows.frame(maneuver)
        // No road: for a shared trip it can be a name.
        diag.log("DASH", "${maneuver.type} ${maneuver.distance?.display() ?: "-"}, ${maneuver.remaining?.display() ?: "-"} left, arrow ${frame.arrow}")
        show(frame)
    }

    /** Google Maps is looking for a new way. */
    fun showRerouting() = show(DashFrame(REROUTING, 0, 0))

    /** For the arrow test: shows arrow [number] together with that number as its distance. */
    fun test(number: Int) = show(DashFrame(number, number, number * 1000))

    fun clear() {
        _wanted.value = null
    }

    private fun show(frame: DashFrame) {
        _wanted.value = frame
        connect()
    }

    private fun connect() {
        if (job?.isActive != true) job = scope.launch(Dispatchers.Main.immediate) { stayConnected() }
    }

    private suspend fun stayConnected() {
        while (needed) {
            val bike = bike()
            if (bike == null) {
                note("No paired bike, or no Bluetooth")
                _state.value = DashState.NoBike
            } else {
                _state.value = DashState.Searching
                connectOnce(bike)
                _state.value = DashState.Searching
            }
            withTimeoutOrNull(if (bike == null) LOOK_MS else RETRY_MS) { combine(_wanted, watchers) { _, _ -> !needed }.first { it } }
        }
        _state.value = DashState.Off
    }

    /** Returns when the connection fails or breaks, or when nobody has needed it for a while. */
    private suspend fun connectOnce(bike: BluetoothDevice) {
        val link = Link()
        val gatt = bike.connectGatt(context, false, link, BluetoothDevice.TRANSPORT_LE) ?: return
        try {
            withTimeoutOrNull(CONNECT_MS) { combine(_wanted, watchers, link.up) { _, _, up -> !needed || up != null }.first { it } }
            if (link.up.value != true) return note("Bike not reached: ${GattText.status(link.status)}")
            gatt.discoverServices()
            if (withTimeoutOrNull(ANSWER_MS) { link.discovered.await() } != true) return note("The bike didn't list its services")
            note("Connected")
            _state.value = DashState.Connected
            coroutineScope {
                val listening = launch {
                    watchers.map { it.isNotEmpty() }.distinctUntilChanged().collectLatest { if (it) listen(gatt, link) else _live.value = null }
                }
                showTurns(gatt, link)
                listening.cancel()
            }
        } finally {
            _live.value = null
            gatt.disconnect()
            gatt.close()
        }
    }

    private suspend fun showTurns(gatt: BluetoothGatt, link: Link) {
        var clockSet = false
        var shown = if (clean) arrows.nothing else null
        while (link.up.value == true) {
            val frame = _wanted.value ?: arrows.nothing
            if (frame != shown) {
                clean = false
                // In one piece: a turn waits for one open question at most, not for one before each of its messages.
                link.requests.withLock {
                    if (!clockSet) now().run { write(gatt, link, BikeUuids.CLOCK, byteArrayOf(hour.toByte(), minute.toByte(), second.toByte())) }
                    clockSet = true
                    for ((address, value) in frame.messages()) write(gatt, link, address, value)
                }
                shown = frame
                clean = frame == arrows.nothing && link.up.value == true
                continue
            }
            val wasNeeded = needed
            withTimeoutOrNull(if (wasNeeded) Long.MAX_VALUE else LINGER_MS) {
                combine(_wanted, watchers, link.up) { next, _, up -> up != true || (next ?: arrows.nothing) != shown || needed != wasNeeded }.first { it }
            } ?: return
        }
        note("Connection lost: ${GattText.status(link.status)}")
    }

    /** Hears the bike's messages and reads what they leave out, until it is cancelled. */
    private suspend fun listen(gatt: BluetoothGatt, link: Link): Unit = coroutineScope {
        _live.value = BikeLive(heardAt = SystemClock.elapsedRealtime())
        link.onMessage = { address, value -> heard(address, value, whole = false) }
        launch {
            while (true) {
                delay(1_000)
                _live.update { it?.aged(SystemClock.elapsedRealtime()) }
            }
        }
        for (address in listOf(BikeUuids.SPEED, BikeUuids.REVS) + SLOW) {
            gatt.find(address)?.let { link.requests.withLock { link.ask(address) { gatt.subscribe(it) == true } } }
        }
        var round = 0
        while (true) {
            // The gear every second, in case the bike tells it that fast, and the others in turn.
            for (address in listOf(SLOW[0], SLOW[1 + round++ % (SLOW.size - 1)])) {
                val value = gatt.find(address)?.let { link.requests.withLock { link.ask(address) { gatt.readCharacteristic(it) } } }?.value
                if (value != null) heard(address, value, whole = true)
            }
            delay(1_000)
        }
    }

    private fun heard(address: UUID, value: ByteArray, whole: Boolean) {
        val before = _live.getAndUpdate { live -> live?.with(address, value.map { it.toInt() and 0xFF }, whole, SystemClock.elapsedRealtime()) } ?: return
        // How the slow values come shows whether a read gives newer ones than the messages do. The odometer changes too often.
        if (address in SLOW && address != BikeUuids.ODOMETER && _live.value?.get(address) != before[address]) {
            diag.log("BIKE", "${RecordingWriter.shortId(address)} ${GattText.hex(value)} (${if (whole) "read" else "sent"})")
        }
    }

    private fun BluetoothGatt.find(address: UUID): BluetoothGattCharacteristic? = services.firstNotNullOfOrNull { it.getCharacteristic(address) }

    private suspend fun write(gatt: BluetoothGatt, link: Link, address: UUID, value: ByteArray) {
        val target = gatt.find(address) ?: return note("This bike doesn't have $address")
        val answer = link.ask(address) { gatt.write(target, value, BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT) }
        if (link.up.value == true && answer?.status != BluetoothGatt.GATT_SUCCESS) {
            note("The bike didn't take a message: ${answer?.status?.let(GattText::status) ?: "no answer"}")
        }
    }

    /** Logs [text] unless it is what was logged last: a bike that's out of reach would fill the diagnostics. */
    private fun note(text: String) {
        if (text != lastNote) diag.log("DASH", text)
        lastNote = text
    }

    /** For tests of the screens. */
    internal fun showSample(live: BikeLive?) {
        _live.value = live
    }

    private class Answer(val status: Int, val value: ByteArray? = null)

    private class Link : BluetoothGattCallback() {
        /** Null until Android has an answer, false once the connection has failed or broken. */
        val up = MutableStateFlow<Boolean?>(null)
        @Volatile var status = 0
        val discovered = CompletableDeferred<Boolean>()
        @Volatile var onMessage: (UUID, ByteArray) -> Unit = { _, _ -> }
        /** Android takes one request at a time: whoever asks holds this. */
        val requests = Mutex()
        @Volatile private var asked: Pair<UUID, CompletableDeferred<Answer>>? = null

        /** Null when the request couldn't start, or when no answer came. */
        suspend fun ask(address: UUID, request: () -> Boolean): Answer? {
            val waiting = CompletableDeferred<Answer>()
            asked = address to waiting
            return if (up.value == true && request()) withTimeoutOrNull(ANSWER_MS) { waiting.await() } else null
        }

        private fun answer(address: UUID, answer: Answer) {
            // A late answer to an earlier question is none to this one.
            asked?.let { (about, waiting) -> if (about == address) waiting.complete(answer) }
        }

        override fun onConnectionStateChange(gatt: BluetoothGatt, status: Int, newState: Int) {
            this.status = status
            val connected = newState == BluetoothProfile.STATE_CONNECTED && status == BluetoothGatt.GATT_SUCCESS
            up.value = connected
            if (connected) return
            // Whoever waits for an answer won't get one any more.
            discovered.complete(false)
            asked?.second?.complete(Answer(status))
        }

        override fun onServicesDiscovered(gatt: BluetoothGatt, status: Int) {
            discovered.complete(status == BluetoothGatt.GATT_SUCCESS)
        }

        override fun onCharacteristicWrite(gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic, status: Int) =
            answer(characteristic.uuid, Answer(status))

        override fun onDescriptorWrite(gatt: BluetoothGatt, descriptor: BluetoothGattDescriptor, status: Int) =
            answer(descriptor.characteristic.uuid, Answer(status))

        // Android 13 and newer
        override fun onCharacteristicRead(gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic, value: ByteArray, status: Int) =
            answer(characteristic.uuid, Answer(status, value.takeIf { status == BluetoothGatt.GATT_SUCCESS }))

        override fun onCharacteristicChanged(gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic, value: ByteArray) =
            onMessage(characteristic.uuid, value)

        // Android 12 and older
        @Suppress("DEPRECATION")
        @Deprecated("Deprecated in Java")
        override fun onCharacteristicRead(gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic, status: Int) =
            answer(characteristic.uuid, Answer(status, characteristic.value.takeIf { status == BluetoothGatt.GATT_SUCCESS }))

        @Suppress("DEPRECATION")
        @Deprecated("Deprecated in Java")
        override fun onCharacteristicChanged(gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic) {
            onMessage(characteristic.uuid, characteristic.value ?: return)
        }
    }

    private companion object {
        /** What the official app sends while it looks for a new route, with both distances 0. */
        const val REROUTING = 40
        const val CONNECT_MS = 30_000L
        const val ANSWER_MS = 5_000L
        const val RETRY_MS = 5_000L
        /** For Bluetooth to be switched on or allowed. It only looks at Android's list of paired devices. */
        const val LOOK_MS = 1_000L
        /** Google Maps often starts anew right after it has ended, and after connecting the bike needs 100 seconds for its slow values. */
        const val LINGER_MS = 60_000L
        /** What the bike only tells now and then. Its messages have two bytes, so the rest has to be read. */
        val SLOW = listOf(BikeUuids.FUEL_AND_GEAR, BikeUuids.ODOMETER, BikeUuids.LAMPS, BikeUuids.RANGE)
    }
}
