package com.yezdiconnect.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.core.content.ContextCompat
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.github.takahirom.roborazzi.captureRoboImage
import com.yezdiconnect.app.R
import com.yezdiconnect.app.YezdiApp
import com.yezdiconnect.app.nav.ManeuverParser
import com.yezdiconnect.app.nav.NavigationState
import com.yezdiconnect.app.nav.pictureOf
import com.yezdiconnect.app.bike.CharacteristicStat
import com.yezdiconnect.app.bike.RecorderState
import com.yezdiconnect.app.rides.Ride
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * Renders each tab but Bike (see [BikeScreenTest]) at Galaxy M31 size (411 x 891 dp, 420 dpi) with sample data.
 * Pixels are only written with -Pscreenshots; otherwise this just checks the screens compose.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-port-420dpi")
class ScreensScreenshotTest {
    @get:Rule val compose = createComposeRule()

    private val app get() = ApplicationProvider.getApplicationContext<YezdiApp>()

    // A process-wide object: other tests must not find a navigation running.
    @After fun nobodyNavigates() = NavigationState.update(null)

    private fun shot(name: String) = compose.onRoot().captureRoboImage("build/screenshots/$name.png")

    @Test fun map() {
        NavigationState.update(ManeuverParser.parse("350 m", "Turn left onto MG Road"))
        compose.setContent { YezdiAppUi(app) }
        shot("1-map")
    }

    @Test @Config(qualifiers = "w891dp-h411dp-land-420dpi")
    fun mapSideways() {
        compose.setContent { YezdiAppUi(app) }
        shot("1d-map-sideways")
    }

    @Test fun mapKeyGuide() {
        compose.setContent {
            YezdiTheme {
                androidx.compose.material3.Surface(color = YezdiColors.Background, contentColor = YezdiColors.Text) {
                    MapKeyGuide(app.mapKey, {}, androidx.compose.ui.Modifier.verticalScroll(androidx.compose.foundation.rememberScrollState()))
                }
            }
        }
        compose.waitForIdle()
        shot("1b-map-key")
        compose.onNodeWithText("Open Google's console").performScrollTo()
        compose.waitForIdle()
        shot("1c-map-key")
    }

    @Test fun rides() {
        runBlocking {
            val dao = app.database.rides()
            val day = 86_400_000L
            val base = 1_794_000_000_000L
            dao.insert(Ride(startedAt = base, endedAt = base + 52 * 60_000, distanceMeters = 38_400.0, maxSpeedKmh = 92.0))
            dao.insert(Ride(startedAt = base - day, endedAt = base - day + 125 * 60_000, distanceMeters = 112_700.0, maxSpeedKmh = 108.0))
        }
        compose.setContent { YezdiAppUi(app) }
        compose.onNodeWithText("Rides").performClick()
        compose.waitForIdle()
        shot("2-rides")
    }

    @Test fun guide() {
        compose.setContent {
            YezdiTheme {
                androidx.compose.foundation.layout.Box(
                    androidx.compose.ui.Modifier.background(YezdiColors.Background),
                ) { ObdGuideContent(androidx.compose.ui.Modifier.verticalScroll(androidx.compose.foundation.rememberScrollState())) }
            }
        }
        compose.waitForIdle()
        compose.onRoot().captureRoboImage("build/screenshots/5-guide.png")
        compose.onNodeWithText("The app checks for fault codes by itself.", substring = true).performScrollTo()
        compose.onRoot().captureRoboImage("build/screenshots/5b-guide.png")
        compose.onNodeWithText("The app only reads data", substring = true).performScrollTo()
        compose.onRoot().captureRoboImage("build/screenshots/5c-guide.png")
    }

    @Test fun setup() {
        compose.setContent { YezdiAppUi(app) }
        compose.onNodeWithText("Setup").performClick()
        compose.waitForIdle()
        shot("4-setup")
        compose.onNodeWithText("Share diagnostics").performScrollTo()
        compose.waitForIdle()
        shot("4b-setup-help")
    }

    @Test fun recorder() {
        // Sample values only (not from a real bike), to show the layout.
        app.bikeRecorder.showSample(
            RecorderState.Recording("Sample bike", System.currentTimeMillis() - 83_000, File("sample.txt")),
            listOf(
                CharacteristicStat("8110", "READ|NOTIFY", notifications = 42, lastValue = "01 02 03 04", name = "Call"),
                CharacteristicStat("8210", "WRITE|NOTIFY"),
                CharacteristicStat("8410", "NOTIFY", notifications = 318, lastValue = "0A 0B 0C 0D 0E 0F", name = "Speed"),
                CharacteristicStat("8420", "READ", lastValue = "00 11 22", name = "Revs"),
                CharacteristicStat("8610", "READ|NOTIFY", problem = "pairing needed"),
            ),
            marker = "Revving · 1:12",
            waitingSince = null,
        )
        compose.setContent { YezdiAppUi(app) }
        compose.onNodeWithText("Bike").performClick()
        compose.onNodeWithText("Open recorder").performScrollTo().performClick()
        compose.waitForIdle()
        shot("6b-recorder")
        compose.onNodeWithText("8610").performScrollTo()
        compose.waitForIdle()
        shot("6c-recorder-data")
    }

    @Test fun turnPictures() {
        val first = ContextCompat.getDrawable(app, R.drawable.ic_fork_left)!!.mutate().apply {
            setTint(android.graphics.Color.WHITE)
        }
        val second = ContextCompat.getDrawable(app, R.drawable.ic_turn_slight_right)!!
        app.turnPictures.type(pictureOf(first), null)
        app.turnPictures.type(pictureOf(second), null)
        compose.setContent { YezdiAppUi(app) }
        compose.onNodeWithText("Show me").performScrollTo().performClick()
        compose.waitForIdle()
        compose.onAllNodes(isRoot()).onLast().captureRoboImage("build/screenshots/7b-turn-pictures.png")
    }
}
