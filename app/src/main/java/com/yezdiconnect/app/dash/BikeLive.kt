package com.yezdiconnect.app.dash

import com.yezdiconnect.app.protocol.BikeUuids
import java.util.Locale
import java.util.UUID

/** The dash's warning lamps, in the order of the bike's bytes. */
enum class Lamp { Battery, Engine, Fuel, Abs, Heat }

/** What the bike says about itself: the bytes behind its addresses and what they mean (see [BikeUuids]). Null is not known yet. */
data class BikeLive(
    private val bytes: Map<UUID, List<Int>> = emptyMap(),
    private val heardAt: Long = 0,
    /** Whether the bike has gone silent, for example because the ignition is off. */
    val stale: Boolean = false,
    /** Whether the bike has shown that it tells a new gear at once. On the recorded ride it did so only every 100 seconds. */
    val tellsGear: Boolean = false,
    /** The gear as it was last read, when that was, and when it last was another one. */
    private val gearRead: Int? = null,
    private val gearReadAt: Long = 0,
    private val gearChangedAt: Long? = null,
    private val gearIsOld: Boolean = false,
) {
    val speedKmh: Int? get() = byte(BikeUuids.SPEED, 0)
    val rpm: Int? get() = number(BikeUuids.REVS, 0, 2)
    val fuelBars: Int? get() = byte(BikeUuids.FUEL_AND_GEAR, 0)
    /** 0 is neutral. Null while it may be an old one. */
    val gear: Int? get() = byte(BikeUuids.FUEL_AND_GEAR, 1).takeIf { gearIsLive }
    private val gearIsLive get() = tellsGear && !gearIsOld && !stale
    val odometerKm: Double? get() = number(BikeUuids.ODOMETER, 0, 3)?.div(10.0)
    val kmPerLitre: Int? get() = byte(BikeUuids.RANGE, 0)
    val rangeKm: Int? get() = number(BikeUuids.RANGE, 1, 2).takeIf { it != 0xFFF }
    val volts: Double? get() = byte(BikeUuids.LAMPS, 5)?.takeIf { it > 0 }?.div(10.0)
    /** Those that are on, as far as the bike has told. */
    val lamps: List<Lamp>? get() = bytes[BikeUuids.LAMPS]?.let { on -> Lamp.entries.filter { on.getOrNull(it.ordinal) == 1 } }
    val allLampsKnown: Boolean get() = bytes[BikeUuids.LAMPS].orEmpty().take(Lamp.entries.size).count { it == 0 || it == 1 } == Lamp.entries.size

    operator fun get(address: UUID): List<Int>? = bytes[address]

    /** This, after the bike has said [value]. A message tells only the first two bytes, a [whole] value all of them. */
    fun with(address: UUID, value: List<Int>, whole: Boolean, now: Long): BikeLive {
        // Until the bike has its first real values, it can only be read as zeros. No real value is zero as a whole.
        if (whole && value.all { it == 0 }) return this
        val old = bytes[address].orEmpty()
        // What a message leaves out still holds for the lamps, which stand alone, and for a number whose byte before it is the same.
        val restHolds = !whole && (address == BikeUuids.LAMPS || old.getOrNull(1) == value.getOrNull(1))
        // Only reads show how soon the bike has a new gear. Between them and messages, an answer can come after something newer.
        val gear = if (whole && address == BikeUuids.FUEL_AND_GEAR) value.getOrNull(1) else null
        val gearChanged = gear != null && gearRead != null && gear != gearRead
        return copy(
            bytes = bytes + (address to if (restHolds) value + old.drop(value.size) else value),
            heardAt = if (whole) heardAt else now,
            stale = stale && whole,
            // Two changes within 90 seconds can't come from a bike that has a new gear every 100.
            tellsGear = tellsGear || gearChanged && gearChangedAt != null && now - gearChangedAt < 90_000,
            gearRead = gear ?: gearRead,
            gearReadAt = if (gear != null) now else gearReadAt,
            gearChangedAt = if (gearChanged) now else gearChangedAt,
            gearIsOld = gearIsOld && gear == null,
        )
    }

    /** Speed and revs come every second, also at a standstill, and the gear is read about as often. */
    fun aged(now: Long): BikeLive = copy(stale = stale || now - heardAt > 3_000, gearIsOld = gearIsOld || now - gearReadAt > 3_000)

    private fun byte(address: UUID, index: Int): Int? = bytes[address]?.getOrNull(index)

    /** High byte first. */
    private fun number(address: UUID, from: Int, size: Int): Int? =
        bytes[address]?.takeIf { it.size >= from + size }?.subList(from, from + size)?.fold(0) { sum, byte -> sum * 256 + byte }

    override fun toString(): String {
        fun show(value: Any?) = if (value is Double) String.format(Locale.ROOT, "%.1f", value) else value?.toString() ?: "-"
        return "${if (stale) "silent, " else ""}${show(speedKmh)} km/h, ${show(rpm)} rpm, gear ${show(byte(BikeUuids.FUEL_AND_GEAR, 1))}${if (gearIsLive) "" else " (may be old)"}, " +
            "fuel ${show(fuelBars)}, ${show(kmPerLitre)} km/l, range ${show(rangeKm)} km, odometer ${show(odometerKm)} km, ${show(volts)} V, " +
            "lamps: ${lamps?.joinToString(" ")?.ifEmpty { "none" } ?: "-"}"
    }
}
