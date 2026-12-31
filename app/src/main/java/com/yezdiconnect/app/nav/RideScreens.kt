package com.yezdiconnect.app.nav

/** What the Map tab shows while Google Maps navigates. */
enum class RideScreen {
    /** Nothing to do for a while, and the bike's dash shows the turn anyway: almost black. */
    REST,
    /** A turn that has just been announced, or one that only the phone shows, because the dash isn't there. */
    LATER,
    /** The turn is near. */
    NOW,
    /** The app as usual, with the map. */
    MAP,
}

/** Lets the screen rest between two turns. */
class RideScreens {
    private var step: Pair<ManeuverType, String?>? = null
    private var meters: Double? = null
    private var since = 0L
    private var near = false
    private var stoodSince: Long? = null

    /** To be asked about once a second. [now] is in milliseconds, from a clock that never jumps. [onDash]: the bike shows the turn too. */
    fun next(turn: Maneuver?, kmh: Double?, onDash: Boolean, now: Long): RideScreen {
        val left = turn?.distance?.meters
        val key = turn?.let { it.type to it.road }
        if (key != step || left != null && left > (meters ?: left) + JUMP_M) {
            step = key
            since = now
            near = false
        }
        meters = left
        // Once near, it stays near: braking must not send the screen to rest just before the turn.
        if (left == null || left <= maxOf(NEAR_M, (kmh ?: 0.0) / 3.6 * NEAR_S)) near = true
        stoodSince = if (kmh != null && kmh < 1) stoodSince ?: now else null
        val stands = stoodSince?.let { now - it >= STANDS_MS } == true
        return when {
            onDash && left != null && (stands || !near && now - since >= NEW_MS) -> RideScreen.REST
            // The app never guesses an arrow. The map shows the way.
            near && turn?.type == ManeuverType.UNKNOWN -> RideScreen.MAP
            near -> RideScreen.NOW
            else -> RideScreen.LATER
        }
    }

    companion object {
        const val NEAR_M = 200.0
        const val NEAR_S = 30
        const val NEW_MS = 8_000L
        const val STANDS_MS = 60_000L
        /** Google counts down. A distance that grows by more than this belongs to the next turn. */
        private const val JUMP_M = 100.0
    }
}
