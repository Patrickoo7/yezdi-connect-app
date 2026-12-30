package com.yezdiconnect.app.nav

/**
 * Turns the text of Google Maps' navigation notification into a [Maneuver].
 *
 * Google Maps puts the distance to the next step in one line (usually the title, e.g. "350 m")
 * and the instruction in another (e.g. "Turn left onto MG Road"). Which line holds what has
 * changed between app versions, so every line is searched for both.
 *
 * English only for now. The turn arrow itself is a bitmap; when text gives no turn direction,
 * the type is [ManeuverType.UNKNOWN] and the icon classifier (added once reference icons are
 * captured on a real phone) can fill it in.
 */
object ManeuverParser {

    private val distanceRegex = Regex(
        """(?<![\w.])(\d+(?:[.,]\d+)?)\s*(km|m|mi|ft|yd)\b""",
        RegexOption.IGNORE_CASE,
    )
    /** "1,234 km". Google never gives three decimals, so a comma before three digits isn't a decimal one. */
    private val thousandsRegex = Regex("""\d+,\d{3}""")
    private val roadRegex = Regex("""\b(?:onto|on to|toward|towards|on|into|via)\s+([^,\n]+)""", RegexOption.IGNORE_CASE)
    /** "ETA", a duration or a clock time. No "." clock: "1.25 km" is a distance. */
    private val tripSummaryRegex = Regex("""\bETA\b|\b\d+\s*(?:mins?|h|hrs?|hours?)\b|\b\d{1,2}:\d{2}\b""", RegexOption.IGNORE_CASE)
    /** Google Maps status lines that are neither a turn nor a destination. */
    private val statusRegex = Regex("""^(?:rerouting|starting navigation|searching for gps)[.…]*$""", RegexOption.IGNORE_CASE)

    /** Ordered: more specific phrases must come before the general ones they contain. */
    private val typeRules: List<Pair<Regex, ManeuverType>> = listOf(
        // Word boundaries (\b) matter: "Traffic ahead" must not count as "head" (straight on).
        """\bu-?turn\b|\bmake a u\b""" to ManeuverType.U_TURN,
        """\broundabout\b|\brotary\b|\btraffic circle\b""" to ManeuverType.ROUNDABOUT,
        """\barriv\w*|\bdestination\b|\byou have reached\b|\bis on the (left|right)\b""" to ManeuverType.DESTINATION,
        """\bsharp left\b""" to ManeuverType.SHARP_LEFT,
        """\bsharp right\b""" to ManeuverType.SHARP_RIGHT,
        """\bslight left\b|\bbear left\b""" to ManeuverType.SLIGHT_LEFT,
        """\bslight right\b|\bbear right\b""" to ManeuverType.SLIGHT_RIGHT,
        """\bkeep left\b|\bstay left\b|\bfork left\b|\btake the left fork\b|\buse the left\b""" to ManeuverType.KEEP_LEFT,
        """\bkeep right\b|\bstay right\b|\bfork right\b|\btake the right fork\b|\buse the right\b""" to ManeuverType.KEEP_RIGHT,
        """\bmerge\b""" to ManeuverType.MERGE,
        """\bturn left\b|\bleft turn\b|\bleft onto\b""" to ManeuverType.TURN_LEFT,
        """\bturn right\b|\bright turn\b|\bright onto\b""" to ManeuverType.TURN_RIGHT,
        """\bcontinue\b|\bhead\b|\bgo straight\b|\bstraight\b|\bstay on\b""" to ManeuverType.STRAIGHT,
    ).map { (pattern, type) -> Regex(pattern, RegexOption.IGNORE_CASE) to type }

    /**
     * Only Google's own turn words, and only at the start of the text: names of roads and places
     * contain the same words ("Head Post Office Rd", "Rotary Club Rd").
     */
    private val saidRules: List<Pair<Regex, ManeuverType>> = listOf(
        """^(?:make\s+a\s+)?u-?turn\b""" to ManeuverType.U_TURN,
        """^(?:at|enter|exit)\s+(?:the\s+)?roundabout\b""" to ManeuverType.ROUNDABOUT,
        """^(?:you\s+have\s+arrived|your\s+destination|arriv(?:e|ed|ing))\b""" to ManeuverType.DESTINATION,
        """^(?:turn\s+)?sharp\s+left\b""" to ManeuverType.SHARP_LEFT,
        """^(?:turn\s+)?sharp\s+right\b""" to ManeuverType.SHARP_RIGHT,
        """^(?:(?:turn\s+)?slight|bear)\s+left\b""" to ManeuverType.SLIGHT_LEFT,
        """^(?:(?:turn\s+)?slight|bear)\s+right\b""" to ManeuverType.SLIGHT_RIGHT,
        """^(?:keep|stay)\s+left\b""" to ManeuverType.KEEP_LEFT,
        """^(?:keep|stay)\s+right\b""" to ManeuverType.KEEP_RIGHT,
        """^merge\b""" to ManeuverType.MERGE,
        """^turn\s+left\b""" to ManeuverType.TURN_LEFT,
        """^turn\s+right\b""" to ManeuverType.TURN_RIGHT,
        """^head\s+(?:north(?:[\s-]?(?:east|west))?|south(?:[\s-]?(?:east|west))?|east|west|ne|nw|se|sw|n|s|e|w)\b""" to ManeuverType.STRAIGHT,
        """^(?:stay\s+on|continue|go\s+straight)\b""" to ManeuverType.STRAIGHT,
    ).map { (pattern, type) -> Regex(pattern, RegexOption.IGNORE_CASE) to type }

    /** The turn in Google's own words at the start of [text], or null when [text] is only a road or place name. */
    fun said(text: String?): ManeuverType? {
        val line = text?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        return saidRules.firstOrNull { (r, _) -> r.containsMatchIn(line) }?.second
    }

    /**
     * @param lines the notification's text fields (title, text, big text, sub text), any may be null.
     * @param picture when the notification carries a turn arrow icon, only [said] is trusted for the type
     *   and a trip summary suffices even when the step has no distance yet.
     * @return null when no line looks like a navigation step.
     */
    fun parse(vararg lines: String?, picture: Boolean = false): Maneuver? {
        val texts = lines.filterNotNull().map { it.trim() }.filter { it.isNotEmpty() }
        if (texts.isEmpty()) return null

        // The sub text ("12 min · 4.5 km · 10:42 ETA") is about the whole trip, the other lines about the next step.
        val (trip, step) = texts.partition(tripSummaryRegex::containsMatchIn)
        val distance = step.firstNotNullOfOrNull(::parseDistance)

        val instruction: String?
        val type: ManeuverType
        if (picture) {
            val spoken = step.firstNotNullOfOrNull { line -> said(line)?.let { line to it } }
            instruction = spoken?.first
            type = spoken?.second ?: ManeuverType.UNKNOWN
        } else {
            instruction = texts.firstOrNull { line -> typeRules.any { (r, _) -> r.containsMatchIn(line) } }
            type = instruction?.let { line -> typeRules.first { (r, _) -> r.containsMatchIn(line) }.second }
                ?: ManeuverType.UNKNOWN
        }

        if (distance == null && instruction == null && step.any(statusRegex::containsMatchIn)) return null

        val maneuver = Maneuver(
            type = type,
            distance = distance,
            road = instruction?.let(::parseRoad),
            remaining = trip.firstNotNullOfOrNull(::parseDistance),
            trip = trip.firstOrNull(),
            instruction = instruction ?: step.firstOrNull { parseDistance(it) == null } ?: texts.first(),
        )
        if (distance == null && instruction == null && !(picture && trip.isNotEmpty()) && !maneuver.arrives) return null
        return maneuver
    }

    fun parseDistance(text: String): Distance? {
        val match = distanceRegex.find(text) ?: return null
        val number = match.groupValues[1]
        val value = (if (thousandsRegex.matches(number)) number.replace(",", "") else number.replace(',', '.')).toDoubleOrNull() ?: return null
        val unit = when (match.groupValues[2].lowercase()) {
            "km" -> DistanceUnit.KILOMETERS
            "m" -> DistanceUnit.METERS
            "mi" -> DistanceUnit.MILES
            "ft" -> DistanceUnit.FEET
            "yd" -> DistanceUnit.YARDS
            else -> return null
        }
        return Distance(value, unit)
    }

    private fun parseRoad(instruction: String): String? {
        return roadRegex.find(instruction)?.groupValues?.get(1)?.trim()?.trimEnd('.')?.takeIf { it.isNotEmpty() }
    }
}
