package com.yezdiconnect.app.ble

import android.annotation.SuppressLint
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothStatusCodes
import android.os.Build
import java.util.UUID

private val CCCD: UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")

/**
 * Starts turning on the messages of [characteristic]; Android's answer comes in onDescriptorWrite. Null when the device has no
 * switch for them: then they come anyway, and there is no answer to wait for.
 */
@SuppressLint("MissingPermission") // callers check it before they connect
@Suppress("DEPRECATION")
fun BluetoothGatt.subscribe(characteristic: BluetoothGattCharacteristic): Boolean? {
    setCharacteristicNotification(characteristic, true)
    val cccd = characteristic.getDescriptor(CCCD) ?: return null
    val value = if (characteristic.properties and BluetoothGattCharacteristic.PROPERTY_NOTIFY != 0) {
        BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
    } else {
        BluetoothGattDescriptor.ENABLE_INDICATION_VALUE
    }
    return if (Build.VERSION.SDK_INT >= 33) {
        writeDescriptor(cccd, value) == BluetoothStatusCodes.SUCCESS
    } else {
        cccd.value = value
        writeDescriptor(cccd)
    }
}

/** Starts writing [value]; Android's answer comes in onCharacteristicWrite. Android 13 has a new way to do it. */
@SuppressLint("MissingPermission") // callers check it before they connect
@Suppress("DEPRECATION")
fun BluetoothGatt.write(characteristic: BluetoothGattCharacteristic, value: ByteArray, type: Int): Boolean =
    if (Build.VERSION.SDK_INT >= 33) {
        writeCharacteristic(characteristic, value, type) == BluetoothStatusCodes.SUCCESS
    } else {
        characteristic.writeType = type
        characteristic.value = value
        writeCharacteristic(characteristic)
    }
