package com.yezdiconnect.app.ui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.github.takahirom.roborazzi.captureRoboImage
import com.yezdiconnect.app.BuildConfig
import com.yezdiconnect.app.YezdiApp
import com.yezdiconnect.app.web.Web
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-port-420dpi")
class UpdateCardTest {
    @get:Rule val compose = createComposeRule()

    private val app get() = ApplicationProvider.getApplicationContext<YezdiApp>()

    private fun look(tag: String) {
        app.web = Web { _, _, _ ->
            Web.Answer(200, """{"tag_name":"$tag","assets":[{"name":"yezdi-connect.apk","size":2000000,
                "browser_download_url":"https://github.com/Patrickoo7/yezdi-connect-app/releases/download/$tag/yezdi-connect.apk"}]}""")
        }
        compose.setContent { YezdiAppUi(app) }
        compose.onNodeWithText("Setup").performClick()
        compose.onNodeWithText("Version ${BuildConfig.VERSION_NAME}").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Look for a new version").performScrollTo().performClick()
    }

    private fun waitFor(text: String) = compose.waitUntil(10_000) { compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }

    @Test fun `Setup shows the version and offers a newer one`() {
        look("v99.0.0")
        waitFor("Version 99.0.0 is out.")
        compose.onNodeWithText("Update to 99.0.0").performScrollTo().assertIsDisplayed()
        compose.waitForIdle()
        compose.onNode(isRoot()).captureRoboImage("build/screenshots/4c-setup-update.png")
    }

    @Test fun `with a ride being recorded, the update waits`() {
        runBlocking { app.rideRecorder.start(1_000) }
        look("v99.0.0")
        waitFor("Version 99.0.0 is out.")
        compose.onNodeWithText("Update to 99.0.0").performScrollTo().performClick()
        waitFor("Stop your ride or recording first, because an update closes the app.")
    }

    @Test fun `the newest version is said to be the newest`() {
        look("v${BuildConfig.VERSION_NAME}")
        waitFor("You have the newest version.")
    }
}
