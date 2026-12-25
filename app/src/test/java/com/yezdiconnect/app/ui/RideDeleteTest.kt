package com.yezdiconnect.app.ui

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.yezdiconnect.app.YezdiApp
import com.yezdiconnect.app.rides.Ride
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-port-420dpi")
class RideDeleteTest {
    @get:Rule val compose = createComposeRule()

    private val app get() = ApplicationProvider.getApplicationContext<YezdiApp>()

    private fun rides() = runBlocking { app.database.rides().finishedRides().first() }

    private fun waitFor(text: String) =
        compose.waitUntil(10_000) { compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }

    private fun tap(text: String) {
        waitFor(text)
        compose.onNodeWithText(text).performClick()
    }

    @Test fun rideIsDeletedOnlyAfterConfirming() {
        val start = 1_794_000_000_000L
        val kept = Ride(startedAt = start - 86_400_000L, endedAt = start - 86_000_000L, distanceMeters = 2_000.0)
        val gone = Ride(startedAt = start, endedAt = start + 600_000L, distanceMeters = 5_000.0)
        runBlocking { listOf(kept, gone).forEach { app.database.rides().insert(it) } }
        compose.setContent { YezdiAppUi(app) }
        tap("Rides")
        tap(formatDateTime(gone.startedAt))

        tap("Delete ride")
        waitFor("Delete this ride?")
        tap("Cancel")
        compose.waitForIdle()
        assertEquals(2, rides().size)

        tap("Delete ride")
        tap("Delete")
        compose.waitUntil(10_000) { rides().size == 1 }
        assertEquals(kept.startedAt, rides().single().startedAt)
        waitFor(formatDateTime(kept.startedAt)) // back on the list
    }
}
