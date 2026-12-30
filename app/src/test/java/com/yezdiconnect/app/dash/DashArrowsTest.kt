package com.yezdiconnect.app.dash

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.yezdiconnect.app.YezdiApp
import com.yezdiconnect.app.nav.ManeuverParser
import com.yezdiconnect.app.nav.ManeuverType
import com.yezdiconnect.app.nav.ManeuverType.*
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [31])
class DashArrowsTest {
    private val app = ApplicationProvider.getApplicationContext<YezdiApp>()
    private val arrows = DashArrows(app)

    /** The line in the rider's diagnostics after the arrow test at the bike. */
    private val seenOnTheBike = "2 STRAIGHT, 3 TURN_RIGHT, 4 TURN_RIGHT, 6 TURN_LEFT, 7 SHARP_RIGHT, 8 SHARP_RIGHT, 9 SLIGHT_RIGHT, " +
        "10 SLIGHT_RIGHT, 11 SLIGHT_RIGHT, 12 SLIGHT_RIGHT, 14 SLIGHT_LEFT, 15 SLIGHT_LEFT, 16 SLIGHT_LEFT, 17 U_TURN, 18 U_TURN, " +
        "19 KEEP_LEFT, 20 KEEP_LEFT, 21 SHARP_LEFT, 22 KEEP_LEFT, 23 KEEP_LEFT, 24 KEEP_RIGHT, 25 TURN_LEFT, 26 UNKNOWN, 27 SLIGHT_LEFT, " +
        "28 SLIGHT_RIGHT, 29 STRAIGHT, 30 STRAIGHT, 31 STRAIGHT, 32 STRAIGHT, 33 STRAIGHT, 34 STRAIGHT, 35 MERGE, 36 DESTINATION, " +
        "37 DESTINATION, 38 DESTINATION, 39 ROUNDABOUT, 40 other, 100 other"

    @Test fun `a new installation knows every arrow that the rider saw in the arrow test`() {
        val fresh = ManeuverType.entries.associateWith(arrows::number)
        val answers = seenOnTheBike.split(", ").map { it.split(" ") }.filter { it[1] != "other" }
        arrows.save(answers.associate { (number, type) -> number.toInt() to ManeuverType.valueOf(type) })
        assertEquals(ManeuverType.entries.associateWith(arrows::number), fresh)
        assertEquals("a turn that isn't known, and no turn: an empty place", 26, fresh[UNKNOWN])
    }

    @Test fun `what the rider sees in the arrow test counts, also after a restart`() {
        arrows.save(mapOf(4 to TURN_RIGHT, 8 to SHARP_LEFT, 10 to TURN_RIGHT, 20 to UNKNOWN))
        val again = DashArrows(app)
        assertEquals("the first one found", 4, again.number(TURN_RIGHT))
        assertEquals(8, again.number(SHARP_LEFT))
        assertEquals("the one that shows no arrow", DashFrame(20, 0, 0), again.nothing)
        assertEquals("not seen in the test, so as before", 17, again.number(U_TURN))
    }

    @Test fun `a second test corrects the first, and one given up early keeps the rest`() {
        arrows.save(mapOf(3 to TURN_RIGHT, 30 to U_TURN))
        arrows.save(mapOf(8 to TURN_RIGHT))
        assertEquals(8, arrows.number(TURN_RIGHT))
        assertEquals(30, arrows.number(U_TURN))
    }

    @Test fun `a wrong tap can't change the arrows known from the photos`() {
        arrows.save(mapOf(7 to TURN_LEFT, 8 to STRAIGHT, 9 to SLIGHT_LEFT))
        assertEquals(listOf(1, 5, 13), listOf(STRAIGHT, TURN_LEFT, SLIGHT_LEFT).map(arrows::number))
    }

    @Test fun `a turn from Google Maps becomes what the dash shows`() {
        val turn = ManeuverParser.parse("350 m", "Turn left onto MG Road", null, "21 min · 8.6 km · 9:15 pm ETA")!!
        assertEquals(DashFrame(5, 350, 8_600), arrows.frame(turn))
        val start = ManeuverParser.parse("", "Head south", null, "23 min · 9.4 km · 9:15 pm ETA")!!
        assertEquals("no distance yet", DashFrame(1, 0, 9_400), arrows.frame(start))
    }
}
