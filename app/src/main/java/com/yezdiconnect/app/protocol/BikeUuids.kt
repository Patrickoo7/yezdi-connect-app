package com.yezdiconnect.app.protocol

import java.util.UUID

/**
 * The bike's own Bluetooth addresses. They differ only in their last four digits. What they are for comes from the
 * Bluetooth log of a ride with the official app and from this app's recorder.
 *
 * To the bike:
 *  - 8210 number of the arrow, 8220 metres to the turn, 8230 remaining distance (see DashFrame)
 *  - 8310 the phone's signal bars, 2 to 5 seen
 *  - 8510 clock: hour, minute, second
 *  - 8110, 8620: not seen in use yet. 9100 to 9300: probably firmware. Never write to these.
 *
 * From the bike, high byte first. A message carries only the first two bytes, a read the whole value.
 * What is beyond those two isn't checked on the bike yet:
 *  - 8410 speed in km/h, 8420 revs
 *  - 8430 fuel bars, gear (0 = neutral), riding mode (1 road, 2 rain, 3 off-road)
 *  - 8440 odometer, 8450 trips A and B: 3 bytes each, in 0.1 km
 *  - 8460 lamps: battery, engine, fuel, ABS, engine heat; then the battery in 0.1 V
 *  - 8470 average km/l, then the range in km (0xFFF = unknown)
 *  - 8480 handlebar buttons. 8610: not seen in use yet
 */
object BikeUuids {
    private const val FAMILY = "d6328aea-d630-4a83-b51b-1da8e8da"

    fun of(lastDigits: Int): UUID = UUID.fromString(FAMILY + "%04x".format(lastDigits))

    /** The only five addresses this app writes to. */
    val ARROW = of(0x8210)
    val TO_TURN = of(0x8220)
    val REMAINING = of(0x8230)
    val SIGNAL = of(0x8310)
    val CLOCK = of(0x8510)

    /** What the bike reports. A new speed and new revs come every second, on the recorded ride all others only every 100 seconds. */
    val SPEED = of(0x8410)
    val REVS = of(0x8420)
    val FUEL_AND_GEAR = of(0x8430)
    val ODOMETER = of(0x8440)
    val LAMPS = of(0x8460)
    val RANGE = of(0x8470)

    /** Whether [uuid] belongs to the bike's family. Used to recognise the bike in scans, and to keep adapter commands away from it. */
    fun isBikeUuid(uuid: UUID): Boolean = uuid.toString().startsWith(FAMILY)
}
