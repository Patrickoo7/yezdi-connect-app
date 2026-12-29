package com.yezdiconnect.app.dash

import android.content.Context
import com.yezdiconnect.app.nav.Maneuver
import com.yezdiconnect.app.nav.ManeuverType
import com.yezdiconnect.app.nav.ManeuverType.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlin.math.roundToInt

/**
 * Which number stands for which arrow on this dash. No public list fits it. Three numbers are known from photos taken
 * during a ride with the official app; the rider finds the others once, with the arrow test.
 * An arrow that isn't known is never guessed: the dash then shows only the distance.
 */
class DashArrows(context: Context) {
    private val prefs = context.getSharedPreferences("dash", Context.MODE_PRIVATE)

    private val _tested = MutableStateFlow(prefs.getBoolean("tested", false))

    /** Whether the rider has done the arrow test. */
    val tested: StateFlow<Boolean> = _tested.asStateFlow()

    /** No arrow and no distances. */
    val nothing: DashFrame get() = DashFrame(number(UNKNOWN), 0, 0)

    fun number(type: ManeuverType): Int = known(type) ?: SAME_DIRECTION[type]?.let(::known) ?: known(UNKNOWN)!!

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
        val edit = prefs.edit().putBoolean("tested", true)
        for ((type, numbers) in answers.entries.groupBy({ it.value }, { it.key })) {
            if (type == UNKNOWN || type !in FROM_PHOTOS) edit.putInt(type.name, numbers.min())
        }
        edit.apply()
        _tested.value = true
    }

    private fun known(type: ManeuverType): Int? = prefs.getInt(type.name, FROM_PHOTOS[type] ?: -1).takeIf { it >= 0 }

    private companion object {
        /** 100 is what the official app sends before there is a turn. */
        val FROM_PHOTOS = mapOf(STRAIGHT to 1, TURN_LEFT to 5, SLIGHT_LEFT to 13, UNKNOWN to 100)
        val SAME_DIRECTION = mapOf(
            SHARP_LEFT to TURN_LEFT, SHARP_RIGHT to TURN_RIGHT, KEEP_LEFT to SLIGHT_LEFT, KEEP_RIGHT to SLIGHT_RIGHT,
        )
    }
}
