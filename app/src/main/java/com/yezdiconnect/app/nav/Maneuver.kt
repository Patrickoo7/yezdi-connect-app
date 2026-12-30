package com.yezdiconnect.app.nav

enum class ManeuverType {
    STRAIGHT, TURN_LEFT, TURN_RIGHT, SLIGHT_LEFT, SLIGHT_RIGHT, SHARP_LEFT, SHARP_RIGHT,
    KEEP_LEFT, KEEP_RIGHT, U_TURN, ROUNDABOUT, MERGE, DESTINATION, UNKNOWN,
}

enum class DistanceUnit(val label: String) { METERS("m"), KILOMETERS("km"), FEET("ft"), MILES("mi"), YARDS("yd") }

data class Distance(val value: Double, val unit: DistanceUnit) {
    val meters: Double
        get() = when (unit) {
            DistanceUnit.METERS -> value
            DistanceUnit.KILOMETERS -> value * 1000
            DistanceUnit.FEET -> value * 0.3048
            DistanceUnit.MILES -> value * 1609.344
            DistanceUnit.YARDS -> value * 0.9144
        }

    fun display(): String {
        val v = if (value % 1.0 == 0.0) value.toLong().toString() else value.toString()
        return "$v ${unit.label}"
    }
}

/** One navigation step as shown by Google Maps' ongoing navigation notification. */
data class Maneuver(
    val type: ManeuverType,
    val distance: Distance?,
    val road: String?,
    /** What is left of the whole trip. */
    val remaining: Distance? = null,
    /** The same in Google Maps' own words: "21 min · 8.6 km · 9:15 pm ETA". */
    val trip: String? = null,
    /** What Google Maps wrote. Shown when [type] is unknown. */
    val instruction: String,
)

/** Whether nothing is left behind this step. Only near the end: further away, Google's rounding can hide a last turn. */
val Maneuver.arrives: Boolean get() {
    val left = remaining?.meters ?: return false
    val step = distance?.meters ?: return left <= 50
    return left <= 200 && step >= left
}
