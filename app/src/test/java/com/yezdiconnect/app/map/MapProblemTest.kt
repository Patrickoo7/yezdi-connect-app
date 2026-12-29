package com.yezdiconnect.app.map

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MapProblemTest {
    /** The way Google's script writes it, seen with a wrong key on 2026-12-29. */
    private fun google(code: String) = MapProblem.from(
        "Google Maps JavaScript API error: $code\nhttps://developers.google.com/maps/documentation/javascript/error-messages#x",
    )

    @Test fun `Google's error codes become a reason the rider can act on`() {
        assertEquals(MapProblem.WrongKey, google("InvalidKeyMapError"))
        assertEquals(MapProblem.NotEnabled, google("ApiNotActivatedMapError"))
        assertEquals(MapProblem.NotEnabled, google("ApiTargetBlockedMapError"))
        assertEquals(MapProblem.Restricted, google("RefererNotAllowedMapError"))
        assertEquals(MapProblem.NeedsCard, google("BillingNotEnabledMapError"))
        assertEquals(MapProblem.UsedUp, google("OverQuotaMapError"))
    }

    @Test fun `a code Google adds later still counts as a refused key`() =
        assertEquals(MapProblem.WrongKey, google("SomethingNewMapError"))

    @Test fun `the page's own lines count, warnings don't`() {
        assertEquals(MapProblem.Offline, MapProblem.from("Map: offline"))
        assertEquals(MapProblem.WrongKey, MapProblem.from("Map: key refused"))
        assertNull(MapProblem.from("Google Maps JavaScript API warning: InvalidKey https://developers.google.com/x"))
        assertNull(MapProblem.from("As of February 21st, 2024, google.maps.Marker is deprecated."))
        assertNull(MapProblem.from("Failed to load resource: net::ERR_FAILED"))
    }
}
