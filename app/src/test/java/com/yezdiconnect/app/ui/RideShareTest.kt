package com.yezdiconnect.app.ui

import android.content.Intent
import android.net.Uri
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import androidx.core.content.FileProvider
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.yezdiconnect.app.YezdiApp
import com.yezdiconnect.app.diag.DiagReport
import com.yezdiconnect.app.rides.Ride
import com.yezdiconnect.app.rides.RidePoint
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.w3c.dom.Element
import org.xml.sax.InputSource
import java.io.File
import java.io.StringReader
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertNull

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-port-420dpi")
class RideShareTest {
    @get:Rule val compose = createComposeRule()

    private val app get() = ApplicationProvider.getApplicationContext<YezdiApp>()
    private val gpxNs = "http://www.topografix.com/GPX/1/1"
    private val shareNote = "For other map apps. It shows your whole way, also where you started."

    // FileProvider caches paths per process; Robolectric gives each test a new cacheDir.
    @Before @After fun clearFileProviderCache() {
        val cache = FileProvider::class.java.getDeclaredField("sCache").apply { isAccessible = true }.get(null) as MutableMap<*, *>
        synchronized(cache) { cache.clear() }
    }

    private fun waitFor(text: String) =
        compose.waitUntil(10_000) { compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }

    private fun tap(text: String) {
        waitFor(text)
        compose.onNodeWithText(text).performClick()
    }

    private fun seedRide(): Pair<Ride, List<RidePoint>> {
        val started = ZonedDateTime.of(2026, 12, 30, 9, 15, 0, 0, ZoneId.systemDefault()).toInstant().toEpochMilli()
        val ride = Ride(startedAt = started, endedAt = started + 600_000L, distanceMeters = 5_000.0, maxSpeedKmh = 72.0)
        val points = runBlocking {
            val dao = app.database.rides()
            val id = dao.insert(ride)
            val list = listOf(
                RidePoint(rideId = id, time = started, lat = 18.5204, lng = 73.8567, speedKmh = 20.0, accuracyMeters = 5f),
                RidePoint(rideId = id, time = started + 300_000L, lat = 18.5250, lng = 73.8600, speedKmh = 55.0, accuracyMeters = 5f),
                RidePoint(rideId = id, time = started + 600_000L, lat = 18.530123, lng = 73.865456, speedKmh = 72.0, accuracyMeters = 5f),
            )
            list.forEach { dao.insertPoint(it) }
            list
        }
        return ride to points
    }

    @Suppress("DEPRECATION")
    @Test fun `Share as a file sends a GPX file`() {
        val (ride, points) = seedRide()
        val ridesDir = File(app.cacheDir, "rides").apply { mkdirs() }
        val stale = File(ridesDir, "yezdi-ride-20260101-0800.gpx").apply { writeText("old") }

        compose.setContent { YezdiAppUi(app) }
        tap("Rides")
        tap(formatDateTime(ride.startedAt))

        waitFor("Share as a file")
        assertTrue(
            "Ride it again stays hidden without a map key",
            compose.onAllNodesWithText("Ride it again").fetchSemanticsNodes().isEmpty(),
        )
        val shareBounds = compose.onNodeWithText("Share as a file").assertIsDisplayed().getUnclippedBoundsInRoot()
        val noteBounds = compose.onNodeWithText(shareNote).assertIsDisplayed().getUnclippedBoundsInRoot()
        assertTrue("note sits below the button", noteBounds.top >= shareBounds.bottom)

        compose.onNodeWithText("Share as a file").performClick()
        compose.waitUntil(10_000) { shadowOf(app).peekNextStartedActivity() != null }

        val chooser = shadowOf(app).nextStartedActivity
        assertEquals(Intent.ACTION_CHOOSER, chooser.action)
        val send = chooser.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)!!
        assertEquals(Intent.ACTION_SEND, send.action)
        assertEquals("application/gpx+xml", send.type)
        assertTrue(send.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION != 0)

        val uri = send.getParcelableExtra<Uri>(Intent.EXTRA_STREAM)!!
        assertEquals("${app.packageName}.files", uri.authority)
        assertEquals("yezdi-ride-20261230-0915.gpx", uri.lastPathSegment)

        assertFalse("older GPX file should be removed before writing", stale.exists())
        assertEquals(listOf("yezdi-ride-20261230-0915.gpx"), ridesDir.listFiles()?.map { it.name })

        val xml = File(ridesDir, "yezdi-ride-20261230-0915.gpx").readText()
        val doc = DocumentBuilderFactory.newInstance()
            .apply { isNamespaceAware = true }
            .newDocumentBuilder()
            .parse(InputSource(StringReader(xml)))
        val trkpts = doc.getElementsByTagNameNS(gpxNs, "trkpt")
        assertEquals(points.size, trkpts.length)
        for (i in points.indices) {
            val pt = trkpts.item(i) as Element
            assertEquals(Instant.ofEpochMilli(points[i].time).toString(), pt.getElementsByTagNameNS(gpxNs, "time").item(0).textContent)
        }

        val diag = DiagReport.build(app)
        // Four decimals of the latitudes: a log line written at second 18 can have "18.52" in its own time.
        for (secret in listOf("18.5204", "73.85", "18.5301", "73.86")) {
            assertFalse("ride coordinates leaked \"$secret\" into diagnostics", diag.contains(secret))
        }
    }

    @Test fun `Share as a file sits below Ride it again when a map key is set`() {
        app.mapKey.save("AIzaSyA0000000000000000000000000000000")
        val (ride, _) = seedRide()

        compose.setContent { YezdiAppUi(app) }
        tap("Rides")
        tap(formatDateTime(ride.startedAt))

        waitFor("Ride it again")
        val follow = compose.onNodeWithText("Ride it again").assertIsDisplayed().getUnclippedBoundsInRoot()
        val share = compose.onNodeWithText("Share as a file").assertIsDisplayed().getUnclippedBoundsInRoot()
        val note = compose.onNodeWithText(shareNote).assertIsDisplayed().getUnclippedBoundsInRoot()
        val delete = compose.onNodeWithText("Delete ride").assertIsDisplayed().getUnclippedBoundsInRoot()

        assertTrue("Share as a file sits below Ride it again", share.top >= follow.bottom)
        assertTrue("note sits below Share as a file", note.top >= share.bottom)
        assertTrue("Delete ride sits below the note", delete.top >= note.bottom)
    }

    @Test fun `all controls stay reachable with large letters`() {
        app.mapKey.save("AIzaSyA0000000000000000000000000000000")
        val (ride, _) = seedRide()

        compose.setContent {
            val base = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(base.density, fontScale = 1.5f)) {
                YezdiAppUi(app)
            }
        }
        tap("Rides")
        tap(formatDateTime(ride.startedAt))

        waitFor("Ride it again")
        compose.onNodeWithText("Ride it again").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Share as a file").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText(shareNote).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Delete ride").performScrollTo().assertIsDisplayed()
    }

    @Test @Config(qualifiers = "w891dp-h411dp-land-420dpi")
    fun `Share as a file works sideways too`() {
        val (ride, _) = seedRide()

        compose.setContent { YezdiAppUi(app) }
        tap("Rides")
        tap(formatDateTime(ride.startedAt))

        waitFor("Share as a file")
        compose.onNodeWithText("Share as a file").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText(shareNote).performScrollTo().assertIsDisplayed()
    }

    @Test fun `a phone without room gets a message instead of a crash`() {
        val (ride, _) = seedRide()
        File(app.cacheDir, "rides").writeText("a file where the folder should be, so nothing can be written there")
        compose.setContent { YezdiAppUi(app) }
        tap("Rides")
        tap(formatDateTime(ride.startedAt))
        tap("Share as a file")
        waitFor("The file couldn't be written. Is your phone's storage full?")
        assertNull(shadowOf(app).nextStartedActivity)
        compose.onNodeWithText("Share as a file").assertIsEnabled()
    }
}
