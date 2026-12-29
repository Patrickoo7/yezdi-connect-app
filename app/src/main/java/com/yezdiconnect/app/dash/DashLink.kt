package com.yezdiconnect.app.dash

import com.yezdiconnect.app.alerts.PhoneAlert
import com.yezdiconnect.app.diag.DiagLog
import com.yezdiconnect.app.nav.Maneuver

/** What the app can show on the bike's dashboard. */
interface DashLink {
    fun showManeuver(maneuver: Maneuver)
    fun clearNavigation()
    fun showAlert(alert: PhoneAlert)
}

/**
 * Stand-in until the dash command format is known (docs/YOUR-TASKS.txt, task 2).
 * It logs what would be sent to the diagnostics log. Never the caller's or sender's name.
 */
class LoggingDashLink(private val diag: DiagLog) : DashLink {
    override fun showManeuver(maneuver: Maneuver) = record("NAV ${maneuver.type} ${maneuver.distance?.display() ?: "-"}") // no road: for a shared trip it can be a name
    override fun clearNavigation() = record("NAV clear")
    override fun showAlert(alert: PhoneAlert) = record("${alert.kind} (name not logged)")

    private fun record(line: String) = diag.log("DASH", line)
}
