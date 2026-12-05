package com.yezdiconnect.app.diag

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.yezdiconnect.app.YezdiApp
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
}
