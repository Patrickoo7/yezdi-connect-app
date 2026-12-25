package com.yezdiconnect.app.ble

/** Human-readable Bluetooth LE details for logs and the bike recorder. Pure Kotlin. */
object GattText {
    // BluetoothGattCharacteristic.PROPERTY_* values (Bluetooth Core spec, fixed).
    private val propertyNames = listOf(
        0x01 to "BROADCAST",
        0x02 to "READ",
        0x04 to "WRITE_NR",
        0x08 to "WRITE",
        0x10 to "NOTIFY",
        0x20 to "INDICATE",
        0x40 to "SIGNED_WRITE",
        0x80 to "EXTENDED",
    )

    fun properties(props: Int): String =
        propertyNames.filter { (bit, _) -> props and bit != 0 }.joinToString("|") { it.second }.ifEmpty { "none" }

    /** GATT / HCI status codes Android reports in callbacks. */
    fun status(code: Int): String = when (code) {
        0 -> "OK"
        2 -> "read not permitted"
        3 -> "write not permitted"
        5 -> "insufficient authentication (pairing needed)"
        6 -> "request not supported"
        8 -> "connection timeout"
        13 -> "invalid attribute length"
        15 -> "insufficient encryption (pairing needed)"
        19 -> "remote device ended the connection"
        22 -> "phone ended the connection"
        34 -> "link timeout"
        62 -> "connection failed to establish"
        133 -> "GATT error (133)"
        137 -> "authentication failed (pairing needed)"
        257 -> "GATT failure"
        else -> "status $code"
    }

    /** True for statuses that mean the bike wants to be paired (bonded) first. */
    fun needsPairing(code: Int): Boolean = code == 5 || code == 15 || code == 137

    fun hex(bytes: ByteArray): String = bytes.joinToString(" ") { "%02X".format(it.toInt() and 0xFF) }

    /** Printable ASCII, other bytes shown as '.'. */
    fun ascii(bytes: ByteArray): String =
        bytes.joinToString("") { val c = it.toInt() and 0xFF; if (c in 0x20..0x7E) c.toChar().toString() else "." }
}
