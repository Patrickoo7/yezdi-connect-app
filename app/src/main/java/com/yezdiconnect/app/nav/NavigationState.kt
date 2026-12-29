package com.yezdiconnect.app.nav

import android.app.PendingIntent
import android.os.SystemClock
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** What Google Maps' navigation says, shared between the notification listener and the UI. */
object NavigationState {
    private val _maneuver = MutableStateFlow<Maneuver?>(null)
    /** The next turn. Null while Google Maps looks for a new way, and when it doesn't navigate. */
    val maneuver: StateFlow<Maneuver?> = _maneuver.asStateFlow()

    private val _active = MutableStateFlow(false)
    /** Whether Google Maps navigates. */
    val active: StateFlow<Boolean> = _active.asStateFlow()

    private val _words = MutableStateFlow("")
    /** What Google Maps says, such as "Rerouting…" when there is no turn. */
    val words: StateFlow<String> = _words.asStateFlow()

    /** Google Maps' own button to end the navigation, when its notification has one. */
    @Volatile var exit: PendingIntent? = null
        private set

    private var comeBackUntil = 0L

    /** This app has opened Google Maps to navigate. The rider wants to see this app meanwhile. */
    fun startedHere() {
        comeBackUntil = SystemClock.elapsedRealtime() + 5 * 60_000
    }

    /** Whether the app should come to the front now. True only once after a start. */
    fun comeBack(): Boolean = (SystemClock.elapsedRealtime() < comeBackUntil).also { comeBackUntil = 0 }

    internal fun update(maneuver: Maneuver?, active: Boolean = maneuver != null, exit: PendingIntent? = null, words: String = "") {
        this.exit = exit
        _words.value = words
        _maneuver.value = maneuver
        _active.value = active
    }
}
