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
    private val exitRegex = Regex("""\b(\d+)(?:st|nd|rd|th)\s+exit\b""", RegexOption.IGNORE_CASE)
    private val wordExits = listOf("first", "second", "third", "fourth", "fifth", "sixth", "seventh", "eighth")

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
     * @param lines the notification's text fields (title, text, big text, sub text), any may be null.
     * @return null when no line looks like a navigation step.
     */
    fun parse(vararg lines: String?): Maneuver? {
        val texts = lines.filterNotNull().map { it.trim() }.filter { it.isNotEmpty() }
        if (texts.isEmpty()) return null

        // The sub text ("12 min · 4.5 km · 10:42 ETA") is about the whole trip, the other lines about the next step.
        val (trip, step) = texts.partition(tripSummaryRegex::containsMatchIn)
        val distance = step.firstNotNullOfOrNull(::parseDistance)

        val instruction = texts.firstOrNull { line -> typeRules.any { (r, _) -> r.containsMatchIn(line) } }
        val type = instruction?.let { line -> typeRules.first { (r, _) -> r.containsMatchIn(line) }.second }
            ?: ManeuverType.UNKNOWN

        if (distance == null && instruction == null) return null

        val instructionText = instruction ?: step.firstOrNull { parseDistance(it) == null } ?: texts.first()
        return Maneuver(
            type = type,
            distance = distance,
            road = instruction?.let(::parseRoad),
            remaining = trip.firstNotNullOfOrNull(::parseDistance),
            trip = trip.firstOrNull(),
            roundaboutExit = if (type == ManeuverType.ROUNDABOUT) parseExit(instructionText) else null,
            instruction = instructionText,
        )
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

    private fun parseExit(instruction: String): Int? {
        exitRegex.find(instruction)?.let { return it.groupValues[1].toIntOrNull() }
        val lower = instruction.lowercase()
        wordExits.forEachIndexed { i, word -> if ("$word exit" in lower) return i + 1 }
        return null
    }
}
