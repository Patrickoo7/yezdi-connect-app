package com.yezdiconnect.app.obd

import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothGattService
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.yezdiconnect.app.protocol.BikeUuids
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.util.UUID

@RunWith(AndroidJUnit4::class)
@Config(sdk = [35])
class BleElmTransportTest {

    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val device = BluetoothAdapter.getDefaultAdapter().getRemoteDevice("00:11:22:33:44:55")

    private fun uuid(short: String) = UUID.fromString("0000$short-0000-1000-8000-00805f9b34fb")

    /** A service with one notify + write characteristic, which is what an adapter looks like. */
    private fun service(service: UUID, characteristic: UUID) =
        BluetoothGattService(service, BluetoothGattService.SERVICE_TYPE_PRIMARY).apply {
            val c = BluetoothGattCharacteristic(
                characteristic,
                BluetoothGattCharacteristic.PROPERTY_NOTIFY or BluetoothGattCharacteristic.PROPERTY_WRITE,
                BluetoothGattCharacteristic.PERMISSION_WRITE,
            )
            c.addDescriptor(BluetoothGattDescriptor(uuid("2902"), BluetoothGattDescriptor.PERMISSION_WRITE))
            addCharacteristic(c)
        }

    private val ordinary = service(uuid("fff0"), uuid("fff1"))

    @Test fun `the bike is recognised by any service or characteristic of its family`() {
        assertTrue(BleElmTransport.isBike(listOf(service(BikeUuids.of(0x8100), uuid("fff1")))))
        assertTrue(BleElmTransport.isBike(listOf(ordinary, service(uuid("ffe0"), BikeUuids.of(0x8110)))))
        assertFalse(BleElmTransport.isBike(listOf(ordinary)))
    }

    @Test fun `connecting to the bike fails before anything is written or subscribed`() = runBlocking {
        val bike = service(BikeUuids.of(0x8100), BikeUuids.of(0x8110))
        val attempt = async(start = CoroutineStart.UNDISPATCHED) { runCatching { BleElmTransport.connect(context, device) } }
        val gatt: BluetoothGatt = shadowOf(device).bluetoothGatts.single()
        shadowOf(gatt).addDiscoverableService(bike)
        shadowOf(gatt).gattCallback.onConnectionStateChange(gatt, BluetoothGatt.GATT_SUCCESS, 2)
        val result = withTimeout(20_000) { attempt.await() }
        assertEquals(
            "That's the bike itself, not an OBD adapter, so nothing was sent to it. Choose the small adapter plugged into the bike.",
            result.exceptionOrNull()?.message,
        )
        val characteristic = bike.characteristics.single()
        @Suppress("DEPRECATION")
        assertEquals(null, characteristic.descriptors.single().value)
    }

    private fun gatt(): BluetoothGatt {
        val gatt = device.connectGatt(context, false, BleElmTransport.Callback {})
        shadowOf(gatt).addDiscoverableService(ordinary)
        gatt.discoverServices()
        return gatt
    }

    /** Runs [action] and delivers [status] the way Android would, once it is waiting. */
    private fun failure(action: suspend (BleElmTransport.Callback, BluetoothGatt) -> Unit, reply: (BleElmTransport.Callback, BluetoothGatt) -> Unit): Throwable? = runBlocking {
        val gatt = gatt()
        val cb = BleElmTransport.Callback {}
        val result = async(start = CoroutineStart.UNDISPATCHED) { runCatching { action(cb, gatt) } }
        reply(cb, gatt)
        delay(1)
        result.await().exceptionOrNull()
    }

    private val characteristic get() = ordinary.characteristics.single()

    private fun subscribeFailure(status: Int) = failure(
        { cb, gatt -> cb.enableNotifications(gatt, characteristic) },
        { cb, gatt -> cb.onDescriptorWrite(gatt, characteristic.descriptors.single(), status) },
    )

    @Test fun `an adapter that wants pairing says so`() {
        for (status in listOf(5, 15, 137)) {
            assertEquals(
                "The adapter wants to be paired first. Accept the pairing request on your phone, then try again.",
                subscribeFailure(status)?.message,
            )
        }
    }

    @Test fun `other errors when turning on replies are tolerated`() {
        assertEquals(null, subscribeFailure(133))
    }

    @Test fun `no confirmation of replies points to a pairing request still open`() {
        val e = failure({ cb, gatt -> cb.enableNotifications(gatt, characteristic) }, { _, _ -> })
        assertEquals(
            "The adapter didn't confirm turning on its replies. If your phone shows a pairing request, accept it, then try again.",
            e?.message,
        )
    }

    @Test fun `a write error is only logged, since some cheap adapters report one and still obey`() {
        val e = failure(
            { cb, gatt -> cb.write(gatt, characteristic, "ATI\r".toByteArray()) },
            { cb, gatt -> cb.onCharacteristicWrite(gatt, characteristic, 3) },
        )
        assertEquals(null, e)
    }
}
