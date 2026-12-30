package com.yezdiconnect.app.nav

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ManeuverParserTest {

    @Test fun `distance in title, turn in text`() {
        val m = ManeuverParser.parse("350 m", "Turn left onto MG Road", null, "12 min · 4.5 km · 10:42 ETA")!!
        assertEquals(ManeuverType.TURN_LEFT, m.type)
        assertEquals(350.0, m.distance!!.meters, 0.001)
        assertEquals("MG Road", m.road)
    }

    @Test fun `trip summary distance is not taken as step distance`() {
        val m = ManeuverParser.parse(null, "Turn right", null, "12 min · 4.5 km · 10:42 ETA")!!
        assertEquals(ManeuverType.TURN_RIGHT, m.type)
        assertNull(m.distance)
    }

    @Test fun `keeps what Google Maps says about the whole trip, in its own words`() {
        assertEquals("21 min · 8.6 km · 9:15 pm ETA", ManeuverParser.parse("350 m", "Turn left onto MG Road", null, "21 min · 8.6 km · 9:15 pm ETA")!!.trip)
        assertNull(ManeuverParser.parse("350 m", "Turn left onto MG Road")!!.trip)
    }

    /** In the form Google Maps uses on the rider's phone. */
    @Test fun `the trip summary tells the remaining distance`() {
        val far = ManeuverParser.parse("7.4 km", "Stay on NH 48", null, "21 min · 8.6 km · 9:15\u202fpm ETA")!!
        assertEquals(ManeuverType.STRAIGHT, far.type)
        assertEquals(7_400.0, far.distance!!.meters, 0.001)
        assertEquals(8_600.0, far.remaining!!.meters, 0.001)
        val start = ManeuverParser.parse("", "Head south", null, "23 min · 9.4 km · 9:15\u202fpm ETA")!!
        assertNull(start.distance)
        assertEquals(9_400.0, start.remaining!!.meters, 0.001)
        assertEquals(950.0, ManeuverParser.parse("200 m", "Turn right", null, "3 min · 950 m · 9:15 pm ETA")!!.remaining!!.meters, 0.001)
        assertNull(ManeuverParser.parse("200 m", "Turn right")!!.remaining)
    }

    @Test fun `a comma before three digits separates thousands`() {
        assertEquals(1_234_000.0, ManeuverParser.parseDistance("1,234 km")!!.meters, 0.001)
    }

    @Test fun `kilometres with decimal comma`() {
        assertEquals(1200.0, ManeuverParser.parseDistance("1,2 km")!!.meters, 0.001)
        assertEquals(1500.0, ManeuverParser.parseDistance("1.5 km")!!.meters, 0.001)
    }

    @Test fun `imperial units`() {
        assertEquals(500 * 0.3048, ManeuverParser.parseDistance("500 ft")!!.meters, 0.001)
        assertEquals(0.3 * 1609.344, ManeuverParser.parseDistance("0.3 mi")!!.meters, 0.001)
    }

    @Test fun `specific turns win over general ones`() {
        assertEquals(ManeuverType.SLIGHT_LEFT, ManeuverParser.parse("100 m", "Slight left onto NH 48")!!.type)
        assertEquals(ManeuverType.SHARP_RIGHT, ManeuverParser.parse("50 m", "Sharp right")!!.type)
        assertEquals(ManeuverType.KEEP_RIGHT, ManeuverParser.parse("1 km", "Keep right to stay on Outer Ring Road")!!.type)
        assertEquals(ManeuverType.U_TURN, ManeuverParser.parse("200 m", "Make a U-turn")!!.type)
    }

    @Test fun `roundabout`() {
        val a = ManeuverParser.parse("150 m", "At the roundabout, take the 2nd exit onto Hosur Road")!!
        assertEquals(ManeuverType.ROUNDABOUT, a.type)
        assertEquals("Hosur Road", a.road)
    }

    @Test fun `destination`() {
        assertEquals(ManeuverType.DESTINATION, ManeuverParser.parse("50 m", "Your destination is on the left")!!.type)
    }

    @Test fun `continue towards`() {
        val m = ManeuverParser.parse("2 km", "Continue towards Mysuru")!!
        assertEquals(ManeuverType.STRAIGHT, m.type)
        assertEquals("Mysuru", m.road)
    }

    @Test fun `distance only gives unknown type`() {
        val m = ManeuverParser.parse("400 m", "MG Road")!!
        assertEquals(ManeuverType.UNKNOWN, m.type)
        assertEquals(400.0, m.distance!!.meters, 0.001)
    }

    @Test fun `unrelated text gives null`() {
        assertNull(ManeuverParser.parse("Google Maps", "Navigation is running"))
        assertNull(ManeuverParser.parse(null, null))
    }

    @Test fun `numbers inside words are not distances`() {
        assertNull(ManeuverParser.parseDistance("NH48m"))
        assertNull(ManeuverParser.parseDistance("Sector 5"))
    }

    @Test fun `words inside other words don't count`() {
        // "ahead" contains "head", "emerge" contains "merge"; neither is a turn instruction.
        assertNull(ManeuverParser.parse("Traffic ahead"))
        assertNull(ManeuverParser.parse("Heavy traffic ahead, 5 min delay"))
        assertEquals(ManeuverType.UNKNOWN, ManeuverParser.parse("300 m", "Emerge Avenue")!!.type)
    }

    @Test fun `head and merge as real instructions`() {
        val head = ManeuverParser.parse("Head north on MG Road")!!
        assertEquals(ManeuverType.STRAIGHT, head.type)
        assertEquals("MG Road", head.road)
        assertEquals(ManeuverType.MERGE, ManeuverParser.parse("500 m", "Merge onto NH 48")!!.type)
        assertEquals(ManeuverType.DESTINATION, ManeuverParser.parse("Arriving at Lalbagh")!!.type)
    }

    @Test fun `road names containing eta keep their distance`() {
        val a = ManeuverParser.parse("In 200 m, turn left onto Suryapeta Road")!!
        assertEquals(200.0, a.distance!!.meters, 0.001)
        assertEquals("Suryapeta Road", a.road)
        val b = ManeuverParser.parse("In 300 m, turn right onto Geeta Colony Road")!!
        assertEquals(300.0, b.distance!!.meters, 0.001)
        assertEquals("Geeta Colony Road", b.road)
    }

    @Test fun `distance and turn on one line`() {
        for (sep in listOf(" · ", " - ", " – ")) {
            val m = ManeuverParser.parse("200 m${sep}Turn left onto MG Road", null, null, "12 min · 4.5 km · 10:42 ETA")!!
            assertEquals(sep, ManeuverType.TURN_LEFT, m.type)
            assertEquals(sep, 200.0, m.distance!!.meters, 0.001)
            assertEquals(sep, "MG Road", m.road)
        }
    }

    @Test fun `road stops at the first comma`() {
        assertEquals("MG Road", ManeuverParser.parse("Turn left onto MG Road, then turn right")!!.road)
        assertEquals("100 Feet Rd", ManeuverParser.parse("Turn right onto 100 Feet Rd, Indiranagar")!!.road)
    }

    @Test fun `any trip summary is not a step distance`() {
        for (summary in listOf("12 min · 4.5 km · 10:42 ETA", "1 hr 5 min · 62 km", "4.5 km · 10:42", "1 h 5 min (62 km)")) {
            assertNull(summary, ManeuverParser.parse("Turn right", summary)!!.distance)
        }
    }

    @Test fun `said only trusts Google's turn words at the start, never road names`() {
        for (nothing in listOf("Head Post Office Rd", "Rotary Club Rd", "NH 48", "towards MG Rd", "MG Road, turn left", "Emerge Avenue", "Bear Creek Rd", "Roundabout Rd", "", null)) {
            assertNull("$nothing", ManeuverParser.said(nothing))
        }
        val spoken = mapOf(
            "Stay on NH 48" to ManeuverType.STRAIGHT,
            "Head southeast" to ManeuverType.STRAIGHT,
            "Head north on MG Road" to ManeuverType.STRAIGHT,
            "Head N" to ManeuverType.STRAIGHT,
            "Continue towards Mysuru" to ManeuverType.STRAIGHT,
            "Go straight" to ManeuverType.STRAIGHT,
            "Turn left onto MG Road" to ManeuverType.TURN_LEFT,
            "Turn right" to ManeuverType.TURN_RIGHT,
            "Slight left onto NH 48" to ManeuverType.SLIGHT_LEFT,
            "Bear left" to ManeuverType.SLIGHT_LEFT,
            "Slight right" to ManeuverType.SLIGHT_RIGHT,
            "Bear right" to ManeuverType.SLIGHT_RIGHT,
            "Sharp left" to ManeuverType.SHARP_LEFT,
            "Turn sharp right" to ManeuverType.SHARP_RIGHT,
            "Keep left" to ManeuverType.KEEP_LEFT,
            "Stay left" to ManeuverType.KEEP_LEFT,
            "Keep right to stay on Outer Ring Road" to ManeuverType.KEEP_RIGHT,
            "Stay right" to ManeuverType.KEEP_RIGHT,
            "Make a U-turn" to ManeuverType.U_TURN,
            "At the roundabout, take the 2nd exit onto Hosur Road" to ManeuverType.ROUNDABOUT,
            "Enter the roundabout" to ManeuverType.ROUNDABOUT,
            "Exit the roundabout onto NH 48" to ManeuverType.ROUNDABOUT,
            "Merge onto NH 48" to ManeuverType.MERGE,
            "You have arrived" to ManeuverType.DESTINATION,
            "Your destination is on the left" to ManeuverType.DESTINATION,
            "Arrive at MG Road" to ManeuverType.DESTINATION,
        )
        for ((text, type) in spoken) {
            assertEquals(text, type, ManeuverParser.said(text))
        }
    }

    @Test fun `with a picture, road names give unknown and a trip summary suffices without distance`() {
        assertEquals(ManeuverType.UNKNOWN, ManeuverParser.parse("300 m", "Head Post Office Rd", null, "5 min · 2.0 km · 9:15 pm ETA", picture = true)!!.type)
        assertEquals(ManeuverType.UNKNOWN, ManeuverParser.parse("300 m", "Rotary Club Rd", null, "5 min · 2.0 km · 9:15 pm ETA", picture = true)!!.type)
        val noDist = ManeuverParser.parse("", "towards MG Rd", null, "21 min · 8.6 km · 9:15 pm ETA", picture = true)!!
        assertEquals(ManeuverType.UNKNOWN, noDist.type)
        assertNull(noDist.distance)
        assertEquals(8_600.0, noDist.remaining!!.meters, 0.001)
        assertEquals("towards MG Rd", noDist.instruction)
        assertNull(ManeuverParser.parse("Starting navigation…", null, null, null, picture = true))
        assertNull(ManeuverParser.parse("Rerouting…", null, null, null, picture = true))
    }

    @Test fun `arrives only near the end when nothing is left behind this step`() {
        assertTrue(ManeuverParser.parse("20 m", "Lalbagh", null, "0 min · 20 m · 3:12 pm ETA")!!.arrives)
        assertTrue(ManeuverParser.parse("200 m", "Lalbagh", null, "1 min · 200 m · 3:12 pm ETA")!!.arrives)
        assertFalse(ManeuverParser.parse("150 m", "Lalbagh", null, "1 min · 200 m · 3:12 pm ETA")!!.arrives)
        assertFalse(ManeuverParser.parse("5.3 km", "Lalbagh", null, "12 min · 5.3 km · 3:24 pm ETA")!!.arrives)
        assertFalse(ManeuverParser.parse("20 m", "Lalbagh")!!.arrives)

        val noDist = ManeuverParser.parse("", "Lalbagh", null, "0 min · 20 m · 3:12 pm ETA")!!
        assertNull(noDist.distance)
        assertEquals(20.0, noDist.remaining!!.meters, 0.001)
        assertEquals("Lalbagh", noDist.instruction)
        assertTrue(noDist.arrives)

        val atEdge = ManeuverParser.parse("Lalbagh", null, null, "0 min · 50 m · 3:12 pm ETA")!!
        assertNull(atEdge.distance)
        assertTrue(atEdge.arrives)

        assertNull(ManeuverParser.parse("", "Lalbagh", null, "1 min · 60 m · 3:12 pm ETA"))
        assertFalse(ManeuverParser.parse("", "Lalbagh", null, "1 min · 60 m · 3:12 pm ETA", picture = true)!!.arrives)
        assertNull(ManeuverParser.parse("Starting navigation…", null, null, null))
    }

    @Test fun `status updates near the destination are never mistaken for arriving`() {
        for (status in listOf("Rerouting…", "Rerouting...", "Searching for GPS…", "Starting navigation…")) {
            assertNull(status, ManeuverParser.parse(status, "", null, "0 min · 30 m · 3:12 pm ETA"))
            assertNull("$status (picture)", ManeuverParser.parse(status, "", null, "0 min · 30 m · 3:12 pm ETA", picture = true))
        }
    }
}
