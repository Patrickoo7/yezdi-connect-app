package com.yezdiconnect.app.diag

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.yezdiconnect.app.YezdiApp
import com.yezdiconnect.app.nav.ManeuverType
import com.yezdiconnect.app.rides.Seen
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [35])
class DiagReportTest {
    @Test fun `report has versions, permissions, OBD state and the log`() {
        val app = ApplicationProvider.getApplicationContext<YezdiApp>()
        app.diag.log("NAV", "Maps: title=\"350 m\" → TURN_LEFT")
        val report = DiagReport.build(app)
        listOf("Yezdi Connect diagnostics", "App:", "Phone:", "Notification access:", "Appear on top:", "OBD", "State:         not connected", "TURN_LEFT")
            .forEach { assertTrue("missing \"$it\" in:\n$report", report.contains(it)) }
    }

    @Test fun `report shows how regularly GPS reports, also during a ride`() {
        val app = ApplicationProvider.getApplicationContext<YezdiApp>()
        assertTrue(DiagReport.build(app).contains("GPS, last ride: no position yet"))
        runBlocking {
            app.rideRecorder.start(1_000)
            for ((second, kmh) in listOf(1 to null, 2 to 4.0, 9 to 5.0)) {
                app.rideRecorder.onLocation(second * 1_000L, 18.52, 73.85, kmh, 5f)
            }
        }
        val report = DiagReport.build(app)
        assertTrue(report, report.contains("GPS, last ride: 3 positions in 8 s, longest gap 7.0 s, 2 with speed"))
        assertTrue(report, report.contains("Power saving:   NO"))
    }

    @Test fun `the arrows found on the dash are in the head of the report`() {
        val app = ApplicationProvider.getApplicationContext<YezdiApp>()
        app.dash.arrows.save(mapOf(4 to ManeuverType.TURN_RIGHT))
        val report = DiagReport.build(app)
        assertTrue(report, report.contains("Dash arrows:    STRAIGHT 1, TURN_LEFT 5, TURN_RIGHT 4, SLIGHT_LEFT 13, SLIGHT_RIGHT 9,"))
    }

    @Test fun `the place never gets into the diagnostics`() {
        val app = ApplicationProvider.getApplicationContext<YezdiApp>()
        app.parkedBike.at(Seen(1_000_000L, 19.123456, 72.987654))
        runBlocking {
            app.rideRecorder.start(1_000_000L)
            app.rideRecorder.onLocation(1_010_000L, 18.654321, 73.112233, 30.0, 5f, bikeKmh = 30)
            app.rideRecorder.parked?.let(app.parkedBike::at)
            app.rideRecorder.stop(1_020_000L)
        }
        val report = DiagReport.build(app)
        // Four decimals of the latitudes: a log line written at second 19 can have "19.12" in its own time.
        for (secret in listOf("19.1234", "72.98", "18.6543", "73.11")) {
            assertFalse("parked place leaked \"$secret\" into:\n$report", report.contains(secret))
        }
    }

    @Test fun `turn pictures and their turns are listed in the diagnostics, one per line`() {
        val app = ApplicationProvider.getApplicationContext<YezdiApp>()
        val known = "A".repeat(192)
        val unknown = "B".repeat(192)
        val skipped = "C".repeat(192)
        app.turnPictures.type(known, ManeuverType.TURN_LEFT)
        app.turnPictures.type(unknown, null)
        app.turnPictures.teach(skipped, null)

        val report = DiagReport.build(app)
        val lines = report.lines()
        assertTrue(report, lines.any { it == "TURN_LEFT $known" })
        assertTrue(report, lines.any { it == "? $unknown" })
        assertTrue(report, lines.any { it == "- $skipped" })
    }
}
