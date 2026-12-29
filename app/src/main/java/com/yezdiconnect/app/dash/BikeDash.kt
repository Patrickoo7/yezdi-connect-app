package com.yezdiconnect.app.dash

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.Context
import com.yezdiconnect.app.bike.BikeRecorder
import com.yezdiconnect.app.ble.GattText
import com.yezdiconnect.app.ble.write
import com.yezdiconnect.app.diag.DiagLog
import com.yezdiconnect.app.nav.Maneuver
import com.yezdiconnect.app.protocol.BikeUuids
import com.yezdiconnect.app.ui.Permissions
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.time.LocalTime
import java.util.UUID

enum class DashState { Off, Searching, Connected }

/**
 * Shows the next turn on the bike's dash, with the messages of the official app. It connects by itself when there is a
 * turn to show, tries again as long as there is one, and lets go of the bike afterwards.
 *
 * It writes only to the four addresses named in [BikeUuids]: arrow, two distances and the clock.
 * All of it runs on the main thread, where the turns arrive.
 */
@SuppressLint("MissingPermission") // bike() finds nothing without the permission
class BikeDash(
    private val context: Context, private val scope: CoroutineScope, private val diag: DiagLog, val arrows: DashArrows,
    private val now: () -> LocalTime = LocalTime::now,
) {
    private val _state = MutableStateFlow(DashState.Off)
    val state: StateFlow<DashState> = _state.asStateFlow()

    /** What the dash should show; null when nobody navigates. */
    private val wanted = MutableStateFlow<DashFrame?>(null)
    private var job: Job? = null
    private var lastNote: String? = null

    /** The bike paired with this phone. shortcut: the first one; let the rider choose if someone pairs two. */
    fun bike(): BluetoothDevice? {
        if (!Permissions.hasBluetooth(context)) return null
        val paired = context.getSystemService(BluetoothManager::class.java)?.adapter?.bondedDevices.orEmpty()
        return paired.firstOrNull { BikeRecorder.looksLikeBike(it.name.orEmpty(), emptyList()) }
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
        wanted.value = null
    }

    private fun show(frame: DashFrame) {
        wanted.value = frame
        if (job?.isActive != true) job = scope.launch(Dispatchers.Main.immediate) { keepShowing() }
    }

    private suspend fun keepShowing() {
        while (wanted.value != null) {
            val bike = bike()
            if (bike == null) {
                note("No paired bike, or no Bluetooth")
                break
            }
            _state.value = DashState.Searching
            connectAndShow(bike)
            _state.value = DashState.Searching
            withTimeoutOrNull(RETRY_MS) { wanted.first { it == null } }
        }
        _state.value = DashState.Off
    }

    /** Returns when the connection fails or breaks, or when there has been nothing to show for a while. */
    private suspend fun connectAndShow(bike: BluetoothDevice) {
        val link = Link()
        val gatt = bike.connectGatt(context, false, link, BluetoothDevice.TRANSPORT_LE) ?: return
        try {
            withTimeoutOrNull(CONNECT_MS) { combine(wanted, link.up) { frame, up -> frame == null || up != null }.first { it } }
            if (link.up.value != true) return note("Bike not reached: ${GattText.status(link.status)}")
            gatt.discoverServices()
            if (withTimeoutOrNull(ANSWER_MS) { link.discovered.await() } != true) return note("The bike didn't list its services")
            note("Connected")
            _state.value = DashState.Connected
            now().run { write(gatt, link, BikeUuids.CLOCK, byteArrayOf(hour.toByte(), minute.toByte(), second.toByte())) }
            var shown: DashFrame? = null
            while (link.up.value == true) {
                val frame = wanted.value ?: arrows.nothing
                if (frame != shown) {
                    for ((address, value) in frame.messages()) write(gatt, link, address, value)
                    shown = frame
                    continue
                }
                // Google Maps often starts anew right after it has ended, so the connection stays for a moment.
                val patience = if (wanted.value == null) LINGER_MS else Long.MAX_VALUE
                withTimeoutOrNull(patience) { combine(wanted, link.up) { next, up -> up != true || (next ?: arrows.nothing) != shown }.first { it } } ?: return
            }
            note("Connection lost: ${GattText.status(link.status)}")
        } finally {
            gatt.disconnect()
            gatt.close()
        }
    }

    private suspend fun write(gatt: BluetoothGatt, link: Link, address: UUID, value: ByteArray) {
        val target = gatt.services.firstNotNullOfOrNull { it.getCharacteristic(address) } ?: return note("This bike doesn't have $address")
        link.written = CompletableDeferred()
        if (link.up.value != true) return
        val status = if (gatt.write(target, value, BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT)) withTimeoutOrNull(ANSWER_MS) { link.written.await() } else null
        if (status != BluetoothGatt.GATT_SUCCESS) note("The bike didn't take a message: ${status?.let(GattText::status) ?: "no answer"}")
    }

    /** Logs [text] unless it is what was logged last: a bike that's out of reach would fill the diagnostics. */
    private fun note(text: String) {
        if (text != lastNote) diag.log("DASH", text)
        lastNote = text
    }

    private class Link : BluetoothGattCallback() {
        /** Null until Android has an answer, false once the connection has failed or broken. */
        val up = MutableStateFlow<Boolean?>(null)
        @Volatile var status = 0
        val discovered = CompletableDeferred<Boolean>()
        @Volatile var written = CompletableDeferred<Int>()

        override fun onConnectionStateChange(gatt: BluetoothGatt, status: Int, newState: Int) {
            this.status = status
            val connected = newState == BluetoothProfile.STATE_CONNECTED && status == BluetoothGatt.GATT_SUCCESS
            up.value = connected
            if (connected) return
            // Whoever waits for an answer won't get one any more.
            discovered.complete(false)
            written.complete(status)
        }

        override fun onServicesDiscovered(gatt: BluetoothGatt, status: Int) {
            discovered.complete(status == BluetoothGatt.GATT_SUCCESS)
        }

        override fun onCharacteristicWrite(gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic, status: Int) {
            written.complete(status)
        }
    }

    private companion object {
        /** What the official app sends while it looks for a new route, with both distances 0. */
        const val REROUTING = 40
        const val CONNECT_MS = 30_000L
        const val ANSWER_MS = 5_000L
        const val RETRY_MS = 5_000L
        const val LINGER_MS = 10_000L
    }
}
