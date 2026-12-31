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
import com.yezdiconnect.app.nav.ManeuverType
import com.yezdiconnect.app.protocol.BikeUuids
import com.yezdiconnect.app.ui.Permissions
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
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
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.time.LocalTime
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

enum class DashState { Off, NoBike, Searching, Connected }

/** Who wants the bike's own numbers. */
enum class Watcher { BikeTab, Ride }

/**
 * The connection to the bike's dash. It shows the next turn there, with the messages of the official app, and hears what the
 * bike says about itself. It connects by itself when there is a turn to show or someone watches, tries again as long as that is
 * so, and lets go of the bike afterwards.
 *
 * It writes only to the five addresses named in [BikeUuids] (arrow, two distances, signal bars and clock): the clock on
 * every connection, the phone's signal bars when they change, and the rest only for a turn.
 * All of it runs on the main thread, where the turns arrive. Only the bike's answers come on others.
 */
@SuppressLint("MissingPermission") // bike() finds nothing without the permission
class BikeDash(
    private val context: Context, private val scope: CoroutineScope, private val diag: DiagLog, val arrows: DashArrows,
    private val bars: () -> Int? = { signalBars(context) },
    private val now: () -> LocalTime = LocalTime::now,
) {
    private val _state = MutableStateFlow(DashState.Off)
    val state: StateFlow<DashState> = _state.asStateFlow()

    private val _live = MutableStateFlow<BikeLive?>(null)
    /** What the bike says about itself. Null while it isn't connected, or as long as nobody has watched. */
    val live: StateFlow<BikeLive?> = _live.asStateFlow()

    private val _wanted = MutableStateFlow<DashFrame?>(null)
    /** What the dash should show; null when nobody navigates. */
    val wanted: StateFlow<DashFrame?> = _wanted.asStateFlow()

    private val watchers = MutableStateFlow(emptySet<Watcher>())
    private val needed get() = _wanted.value != null || watchers.value.isNotEmpty()
    /** Nobody looks at the bike's numbers, and no turn is left on the dash. Then the phone's battery counts more than a quick connection. */
    private val patient get() = clean && _wanted.value == null && watchers.value == setOf(Watcher.Ride)
    private var job: Job? = null
    private var arrival: Job? = null
    private var lastNote: String? = null
    /** False while a turn may be left on the dash from a connection that broke. */
    private var clean = true
    /** Connections in a row that ended because the bike left a question open during a navigation. One alone can also mean that the ignition went off. */
    private var leftOpen = 0
    /** Its questions keep turns off the dash, so the app asks nothing more until the navigation ends. */
    private val onlyTurns get() = leftOpen > 1
    /** Signal messages in a row that the bike left without an answer. After two the app sends none any more: they would keep turns off the dash. */
    private var barsIgnored = 0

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

    /** Shows the destination flag for half a minute after arriving, then clears the dash unless something else is shown. */
    fun arrived() {
        arrival?.cancel()
        arrival = null
        leftOpen = 0
        if (_state.value != DashState.Connected) {
            _wanted.value = null
            return
        }
        val flag = DashFrame(arrows.number(ManeuverType.DESTINATION), 0, 0)
        _wanted.value = flag
        arrival = scope.launch(Dispatchers.Main.immediate) {
            delay(ARRIVED_MS)
            if (_wanted.value == flag) clear()
        }
    }

    fun clear() {
        arrival?.cancel()
        arrival = null
        _wanted.value = null
        leftOpen = 0
    }

    private fun show(frame: DashFrame) {
        arrival?.cancel()
        arrival = null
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
            val wasPatient = patient
            withTimeoutOrNull(if (bike == null) LOOK_MS else if (wasPatient) PATIENT_MS else RETRY_MS) {
                combine(_wanted, watchers) { _, _ -> !needed || wasPatient && !patient }.first { it }
            }
        }
        _state.value = DashState.Off
    }

    /** Returns when the connection fails or breaks, or when nobody has needed it for a while. */
    private suspend fun connectOnce(bike: BluetoothDevice) {
        val link = Link(::heard)
        val gatt = bike.connectGatt(context, false, link, BluetoothDevice.TRANSPORT_LE) ?: return
        try {
            withTimeoutOrNull(CONNECT_MS) { combine(_wanted, watchers, link.up) { _, _, up -> !needed || up != null }.first { it } }
            if (link.up.value != true) return note("Bike not reached: ${GattText.status(link.status)}")
            gatt.discoverServices()
            if (withTimeoutOrNull(ANSWER_MS) { link.discovered.await() } != true) return note("The bike didn't list its services")
            note("Connected")
            _state.value = DashState.Connected
            coroutineScope {
                // Not immediately, so that a turn goes out first.
                val listening = launch(Dispatchers.Main) {
                    launch {
                        while (true) {
                            delay(1_000)
                            _live.update { it?.aged(SystemClock.elapsedRealtime()) }
                        }
                    }
                    watchers.map { it.isNotEmpty() }.distinctUntilChanged().collectLatest { if (it) listen(gatt, link) }
                }
                val signalling = launch(Dispatchers.Main) { showBars(gatt, link) }
                showTurns(gatt, link)
                listening.cancel()
                signalling.cancel()
            }
        } finally {
            _live.value = null
            if (arrival?.isActive == true) clear()
            gatt.disconnect()
            gatt.close()
        }
    }

    private suspend fun showTurns(gatt: BluetoothGatt, link: Link) {
        var clockSet = false
        var shown = if (clean) arrows.nothing else null
        while (link.up.value == true) {
            val frame = _wanted.value ?: arrows.nothing
            val turn = frame != shown
            if (!clockSet || turn) {
                if (turn) clean = false
                // In one piece: a turn waits for one open question at most, not for one before each of its messages.
                link.alone {
                    if (!clockSet) now().run { write(gatt, link, BikeUuids.CLOCK, byteArrayOf(hour.toByte(), minute.toByte(), second.toByte())) }
                    clockSet = true
                    if (turn) for ((address, value) in frame.messages()) write(gatt, link, address, value)
                }
                // On a broken connection it may not have arrived. The next one shows it again.
                if (turn && link.up.value == true) {
                    shown = frame
                    clean = frame == arrows.nothing
                }
                continue
            }
            val wasNeeded = needed
            withTimeoutOrNull(if (wasNeeded) Long.MAX_VALUE else LINGER_MS) {
                combine(_wanted, watchers, link.up) { next, _, up -> up != true || (next ?: arrows.nothing) != shown || needed != wasNeeded }.first { it }
            } ?: return
        }
        if (_wanted.value != null && link.unanswered in SPOKEN) leftOpen++
        if (link.unanswered == BikeUuids.SIGNAL) barsIgnored++
        note("Connection lost: ${link.unanswered?.let { "no answer from ${RecordingWriter.shortId(it)}" } ?: GattText.status(link.status)}")
    }

    private suspend fun showBars(gatt: BluetoothGatt, link: Link) {
        var shown: Int? = null
        while (barsIgnored < 2) {
            val level = bars()
            if (level != null && level != shown) {
                link.alone { write(gatt, link, BikeUuids.SIGNAL, byteArrayOf(level.toByte())) }
                if (link.up.value == true) barsIgnored = 0
                shown = level
            }
            delay(BARS_MS)
        }
    }

    /** Turns on the bike's messages, and reads what they leave out, until it is cancelled. */
    private suspend fun listen(gatt: BluetoothGatt, link: Link) {
        _live.update { it ?: BikeLive(heardAt = SystemClock.elapsedRealtime()) }
        var round = 0
        var asking = false
        while (link.up.value == true) {
            if (onlyTurns) {
                link.messages.clear()
                delay(1_000)
                continue
            }
            for (address in SPOKEN - link.subscribed) {
                val characteristic = gatt.find(address, BluetoothGattCharacteristic.PROPERTY_INDICATE or BluetoothGattCharacteristic.PROPERTY_NOTIFY) ?: continue
                val status = link.alone { ask(address) { gatt.subscribe(characteristic) } }?.status ?: continue
                if (status == BluetoothGatt.GATT_SUCCESS) link.subscribed += address
                else if (link.complaints.add(address)) diag.log("BIKE", "${RecordingWriter.shortId(address)} doesn't start: ${GattText.status(status)}")
            }
            // It only asks while the rider looks at the numbers. Otherwise it listens: that costs less, and a question that stays
            // open would keep a turn off the dash. Only when the bike sends a slow message does it read that address once, for the bytes left out.
            val mayAsk = Watcher.BikeTab in watchers.value
            // After a pause all of them, so that no old one looks new. Then the gear every second, in case the bike has a new one that fast, and the others in turn.
            val questions = if (!mayAsk) {
                SLOW.filter { it in link.messages }
            } else {
                link.messages.clear()
                if (asking) listOf(SLOW[0], SLOW[1 + round++ % (SLOW.size - 1)]) else SLOW
            }
            asking = mayAsk
            for (address in questions) {
                if (!mayAsk && !link.messages.remove(address)) continue
                val characteristic = gatt.find(address, BluetoothGattCharacteristic.PROPERTY_READ) ?: continue
                link.alone { ask(address) { gatt.readCharacteristic(characteristic) } }
            }
            // Only an answer proves that the bike answers.
            if (link.up.value == true && questions.isNotEmpty()) leftOpen = 0
            delay(1_000)
        }
    }

    /** Called on Bluetooth's threads, so that everything is taken in the order in which it came. */
    private fun heard(address: UUID, value: ByteArray, whole: Boolean) {
        val before = _live.getAndUpdate { live -> live?.with(address, value.map { it.toInt() and 0xFF }, whole, SystemClock.elapsedRealtime()) } ?: return
        // How the slow values come shows whether a read gives newer ones than the messages do. Odometer and voltage change too often.
        val lamps = Lamp.entries.size
        if (address in SLOW && address != BikeUuids.ODOMETER && _live.value?.get(address)?.take(lamps) != before[address]?.take(lamps)) {
            diag.log("BIKE", "${RecordingWriter.shortId(address)} ${GattText.hex(value)} (${if (whole) "read" else "sent"})")
        }
    }

    /** With one of the [properties]: asking for more than a characteristic can do would look like a broken connection. */
    private fun BluetoothGatt.find(address: UUID, properties: Int): BluetoothGattCharacteristic? =
        services.firstNotNullOfOrNull { it.getCharacteristic(address) }?.takeIf { it.properties and properties != 0 }

    private suspend fun write(gatt: BluetoothGatt, link: Link, address: UUID, value: ByteArray) {
        val target = gatt.find(address, BluetoothGattCharacteristic.PROPERTY_WRITE) ?: return note("This bike doesn't take $address")
        val status = link.ask(address) { gatt.write(target, value, BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT) }?.status ?: return
        if (status != BluetoothGatt.GATT_SUCCESS) note("The bike didn't take a message: ${GattText.status(status)}")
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

    private class Answer(val status: Int)

    private class Link(private val heard: (address: UUID, value: ByteArray, whole: Boolean) -> Unit) : BluetoothGattCallback() {
        /** Null until Android has an answer, false once the connection has failed or broken. */
        val up = MutableStateFlow<Boolean?>(null)
        @Volatile var status = 0
        /** The address of the request that the bike left without an answer, if that ended the connection. */
        @Volatile var unanswered: UUID? = null
        val discovered = CompletableDeferred<Boolean>()
        val subscribed = mutableSetOf<UUID>()
        /** Addresses whose failure is in the diagnostics already. */
        val complaints = mutableSetOf<UUID>()
        /** Slow addresses whose message came and whose remaining bytes haven't been read yet. */
        val messages: MutableSet<UUID> = ConcurrentHashMap.newKeySet()
        private val requests = Mutex()
        @Volatile private var asked: Pair<UUID, CompletableDeferred<Answer>>? = null

        /** Android refuses a request while another one is open, also one that nobody waits for any more. So [block] is never cut short. */
        suspend fun <T> alone(block: suspend Link.() -> T): T = requests.withLock { withContext(NonCancellable) { block() } }

        /**
         * Only for use in [alone]. [request] tells whether Android took it, or null when no answer will come.
         * A bike that leaves one open for 5 seconds is gone, and nothing else would get through. Then this gives null and the connection ends.
         */
        suspend fun ask(address: UUID, request: () -> Boolean?): Answer? {
            val waiting = CompletableDeferred<Answer>()
            asked = address to waiting
            // Only now, so that a connection that breaks in between ends the waiting.
            if (up.value != true) return null
            val answer = when (request()) {
                true -> withTimeoutOrNull(ANSWER_MS) { waiting.await() }
                false -> null
                null -> Answer(BluetoothGatt.GATT_SUCCESS)
            }
            if (answer == null) {
                unanswered = address
                up.value = false
            }
            return answer
        }

        private fun answer(address: UUID, answer: Answer) {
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
        override fun onCharacteristicRead(gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic, value: ByteArray, status: Int) {
            if (status == BluetoothGatt.GATT_SUCCESS) heard(characteristic.uuid, value, true)
            answer(characteristic.uuid, Answer(status))
        }

        override fun onCharacteristicChanged(gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic, value: ByteArray) {
            if (characteristic.uuid in SLOW) messages += characteristic.uuid
            heard(characteristic.uuid, value, false)
        }

        // Android 12 and older
        @Suppress("DEPRECATION")
        @Deprecated("Deprecated in Java")
        override fun onCharacteristicRead(gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic, status: Int) =
            onCharacteristicRead(gatt, characteristic, characteristic.value ?: ByteArray(0), status)

        @Suppress("DEPRECATION")
        @Deprecated("Deprecated in Java")
        override fun onCharacteristicChanged(gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic) =
            onCharacteristicChanged(gatt, characteristic, characteristic.value ?: ByteArray(0))
    }

    private companion object {
        /** What the official app sends while it looks for a new route, with both distances 0. */
        const val REROUTING = 40
        const val CONNECT_MS = 30_000L
        const val ANSWER_MS = 5_000L
        const val RETRY_MS = 5_000L
        const val PATIENT_MS = 60_000L
        /** For Bluetooth to be switched on or allowed. It only looks at Android's list of paired devices. */
        const val LOOK_MS = 1_000L
        /** Google Maps often starts anew right after it has ended, and after connecting the bike needs 100 seconds for its slow values. */
        const val LINGER_MS = 60_000L
        const val ARRIVED_MS = 30_000L
        const val BARS_MS = 10_000L
        /** What the bike only tells now and then. Its messages have two bytes, so the rest has to be read. */
        val SLOW = listOf(BikeUuids.FUEL_AND_GEAR, BikeUuids.ODOMETER, BikeUuids.LAMPS, BikeUuids.RANGE)
        /** All that the bike tells about itself. */
        val SPOKEN = listOf(BikeUuids.SPEED, BikeUuids.REVS) + SLOW
    }
}
