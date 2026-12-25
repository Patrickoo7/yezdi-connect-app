package com.yezdiconnect.app.nav

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Latest navigation step, shared between the notification listener and the UI. */
object NavigationState {
    private val _maneuver = MutableStateFlow<Maneuver?>(null)
    val maneuver: StateFlow<Maneuver?> = _maneuver.asStateFlow()

    internal fun update(maneuver: Maneuver?) { _maneuver.value = maneuver }
}
