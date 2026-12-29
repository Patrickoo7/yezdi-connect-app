package com.yezdiconnect.app.diag

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.yezdiconnect.app.YezdiApp
import kotlinx.coroutines.runBlocking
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
        listOf("Yezdi Connect diagnostics", "App:", "Phone:", "Notification access:", "OBD", "State:         not connected", "TURN_LEFT")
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
}
