package com.yezdiconnect.app.map

import androidx.annotation.StringRes
import com.yezdiconnect.app.R

/** Why Google doesn't show the map, in words the rider can act on. */
enum class MapProblem(@StringRes val text: Int) {
    WrongKey(R.string.map_problem_key),
    NotEnabled(R.string.map_problem_not_enabled),
    Restricted(R.string.map_problem_restricted),
    NeedsCard(R.string.map_problem_card),
    UsedUp(R.string.map_problem_used_up),
    Offline(R.string.map_problem_offline);

    companion object {
        private val GOOGLES_CODE = Regex("Google Maps JavaScript API error: (\\w+)")

        /** Reads one line that map.html or Google's script wrote to the page's console; null when it is no problem. */
        fun from(line: String): MapProblem? = when (GOOGLES_CODE.find(line)?.groupValues?.get(1) ?: line) {
            "Map: offline" -> Offline
            "ApiNotActivatedMapError", "ApiTargetBlockedMapError" -> NotEnabled
            "RefererNotAllowedMapError" -> Restricted
            "BillingNotEnabledMapError" -> NeedsCard
            "OverQuotaMapError" -> UsedUp
            "Map: key refused" -> WrongKey
            else -> if (GOOGLES_CODE.containsMatchIn(line)) WrongKey else null
        }
    }
}
