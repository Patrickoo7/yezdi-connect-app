package com.yezdiconnect.app.ui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.yezdiconnect.app.YezdiApp
import com.yezdiconnect.app.rides.Ride
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-port-420dpi")
class TabNavigationTest {
    @get:Rule val compose = createComposeRule()

    private val app get() = ApplicationProvider.getApplicationContext<YezdiApp>()

    private fun tab(name: String) = compose.onNode(hasText(name) and isSelectable())

    @Test fun `bike tab stays selected in the recorder and leads back`() {
        compose.setContent { YezdiAppUi(app) }
        tab("Bike").performClick()
        compose.onNodeWithText("Open recorder").performScrollTo().performClick()
        compose.onNodeWithText("Find bike").performScrollTo().assertIsDisplayed()
        tab("Bike").assertIsSelected()
        tab("Bike").performClick()
        compose.onNodeWithText("Open recorder").assertExists()
    }

    @Test fun `rides tab stays selected in a ride and leads back`() {
        runBlocking {
            app.database.rides().insert(Ride(startedAt = 1_794_000_000_000L, endedAt = 1_794_000_600_000L, distanceMeters = 5_000.0, maxSpeedKmh = 60.0))
        }
        compose.setContent { YezdiAppUi(app) }
        tab("Rides").performClick()
        compose.waitUntil(5_000) { compose.onAllNodes(hasText("avg ", substring = true)).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("avg ", substring = true).performClick()
        compose.waitUntil(5_000) { compose.onAllNodes(hasText("Average speed", ignoreCase = true)).fetchSemanticsNodes().isNotEmpty() }
        tab("Rides").assertIsSelected()
        tab("Rides").performClick()
        compose.waitUntil(5_000) { compose.onAllNodes(hasText("avg ", substring = true)).fetchSemanticsNodes().isNotEmpty() }
    }
}
