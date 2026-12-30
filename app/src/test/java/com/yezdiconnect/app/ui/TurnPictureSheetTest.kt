package com.yezdiconnect.app.ui

import android.Manifest
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.drawable.BitmapDrawable
import android.location.Location
import android.location.LocationManager
import android.os.SystemClock
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertHeightIsEqualTo
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertWidthIsEqualTo
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.yezdiconnect.app.YezdiApp
import com.yezdiconnect.app.nav.ManeuverParser
import com.yezdiconnect.app.nav.ManeuverType
import com.yezdiconnect.app.nav.NavigationState
import com.yezdiconnect.app.nav.pictureOf
import com.yezdiconnect.app.web.Web
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

private const val TEST_KEY = "AIzaSyA0000000000000000000000000000000"

/** Asking the rider which way unknown Google Maps turn pictures go. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-port-420dpi")
class TurnPictureSheetTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private val app get() = ApplicationProvider.getApplicationContext<YezdiApp>()

    @After fun nobodyNavigates() = NavigationState.update(null)

    private fun picture(draw: (Canvas, Paint) -> Unit): String {
        val bitmap = Bitmap.createBitmap(24, 24, Bitmap.Config.ARGB_8888)
        draw(Canvas(bitmap), Paint())
        return pictureOf(BitmapDrawable(app.resources, bitmap))
    }

    private fun rampLeft() = picture { canvas, paint ->
        paint.color = Color.WHITE
        canvas.drawRect(11f, 6f, 14f, 22f, paint)
        canvas.drawRect(4f, 6f, 14f, 9f, paint)
        paint.color = Color.BLACK
        canvas.drawRect(2f, 2f, 5f, 5f, paint)
    }

    private fun forkRight() = picture { canvas, paint ->
        paint.color = Color.GRAY
        canvas.drawRect(10f, 4f, 13f, 22f, paint)
        paint.color = Color.WHITE
        canvas.drawRect(12f, 8f, 20f, 11f, paint)
    }

    private fun uTurnIcon() = picture { canvas, paint ->
        paint.color = Color.WHITE
        canvas.drawRect(6f, 4f, 18f, 8f, paint)
        canvas.drawRect(6f, 4f, 9f, 20f, paint)
        canvas.drawRect(15f, 4f, 18f, 16f, paint)
    }

    private fun isThere(text: String) =
        compose.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty()

    private fun tap(text: String) {
        compose.onAllNodesWithText(text).onLast().performScrollTo().performClick()
        compose.waitForIdle()
    }

    private fun waitFor(text: String) =
        compose.waitUntil(10_000) { compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }

    @Test fun `the card is only there when there is something to ask`() {
        shadowOf(app).grantPermissions(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
        shadowOf(app.getSystemService(LocationManager::class.java)).setLastKnownLocation(
            LocationManager.GPS_PROVIDER,
            Location(LocationManager.GPS_PROVIDER).apply {
                latitude = 18.5204; longitude = 73.8567; accuracy = 5f; elapsedRealtimeNanos = SystemClock.elapsedRealtimeNanos()
            },
        )
        app.mapKey.save(TEST_KEY)
        app.web = Web { url, _, _ ->
            Web.Answer(200, javaClass.getResource("/google/${if ("places" in url) "places" else "routes"}-answer.json")!!.readText())
        }

        compose.setContent { YezdiAppUi(app) }
        compose.waitForIdle()

        // Nothing unknown yet: no card.
        assertTrue(!isThere("New turns from Google Maps"))
        assertTrue(!isThere("Show me"))

        // A picture learned from words does not trigger the card.
        app.turnPictures.type(forkRight(), ManeuverType.KEEP_RIGHT)
        compose.waitForIdle()
        assertTrue(!isThere("New turns from Google Maps"))

        // An unknown picture shows the card with title, body, and button.
        app.turnPictures.type(rampLeft(), null)
        compose.waitForIdle()
        compose.onNodeWithText("New turns from Google Maps").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText(
            "Google only showed them as a picture. Tell the app once which way they go, and your dash shows their arrows from then on.",
        ).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Show me").performScrollTo().assertIsDisplayed()

        // While choosing a route, the card stays out of the way.
        app.routePlanner.find("shaniwar wada")
        waitFor("Start")
        assertTrue(!isThere("New turns from Google Maps"))
        assertTrue(!isThere("Show me"))

        // Closing the route brings the card back.
        app.routePlanner.close()
        compose.waitForIdle()
        compose.onNodeWithText("New turns from Google Maps").performScrollTo().assertIsDisplayed()
    }

    @Test fun `one tap teaches the picture and shows the next one`() {
        val first = rampLeft()
        val second = forkRight()
        app.turnPictures.type(first, null)
        app.turnPictures.type(second, null)

        compose.setContent { YezdiAppUi(app) }
        compose.waitForIdle()

        tap("Show me")

        val pictureNode = compose.onNodeWithTag("turn_picture")
            .assertIsDisplayed()
            .assertWidthIsEqualTo(96.dp)
            .assertHeightIsEqualTo(96.dp)
        val firstRendered = pictureNode.captureToImage().asAndroidBitmap()
        compose.onNodeWithText("Which way does this arrow go?").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("1 of 2").performScrollTo().assertIsDisplayed()
        assertTrue("No arrow belongs only in the dash arrow test", !isThere("No arrow"))
        assertTrue("Something else belongs only in the dash arrow test", !isThere("Something else"))
        compose.onNodeWithText("I can't tell").performScrollTo().assertIsDisplayed()

        tap("Slightly left")

        assertEquals(ManeuverType.SLIGHT_LEFT, app.turnPictures.type(first, null))
        assertEquals(listOf(second), app.turnPictures.unknown.value)
        compose.onNodeWithText("Which way does this arrow go?").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("2 of 2").performScrollTo().assertIsDisplayed()
        val secondRendered = compose.onNodeWithTag("turn_picture").captureToImage().asAndroidBitmap()
        assertFalse("the second picture replaces the first", firstRendered.sameAs(secondRendered))
    }

    @Test fun `after the last one the sheet and the card are gone`() {
        val first = rampLeft()
        val second = forkRight()
        app.turnPictures.type(first, null)
        app.turnPictures.type(second, null)

        compose.setContent { YezdiAppUi(app) }
        compose.waitForIdle()

        tap("Show me")
        tap("Keep left at a fork")
        compose.onNodeWithText("2 of 2").performScrollTo().assertIsDisplayed()

        // "I can't tell" marks the picture skipped. After the last one the sheet waits for Done, so that this answer can be taken back too.
        tap("I can't tell")
        compose.onNodeWithText("That's all. Your dash shows these turns from now on.").performScrollTo().assertIsDisplayed()
        tap("Done")

        assertEquals(ManeuverType.KEEP_LEFT, app.turnPictures.type(first, null))
        assertNull(app.turnPictures.type(second, null))
        assertTrue(app.turnPictures.unknown.value.isEmpty())
        assertTrue("sheet should be closed", !isThere("Which way does this arrow go?"))
        assertTrue("card should be gone", !isThere("New turns from Google Maps"))
        assertTrue("button should be gone", !isThere("Show me"))

        // Also when the last picture is taught with a named turn (1 of 1).
        val third = uTurnIcon()
        app.turnPictures.type(third, null)
        compose.waitForIdle()
        tap("Show me")
        compose.onNodeWithText("1 of 1").performScrollTo().assertIsDisplayed()
        tap("U-turn")
        tap("Done")

        assertEquals(ManeuverType.U_TURN, app.turnPictures.type(third, null))
        assertTrue(app.turnPictures.unknown.value.isEmpty())
        assertTrue("sheet should be closed", !isThere("Which way does this arrow go?"))
        assertTrue("card should be gone", !isThere("New turns from Google Maps"))
    }

    @Test fun `not while Google Maps navigates`() {
        app.turnPictures.type(rampLeft(), null)
        NavigationState.update(ManeuverParser.parse("350 m", "Turn left onto MG Road"))

        compose.setContent { YezdiAppUi(app) }
        compose.waitForIdle()

        assertTrue(!isThere("New turns from Google Maps"))
        assertTrue(!isThere("Show me"))

        // When navigation stops, the card shows up.
        compose.runOnUiThread { NavigationState.update(null) }
        compose.waitForIdle()
        compose.onNodeWithText("New turns from Google Maps").performScrollTo().assertIsDisplayed()

        // Starting navigation while the sheet is open closes the sheet and keeps it closed after.
        tap("Show me")
        compose.onNodeWithText("Which way does this arrow go?").performScrollTo().assertIsDisplayed()
        compose.runOnUiThread { NavigationState.update(ManeuverParser.parse("200 m", "Turn right onto FC Road")) }
        compose.waitForIdle()
        assertTrue(!isThere("Which way does this arrow go?"))
        assertTrue(!isThere("New turns from Google Maps"))

        compose.runOnUiThread { NavigationState.update(null) }
        compose.waitForIdle()
        compose.onNodeWithText("New turns from Google Maps").performScrollTo().assertIsDisplayed()
        assertTrue(!isThere("Which way does this arrow go?"))
    }

    @Test fun `card and sheet fit at 411 dp with large letters`() {
        app.turnPictures.type(rampLeft(), null)
        app.turnPictures.type(forkRight(), null)

        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale = 2f)) {
                YezdiAppUi(app)
            }
        }
        compose.waitForIdle()

        compose.onNodeWithText("New turns from Google Maps").performScrollTo().assertIsDisplayed()
        tap("Show me")
        compose.onNodeWithTag("turn_picture").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Which way does this arrow go?").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("1 of 2").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Straight on").performScrollTo().assertIsDisplayed()
        tap("I can't tell")
        compose.onNodeWithText("2 of 2").performScrollTo().assertIsDisplayed()
    }

    @Test fun `a wrong tap can be taken back`() {
        val first = rampLeft()
        val second = forkRight()
        app.turnPictures.type(first, null)
        app.turnPictures.type(second, null)

        compose.setContent { YezdiAppUi(app) }
        compose.waitForIdle()
        tap("Show me")
        assertTrue("there is nothing to go back to yet", !isThere("Back"))

        tap("Right")
        assertEquals(ManeuverType.TURN_RIGHT, app.turnPictures.type(first, null))
        tap("Back")
        compose.onNodeWithText("1 of 2").performScrollTo().assertIsDisplayed()
        tap("Left")
        assertEquals(ManeuverType.TURN_LEFT, app.turnPictures.type(first, null))

        // The last answer too.
        tap("Left")
        tap("Back")
        compose.onNodeWithText("2 of 2").performScrollTo().assertIsDisplayed()
        tap("Keep right at a fork")
        tap("Done")
        assertEquals(ManeuverType.KEEP_RIGHT, app.turnPictures.type(second, null))
        assertTrue("sheet should be closed", !isThere("That's all."))
    }
}
