package com.yezdiconnect.app.nav

import android.app.Notification
import android.content.Intent
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import com.yezdiconnect.app.MainActivity
import com.yezdiconnect.app.YezdiApp
import com.yezdiconnect.app.ui.Permissions

/**
 * Reads two kinds of notifications once the user grants notification access:
 *  - Google Maps' ongoing navigation notification → next turn for the dash;
 *  - incoming call and message notifications, only noted for now: how the dash wants them isn't known yet.
 * Nothing is stored or sent anywhere except the bike's dash. For "Share diagnostics", Google Maps
 * navigation texts are logged (see logMaps); call/message alerts are logged without any names.
 */
class PhoneNotificationListener : NotificationListenerService() {

    private val app get() = application as YezdiApp
    private val dash get() = app.dash
    private var lastSentManeuver: Maneuver? = null

    /** Key of the Google Maps notification currently followed as turn-by-turn navigation. */
    private var navKey: String? = null
    private var lastMapsLog: String? = null

    /** Key of the Google Maps notification that has shown a real turn since it appeared. */
    private var turnKey: String? = null

    override fun onListenerConnected() {
        app.diag.log("NAV", "Notification access connected")
        // Navigation may have ended (or moved on) while we were disconnected.
        clearNavigation()
        // Can be null or throw right after connecting.
        runCatching { activeNotifications }.getOrNull()
            ?.filter { it.packageName == GOOGLE_MAPS }
            ?.forEach(::onNotificationPosted)
        if (navKey == null) app.routePlanner.arrived()
    }

    override fun onListenerDisconnected() {
        app.diag.log("NAV", "Notification access disconnected")
        // No more updates will come: an old turn must not stay.
        clearNavigation()
    }

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        val n = sbn.notification ?: return
        when {
            sbn.packageName == GOOGLE_MAPS -> onMapsNotification(sbn, n)
            n.category == Notification.CATEGORY_CALL && sbn.packageName in DIALERS -> onAlert(sbn, "CALL")
            n.category == Notification.CATEGORY_MESSAGE -> onAlert(sbn, "MESSAGE")
        }
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification) {
        if (sbn.packageName != GOOGLE_MAPS) return
        val wasNavigation = sbn.key == navKey
        app.diag.log("NAV", "Google Maps notification removed (${if (wasNavigation) "navigation ended" else "not navigation"})")
        lastMapsLog = null
        if (sbn.key == turnKey) turnKey = null
        if (wasNavigation) {
            val arrived = lastSentManeuver?.let {
                it.type == ManeuverType.DESTINATION && (it.remaining?.meters ?: Double.MAX_VALUE) <= 50.0
            } == true
            clearNavigation(clearDash = !arrived)
            if (arrived) dash.arrived()
            app.routePlanner.arrived()
        }
    }

    private fun clearNavigation(clearDash: Boolean = true) {
        navKey = null
        turnKey = null
        lastSentManeuver = null
        NavigationState.update(null)
        if (clearDash) dash.clear()
    }

    /**
     * Google Maps' navigation notification is recognised by being ongoing and reading like a turn
     * instruction; its category isn't relied on (it has varied between Maps versions).
     */
    private fun onMapsNotification(sbn: StatusBarNotification, n: Notification) {
        val lines = texts(n)
        val ongoing = n.flags and Notification.FLAG_ONGOING_EVENT != 0
        val exit = exitButton(n)
        // Shared trips can carry a friend's photo, so only read the icon on a real turn-by-turn navigation notification.
        val picture = if (ongoing && n.category == Notification.CATEGORY_NAVIGATION && exit != null) {
            runCatching { n.getLargeIcon()?.loadDrawable(this)?.let(::pictureOf) }.getOrNull()
        } else {
            null
        }
        val parsed = if (ongoing) ManeuverParser.parse(*lines.toTypedArray(), picture = picture != null) else null
        val maneuver = parsed?.let {
            val said = it.type.takeUnless { t -> t == ManeuverType.UNKNOWN }
            val known = if (picture != null) app.turnPictures.type(picture, said) else said
            // With nothing left behind it, a plain straight arrow leads to the destination too.
            val ends = it.arrives && said == null && (known == null || known == ManeuverType.STRAIGHT)
            val type = if (ends) ManeuverType.DESTINATION else known ?: ManeuverType.UNKNOWN
            if (type == it.type) it else it.copy(type = type)
        }
        // "Arriving at 10:42" under a friend's name reads as a destination, so that alone proves no navigation.
        if (maneuver?.distance != null && maneuver.type != ManeuverType.DESTINATION && maneuver.type != ManeuverType.UNKNOWN) turnKey = sbn.key
        val navigation = n.category == Notification.CATEGORY_NAVIGATION || sbn.key == turnKey
        logMaps(n, lines, ongoing, maneuver, navigation)

        // Follow it if it reads as a turn, or if it's the navigation notification we already follow
        // (e.g. a "Rerouting…" update without a turn). A friend's shared trip can read like a turn too.
        if (!navigation || maneuver == null && sbn.key != navKey) return
        navKey = sbn.key
        NavigationState.update(maneuver, active = true, exit = exit, words = lines.firstOrNull { !it.isNullOrBlank() }.orEmpty())
        maneuver?.remaining?.let { app.routePlanner.remaining(it.meters) }
        if (maneuver != null && NavigationState.comeBack()) comeBack()
        // Google Maps reposts the notification often; only send real changes to the dash.
        if (maneuver == lastSentManeuver) return
        lastSentManeuver = maneuver
        if (maneuver != null) dash.showManeuver(maneuver) else dash.showRerouting()
    }

    /** Google Maps only had to open for a moment: the rider looks at our map while it guides them in the background. */
    private fun comeBack() {
        val allowed = Permissions.canComeBack(this)
        app.diag.log("NAV", "First turn after Start: ${if (allowed) "back to the front" else "not allowed to come to the front"}")
        if (!allowed) return
        // Without the second flag, Google Maps believes that the rider left it, and shrinks into a small window on our map.
        startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_USER_ACTION))
    }

    private fun exitButton(n: Notification) = n.actions.orEmpty().firstOrNull { EXIT.containsMatchIn(it.title ?: "") }?.actionIntent

    private fun texts(n: Notification): List<String?> {
        val e = n.extras
        return listOf(
            e.getCharSequence(Notification.EXTRA_TITLE)?.toString(),
            e.getCharSequence(Notification.EXTRA_TEXT)?.toString(),
            e.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString(),
            e.getCharSequence(Notification.EXTRA_SUB_TEXT)?.toString(),
        )
    }

    /**
     * Texts (the road name too) are logged only for notifications known to be [navigation]: the navigation
     * category, or one that has shown a real turn. Others, ongoing ones too, can name people (location sharing).
     * The destination's name never is.
     */
    private fun logMaps(n: Notification, lines: List<String?>, ongoing: Boolean, maneuver: Maneuver?, navigation: Boolean) {
        // On the last step Google writes the destination's name, which can be the rider's home.
        val last = maneuver != null && (maneuver.arrives || maneuver.distance != null && maneuver.remaining != null && maneuver.distance.meters >= maneuver.remaining.meters)
        fun q(s: String?) = when {
            !navigation -> "(text not logged)"
            s == null -> "-"
            last && s.any(Char::isLetter) && ManeuverParser.parseDistance(s) == null && ManeuverParser.said(s) == null -> "(destination)"
            else -> "\"$s\""
        }
        val summary = "Maps: category=${n.category ?: "-"} ongoing=$ongoing channel=${n.channelId ?: "-"} " +
            "title=${q(lines[0])} text=${q(lines[1])} big=${q(lines[2])} sub=${q(lines[3])} " +
            "icon=${if (n.getLargeIcon() != null) "yes" else "no"} buttons=${if (navigation) n.actions.orEmpty().joinToString { it.title ?: "" } else "-"} → " +
            (maneuver?.let { "${it.type} ${it.distance?.display() ?: "-"} ${it.road.takeIf { navigation && !last }.orEmpty()}".trim() } ?: "not a turn")
        if (summary != lastMapsLog) {
            lastMapsLog = summary
            app.diag.log("NAV", summary)
        }
    }

    private fun onAlert(sbn: StatusBarNotification, kind: String) {
        // Group summaries and our own notifications are not real alerts.
        if (sbn.notification.flags and Notification.FLAG_GROUP_SUMMARY != 0) return
        if (sbn.packageName == packageName) return
        // The dash can't show it yet: how it wants calls and messages isn't known.
        app.diag.log("ALERT", "$kind via ${sbn.packageName} (name not logged)")
    }

    companion object {
        const val GOOGLE_MAPS = "com.google.android.apps.maps"
        /** Not "Add stop" or "Stop sharing". shortcut: English only, and End opens Google Maps in other languages; add words when the turns get them. */
        private val EXIT = Regex("""\bexit\b|\b(end|stop|close)\b.*\bnavigation\b|^(end|stop|close)$""", RegexOption.IGNORE_CASE)
        private val DIALERS = setOf(
            "com.google.android.dialer",
            "com.android.dialer",
            "com.samsung.android.dialer",
            "com.samsung.android.incallui", // Samsung's incoming-call screen (One UI)
            "com.android.incallui",
            "com.android.server.telecom",
        )
    }
}
