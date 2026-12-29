package com.yezdiconnect.app.ble

import android.annotation.SuppressLint
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothStatusCodes
import android.os.Build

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
