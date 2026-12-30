package com.yezdiconnect.app.dash

import android.content.Context
import com.yezdiconnect.app.nav.Maneuver
import com.yezdiconnect.app.nav.ManeuverType
import com.yezdiconnect.app.nav.ManeuverType.*
import kotlin.math.roundToInt

/**
 * Which number stands for which arrow on the bike's dash. No public list fits it, so the numbers come from a Yezdi Adventure:
 * three from photos taken during a ride with the official app, the others from the arrow test, which can also correct them.
 */
class DashArrows(context: Context) {
    private val prefs = context.getSharedPreferences("dash", Context.MODE_PRIVATE)

    /** No arrow and no distances. */
    val nothing: DashFrame get() = DashFrame(number(UNKNOWN), 0, 0)

    fun number(type: ManeuverType): Int = prefs.getInt(type.name, builtIn(type))

    fun frame(maneuver: Maneuver) = DashFrame(
        number(maneuver.type),
        toTurn = maneuver.distance?.meters?.roundToInt() ?: 0,
        remaining = maneuver.remaining?.meters?.roundToInt() ?: 0,
    )

    /**
     * Keeps what the rider saw for each number. The first number counts when several show the same arrow.
     * A wrong tap can't change the arrows known from the photos.
     */
    fun save(answers: Map<Int, ManeuverType>) {
        val edit = prefs.edit()
        for ((type, numbers) in answers.entries.groupBy({ it.value }, { it.key })) {
            if (type !in FROM_PHOTOS) edit.putInt(type.name, numbers.min())
        }
        edit.apply()
    }

    private fun builtIn(type: ManeuverType) = when (type) {
        STRAIGHT -> 1
        TURN_RIGHT -> 3
        TURN_LEFT -> 5
        SHARP_RIGHT -> 7
        SLIGHT_RIGHT -> 9
        SLIGHT_LEFT -> 13
        U_TURN -> 17
        KEEP_LEFT -> 19
        SHARP_LEFT -> 21
        KEEP_RIGHT -> 24
        UNKNOWN -> 26 // An empty place: never a guessed arrow, only the distance.
        MERGE -> 35
        DESTINATION -> 36
        ROUNDABOUT -> 39
    }

    private companion object {
        val FROM_PHOTOS = setOf(STRAIGHT, TURN_LEFT, SLIGHT_LEFT)
    }
}
