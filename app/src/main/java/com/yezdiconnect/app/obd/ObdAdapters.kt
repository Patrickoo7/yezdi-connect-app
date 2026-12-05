package com.yezdiconnect.app.obd

/** Recognises Bluetooth OBD adapters by name, so they're listed first in the picker. */
object ObdAdapters {
    private val obdNames = listOf("OBD", "ELM", "VLINK", "V-LINK", "VGATE", "ICAR", "VEEPEAK", "KONNWEI", "BAFX", "CARISTA", "VIECAR", "STN")

    fun looksLikeObd(name: String): Boolean = name.uppercase().let { n -> obdNames.any { it in n } }
}
