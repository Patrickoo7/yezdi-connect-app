package com.yezdiconnect.app.obd

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.content.Context
import android.os.SystemClock
import com.yezdiconnect.app.bike.BikeRecorder
import com.yezdiconnect.app.diag.DiagLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

sealed interface ObdState {
    data object Idle : ObdState
    data class Connecting(val adapterName: String, val step: String) : ObdState
    data class Connected(val adapterName: String, val info: ObdInfo, val vin: String?) : ObdState
    data class Failed(val adapterName: String, val message: String) : ObdState
}

private const val MIN_VOLTS = 5.0

/** Latest readings plus a running fuel estimate for this connection. */
data class ObdLive(
    val values: Map<ObdPid, Double>,
    val batteryVolts: Double?,
    val fuelRate: FuelRate?,
    val tripKm: Double,
    val tripLitres: Double,
    /** True when the bike or the adapter has stopped answering (e.g. ignition off); [values] are then the last known ones. */
    val stale: Boolean = false,
) {
    /** Battery voltage: the bike's own reading first, then the adapter's meter, which can be well off on cheap ones. */
    val volts: Double?
        get() = values[ObdPid.MODULE_VOLTAGE]?.takeIf { !stale && it >= MIN_VOLTS }
            ?: batteryVolts?.takeIf { it >= MIN_VOLTS } // some cheap adapters report 0.0

    /** Estimated km/l since connecting; null until enough fuel has been used to be meaningful. */
    val tripKmPerLitre: Double? get() = if (tripLitres >= 0.02 && tripKm >= 0.5) tripKm / tripLitres else null
}

sealed interface FaultCodes {
    data object NotRead : FaultCodes
    data object Reading : FaultCodes
    data class Read(val codes: List<Dtc>, val at: Long) : FaultCodes
    data class Failed(val message: String) : FaultCodes
}

data class SavedAdapter(val address: String, val name: String, val ble: Boolean)

/**
 * Owns the connection to an OBD adapter. Read-only: polls engine values, reads fault codes and the
 * VIN; never clears codes or writes to the bike.
 */
class ObdManager(
    private val context: Context,
    private val scope: CoroutineScope,
    private val diag: DiagLog,
) {

    private val _state = MutableStateFlow<ObdState>(ObdState.Idle)
    val state: StateFlow<ObdState> = _state.asStateFlow()

    private val _live = MutableStateFlow<ObdLive?>(null)
    val live: StateFlow<ObdLive?> = _live.asStateFlow()

    private val prefs = context.getSharedPreferences("obd", Context.MODE_PRIVATE)

    private val _faultCodes = MutableStateFlow(savedFaultCodes())
    val faultCodes: StateFlow<FaultCodes> = _faultCodes.asStateFlow()

    /** The adapter conversation of the last connection attempt, for "Share diagnostics". */
    @Volatile var lastConnectTranscript: List<String> = emptyList()
        private set

    private var job: Job? = null
    @Volatile private var session: ElmSession? = null
    private var lastAttempt: Pair<BluetoothDevice, Boolean>? = null

    /**
     * Bumped on every connect/disconnect. A connection job only touches shared state while its own
     * generation is current, so the cleanup of an old connection can't wipe out a newer one.
     */
    @Volatile private var generation = 0L

    val savedAdapter: SavedAdapter?
        get() {
            val address = prefs.getString("address", null) ?: return null
            return SavedAdapter(address, prefs.getString("name", null) ?: address, prefs.getBoolean("ble", true))
        }

    @SuppressLint("MissingPermission") // the UI asks for Bluetooth permissions before connecting
    fun connect(device: BluetoothDevice, ble: Boolean) {
        lastAttempt = device to ble
        // After Bluetooth was off, Android no longer knows the name of an adapter that isn't paired.
        val name = runCatching { device.name }.getOrNull()
            ?: savedAdapter?.takeIf { it.address == device.address }?.name
            ?: device.address
        start(name, device.address, ble) { log ->
            // Before any link: over classic Bluetooth the first thing sent would already be a command.
            if (BikeRecorder.looksLikeBike(name, device.uuids.orEmpty().map { it.uuid })) throw ObdException(BIKE_REFUSED)
            if (ble) BleElmTransport.connect(context, device, log) else ClassicElmTransport.connect(device, log)
        }
    }

    /** One connection from start to end. [open] makes the link; tests pass a fake adapter. */
    internal fun start(name: String, address: String, ble: Boolean, open: suspend (log: (String) -> Unit) -> ElmTransport) {
        disconnect()
        val gen = ++generation
        val connectLog = DiagLog(capacity = 600)
        val log: (String) -> Unit = { line ->
            connectLog.log("OBD", line)
            diag.log("OBD", line)
        }
        fun current() = gen == generation
        // Check and write under one lock, or a disconnect in between would leave this on screen.
        fun setState(s: ObdState) = synchronized(this@ObdManager) {
            if (current()) _state.value = s
        }
        fun markLiveOld() = synchronized(this@ObdManager) {
            if (current()) _live.value = _live.value?.copy(fuelRate = null, stale = true)
        }

        job = scope.launch {
            setState(ObdState.Connecting(name, "Connecting to the adapter…"))
            var transport: ElmTransport? = null
            try {
                transport = open(log)
                val s = ElmSession(transport, log, onSilence = ::markLiveOld)
                val info = s.initialize { step -> setState(ObdState.Connecting(name, step)) }
                val vin = runCatching { s.readVin() }.getOrNull()
                log(
                    "Connected: ${info.adapter}, ${info.protocol}, values " +
                        info.supportedPids.sorted().joinToString(" ") { "%02X".format(it) } + ", VIN ${vin ?: "unknown"}",
                )
                lastConnectTranscript = connectLog.lines()
                prefs.edit().putString("address", address).putString("name", name).putBoolean("ble", ble).apply()
                synchronized(this@ObdManager) {
                    if (!current()) return@launch
                    session = s
                    _faultCodes.value = FaultCodes.NotRead
                }
                setState(ObdState.Connected(name, info, vin))
                s.verbose = false // while polling, log only timeouts and new errors
                readFaultCodes()
                poll(s, info, gen)
            } catch (e: CancellationException) {
                if (currentCoroutineContext().isActive) {
                    // Not the rider disconnecting: some library timeout surfaced as a cancellation.
                    log("Stopped unexpectedly: ${e.message}")
                    lastConnectTranscript = connectLog.lines()
                    setState(ObdState.Failed(name, "The connection stopped unexpectedly. Try again."))
                } else {
                    throw e
                }
            } catch (e: Exception) {
                log("Failed: ${e.message ?: e.javaClass.simpleName}")
                lastConnectTranscript = connectLog.lines()
                setState(ObdState.Failed(name, e.message ?: "Connection failed."))
            } finally {
                transport?.close()
                synchronized(this@ObdManager) {
                    if (current()) {
                        session = null
                        _live.value = null
                        _faultCodes.value = savedFaultCodes()
                    }
                }
            }
        }
    }

    /** Reconnects to the last adapter that worked. */
    fun reconnect() {
        val saved = savedAdapter ?: return
        val adapter = context.getSystemService(BluetoothManager::class.java)?.adapter ?: return
        connect(adapter.getRemoteDevice(saved.address), saved.ble)
    }

    /** Tries the last adapter again (the one that just failed), or the saved one. */
    fun retry() {
        lastAttempt?.let { (device, ble) -> connect(device, ble) } ?: reconnect()
    }

    fun disconnect() {
        if (_state.value is ObdState.Connected || _state.value is ObdState.Connecting) diag.log("OBD", "Disconnected")
        synchronized(this) {
            generation++
            job?.cancel()
            job = null
            session = null
            _faultCodes.value = savedFaultCodes()
            _live.value = null
            _state.value = ObdState.Idle
        }
    }

    fun readFaultCodes() = readFaultCodes(shown = null)

    /** With [shown], a read nobody asked for: if it fails, the faults shown so far come back, but never an old "none". */
    private fun readFaultCodes(shown: FaultCodes?) {
        val s = session ?: return
        if (!publish(s, FaultCodes.Reading)) return
        scope.launch {
            s.verbose = true
            try {
                val codes = s.readFaultCodes()
                diag.log("OBD", "Fault codes: ${codes.joinToString { it.code + if (it.pending) " (pending)" else "" }.ifEmpty { "none" }}")
                val read = FaultCodes.Read(codes, System.currentTimeMillis())
                publish(s, read) { save(read) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // Also when this connection is gone by now: the old "none" is just as untrue then.
                if (e is UnreadableFaultException) forgetNoCodes()
                val faults = (shown as? FaultCodes.Read)?.takeIf { it.codes.isNotEmpty() }
                publish(s, faults ?: FaultCodes.Failed(e.message ?: "Couldn't read fault codes."))
            } finally {
                s.verbose = false
            }
        }
    }

    private fun forgetNoCodes() = synchronized(this) {
        val saved = savedFaultCodes()
        if (saved !is FaultCodes.Read || saved.codes.isNotEmpty()) return
        prefs.edit().remove("codes").remove("codesAt").apply()
        if (_faultCodes.value == saved) _faultCodes.value = FaultCodes.NotRead
    }

    /** Shows [value] only while [s] is still the live connection; a late read must not overwrite anything. */
    private fun publish(s: ElmSession, value: FaultCodes, alsoDo: () -> Unit = {}): Boolean = synchronized(this) {
        if (session !== s) return false
        alsoDo()
        _faultCodes.value = value
        true
    }

    /** Saved as "P0133 P0301?", where "?" marks a pending code. */
    private fun save(read: FaultCodes.Read) {
        val codes = read.codes.joinToString(" ") { it.code + if (it.pending) "?" else "" }
        prefs.edit().putString("codes", codes).putLong("codesAt", read.at).apply()
    }

    private fun savedFaultCodes(): FaultCodes {
        val text = prefs.getString("codes", null) ?: return FaultCodes.NotRead
        val codes = text.split(' ').filter { it.isNotEmpty() }.map { Dtc(it.removeSuffix("?"), pending = it.endsWith("?")) }
        return FaultCodes.Read(codes, prefs.getLong("codesAt", 0))
    }

    private suspend fun poll(s: ElmSession, info: ObdInfo, gen: Long) {
        // Few values every time so the needles move quickly; the rest change slowly.
        val fast = listOf(ObdPid.RPM, ObdPid.SPEED, ObdPid.INTAKE_PRESSURE, ObdPid.MAF)
            .filter { it.pid in info.supportedPids }
        val slow = listOf(
            ObdPid.THROTTLE, ObdPid.INTAKE_AIR_TEMP, ObdPid.COOLANT_TEMP, ObdPid.ENGINE_LOAD,
            ObdPid.OIL_TEMP, ObdPid.FUEL_LEVEL, ObdPid.MODULE_VOLTAGE,
        ).filter { it.pid in info.supportedPids }
        val values = mutableMapOf<ObdPid, Double>()
        val health = PollHealth()
        var battery: Double? = null
        var tripKm = 0.0
        var tripLitres = 0.0
        var cycle = 0
        var wasStale = false
        var readAgain = false
        var faultStatus: Int? = null
        val missed = mutableMapOf<ObdPid, Int>() // turns in a row without a value the bike did give before
        var last = SystemClock.elapsedRealtime()

        while (currentCoroutineContext().isActive && gen == generation) {
            val slowTurn = cycle % SLOW_EVERY == 0
            var answers = 0
            val asked = if (slowTurn) fast + slow else fast
            val unanswered = mutableListOf<ObdPid>()
            for (pid in asked) {
                val value = tolerant(s, health) { s.read(pid) }
                if (value != null) {
                    values[pid] = value
                    missed -= pid
                    answers++
                } else {
                    unanswered += pid
                }
            }
            // A value that stops while the others come must not stay on screen. A silent bike keeps them all, marked old.
            if (answers > 0) {
                for (pid in unanswered) {
                    missed[pid] = (missed[pid] ?: 0) + 1
                    if (missed.getValue(pid) >= MISSES_TO_DROP) values -= pid
                }
            }
            if (slowTurn) battery = tolerant(s, health) { s.batteryVoltage() } ?: battery
            // Asked last: nothing that can fail may stand between a reported fault and acting on it.
            val status = if (slowTurn && 0x01 in info.supportedPids) tolerant(s, health) { s.faultStatus() } else null
            // A turn with nothing to ask says nothing about the bike.
            if (asked.isNotEmpty()) health.onCycle(answers, expectAnswers = true)

            val stale = health.stale
            if (stale != wasStale) {
                diag.log("OBD", if (stale) "Bike stopped answering (ignition off?)" else "Bike answering again")
                wasStale = stale
            }
            val now = SystemClock.elapsedRealtime()
            val seconds = (now - last) / 1000.0
            last = now
            val speed = values[ObdPid.SPEED] ?: 0.0
            val rate = if (stale) null else estimateFuel(values, speed)
            // Fuel without a distance would spoil the trip's km per litre.
            val distanceKnown = ObdPid.SPEED in values || ObdPid.SPEED !in fast
            if (cycle > 0 && !stale && distanceKnown && seconds in 0.0..MAX_GAP_S) {
                tripKm += speed * seconds / 3600
                if (rate != null) tripLitres += rate.litresPerHour * seconds / 3600
            }
            val live = ObdLive(values.toMap(), battery, rate, tripKm, tripLitres, stale)
            val running = BikeCheck.isRunning(live)
            synchronized(this) {
                if (gen == generation) {
                    // Pending codes don't show in the status, so they are asked for once the engine is off. Asked first,
                    // so that the old result never shows with the engine off.
                    val engineOff = readAgain && !running && !stale
                    // The check-engine light may have come on: the status changed, or it is the first one and doesn't
                    // fit "no stored codes". Not while a read is under way; the next status is compared then.
                    val shown = _faultCodes.value
                    if (status != null && status != 0) forgetNoCodes() // now, in case the read for it never succeeds
                    val news = status.takeIf { shown != FaultCodes.Reading }
                    val changed = news != null && (faultStatus?.let { it != news }
                        ?: (news != 0 && shown is FaultCodes.Read && shown.codes.all { it.pending }))
                    if (engineOff || changed) readFaultCodes(shown)
                    // After a read for the engine, an old status would set off a second one.
                    faultStatus = if (engineOff) null else news ?: faultStatus
                    _live.value = live
                }
            }
            readAgain = running || stale
            cycle++
            delay(if (stale) STALE_PAUSE_MS else POLL_PAUSE_MS)
        }
    }

    /** Runs one request; a timeout is tolerated unless too many happen in a row. */
    private suspend fun <T> tolerant(s: ElmSession, health: PollHealth, request: suspend () -> T?): T? =
        try {
            request().also { health.onAnswer() }
        } catch (e: ObdTimeoutException) {
            val giveUp = health.onTimeout()
            diag.log("OBD", "Timeout (${health.consecutiveTimeouts} in a row)")
            // The adapter answered in between (or the resync would have ended the connection): it is the bike.
            if (giveUp) throw ObdException(ElmSession.BIKE_SILENT)
            null
        }

    companion object {
        private const val SLOW_EVERY = 5
        private const val MISSES_TO_DROP = 3
        private const val POLL_PAUSE_MS = 150L
        private const val STALE_PAUSE_MS = 1_000L
        private const val MAX_GAP_S = 10.0

        /** MAF if the bike has the sensor, otherwise speed-density from MAP + intake temp + RPM. */
        fun estimateFuel(values: Map<ObdPid, Double>, speedKmh: Double): FuelRate? {
            values[ObdPid.MAF]?.let { return FuelEconomy.fromMaf(it, speedKmh) }
            val map = values[ObdPid.INTAKE_PRESSURE] ?: return null
            val iat = values[ObdPid.INTAKE_AIR_TEMP] ?: return null
            val rpm = values[ObdPid.RPM] ?: return null
            return FuelEconomy.fromSpeedDensity(map, iat, rpm, speedKmh)
        }
    }

    /** For screenshot tests: show a connected state with sample readings. */
    internal fun showSample(state: ObdState, live: ObdLive?, codes: FaultCodes) {
        _state.value = state
        _live.value = live
        _faultCodes.value = codes
    }
}
