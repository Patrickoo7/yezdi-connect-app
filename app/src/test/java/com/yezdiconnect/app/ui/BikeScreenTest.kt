package com.yezdiconnect.app.ui

import java.io.File
import com.yezdiconnect.app.bike.RecorderState
import com.yezdiconnect.app.R
import android.bluetooth.BluetoothManager
import android.Manifest
import android.bluetooth.BluetoothAdapter
import android.content.res.Configuration
import android.os.Looper
import android.graphics.Bitmap
import android.view.View
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.arch.core.executor.ArchTaskExecutor
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTouchHeightIsEqualTo
import androidx.compose.ui.test.assertTouchWidthIsEqualTo
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isHeading
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.core.app.ActivityOptionsCompat
import androidx.core.graphics.ColorUtils
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.github.takahirom.roborazzi.captureRoboImage
import com.yezdiconnect.app.YezdiApp
import com.yezdiconnect.app.dash.BikeLive
import com.yezdiconnect.app.protocol.BikeUuids
import com.yezdiconnect.app.diag.DiagLog
import com.yezdiconnect.app.obd.BikeCheck
import com.yezdiconnect.app.obd.Dtc
import com.yezdiconnect.app.obd.FaultCodes
import com.yezdiconnect.app.obd.FuelRate
import com.yezdiconnect.app.obd.ObdInfo
import com.yezdiconnect.app.obd.ObdLive
import com.yezdiconnect.app.obd.ObdManager
import com.yezdiconnect.app.obd.ObdPid
import com.yezdiconnect.app.obd.ObdState
import com.yezdiconnect.app.obd.SimBike
import com.yezdiconnect.app.rides.FillUp
import com.yezdiconnect.app.rides.Ride
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import java.time.Duration
import java.util.UUID
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

private const val SIDEWAYS = "w891dp-h411dp-land-420dpi"

/** Tall enough to show everything on the tab at once. */
private const val WHOLE_PAGE = "w411dp-h2400dp-port-420dpi"

/** Six frames: the test clock rounds up to whole ones. */
private const val STEP_MS = 96L

/** The Bike tab at Galaxy M31 size: what it says, and pictures of every state with -Pscreenshots. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-port-420dpi")
class BikeScreenTest {
    @get:Rule val compose = createComposeRule()

    private val app get() = ApplicationProvider.getApplicationContext<YezdiApp>()

    // --- the riding panel by itself ---

    private val fourReadings = listOf(
        Reading("Engine", "121", "°C"), Reading("Battery", "13.8", "V"),
        Reading("This trip (est.)", "33", "km/l"), Reading("Distance", "112.4", "km"),
    )
    private val longestWarning = RidingWarning("Engine too hot. Stop and let it cool.", stop = true)

    /** In a scrolling column that tells it the visible height, as on the Bike tab. */
    @Composable
    private fun Panel(
        speed: Double?, rpm: Double? = 4_180.0, fromGps: Boolean = false, warning: RidingWarning? = null,
        sideways: Boolean = false, visible: Dp = if (sideways) 300.dp else 640.dp, hasRevs: Boolean = rpm != null,
    ) = YezdiTheme {
        Column(Modifier.background(YezdiColors.Background).verticalScroll(rememberScrollState())) {
            RidingPanel(speed, rpm, hasRevs, fromGps, warning, fourReadings, sideways, Modifier.fillMaxWidth().heightIn(min = visible).testTag("panel"))
        }
    }

    private fun speed(spoken: String) = compose.onNodeWithContentDescription(spoken)

    private fun SemanticsNodeInteraction.textLayout(): TextLayoutResult {
        val out = mutableListOf<TextLayoutResult>()
        fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action!!(out)
        return out.single()
    }

    /** Where the last digit ends, in pixels from the left of the screen. */
    private fun SemanticsNodeInteraction.lastDigitEnd(): Float {
        val layout = textLayout()
        return fetchSemanticsNode().positionInRoot.x + layout.getBoundingBox(layout.layoutInput.text.lastIndex).right
    }

    @Test fun `strip and speed are spoken in words`() {
        compose.setContent { Panel(speed = 62.0, rpm = 4_180.0) }
        compose.onNodeWithContentDescription("4,200 rpm").assertIsDisplayed()
        speed("62 kilometres per hour").assertIsDisplayed()
    }

    @Test fun `no strip without revs`() {
        compose.setContent { Panel(speed = 62.0, rpm = null) }
        speed("62 kilometres per hour").assertIsDisplayed()
        compose.onAllNodes(hasContentDescription("rpm", substring = true)).assertCountEquals(0)
    }

    @Test fun `needle follows the revs and stops at the end of the scale`() {
        var rpm by mutableStateOf(0.0)
        compose.setContent { Panel(speed = 0.0, rpm = rpm) }
        val at = listOf(0.0, 4_500.0, 9_000.0, 12_000.0).map {
            rpm = it
            compose.waitForIdle()
            needleCentre()
        }
        assertEquals("half way", (at[0] + at[2]) / 2, at[1], 2f)
        assertEquals("above 9,000", at[2], at[3], 0f)
        assertTrue("moved right: $at", at[0] < at[1] && at[1] < at[2])
    }

    @Test fun `the needle jumps to a new value, without 15 frames in between`() {
        var rpm by mutableStateOf(2_000.0)
        compose.setContent { Panel(speed = 40.0, rpm = rpm) }
        compose.mainClock.autoAdvance = false
        val before = needleCentre()
        rpm = 6_000.0
        compose.waitForIdle()
        repeat(2) { compose.mainClock.advanceTimeByFrame() }
        compose.waitForIdle()
        val soon = needleCentre()
        assertTrue(soon > before)
        compose.mainClock.advanceTimeBy(500)
        compose.waitForIdle()
        assertEquals(needleCentre(), soon, 0f)
    }

    @Test fun `revs in the red zone fill red`() {
        var rpm by mutableStateOf(7_900.0)
        compose.setContent { Panel(speed = 0.0, rpm = rpm) }
        assertEquals(YezdiColors.Text, fillBehindNeedle())
        rpm = 8_600.0
        compose.waitForIdle()
        assertEquals(YezdiColors.Stop, fillBehindNeedle())
    }

    @Test fun `the strip stays without needle and fill while the revs are unknown`() {
        var rpm by mutableStateOf<Double?>(4_500.0)
        compose.setContent { Panel(speed = 62.0, rpm = rpm, hasRevs = true) }
        fun pixels(heightDp: Int): List<Color> {
            val panel = compose.onNodeWithTag("panel").captureToImage().asAndroidBitmap()
            return (0 until heightDp * panel.width / 411).flatMap { y -> (0 until panel.width).map { x -> Color(panel.getPixel(x, y)) } }
        }
        val needle = needleCentre()
        val numerals = pixels(27)

        rpm = null
        compose.waitForIdle()
        assertEquals("the numerals stay", numerals, pixels(27))
        val strip = pixels(80)
        assertFalse("needle", YezdiColors.Accent in strip)
        val barLeftEnd = strip[50 * 1078 / 411 * 1078]
        assertEquals("fill", YezdiColors.Outline, barLeftEnd)
        compose.onAllNodes(hasContentDescription("rpm", substring = true)).assertCountEquals(0)

        val back = compose.mainClock.currentTime
        rpm = 4_500.0
        compose.waitForIdle()
        assertTrue("back at once, without sweeping up for 250 ms", compose.mainClock.currentTime - back < 200)
        assertEquals("in its place", needle, needleCentre(), 0f)
    }

    private fun strip() = compose.onNode(hasContentDescription("rpm", substring = true)).captureToImage().asAndroidBitmap()

    /** Middle of the orange pixels in the strip. */
    private fun needleCentre(strip: Bitmap = strip()): Float {
        val orange = YezdiColors.Accent.toArgb()
        val columns = (0 until strip.width).filter { x -> (0 until strip.height).any { y -> strip.getPixel(x, y) == orange } }
        assertTrue("no needle", columns.isNotEmpty())
        return (columns.first() + columns.last()) / 2f
    }

    /** The bar's colour just left of the needle. */
    private fun fillBehindNeedle(): Color {
        val strip = strip()
        val density = strip.width / 411f
        return Color(strip.getPixel((needleCentre(strip) - 8 * density).toInt(), (50 * density).toInt()))
    }

    @Test fun `last digit stays in place from 7 to 118`() {
        var kmh by mutableStateOf(7.0)
        compose.setContent { Panel(speed = kmh) }
        val ends = listOf(7, 62, 118).map {
            kmh = it.toDouble()
            compose.waitForIdle()
            speed("$it kilometres per hour").lastDigitEnd()
        }
        // Android starts a line on a whole pixel, so allow one.
        assertEquals(ends[0], ends[1], 1f)
        assertEquals(ends[0], ends[2], 1f)
    }

    @Test fun `says when the speed is from GPS or still unknown`() {
        var kmh by mutableStateOf<Double?>(58.0)
        var gps by mutableStateOf(true)
        compose.setContent { Panel(speed = kmh, fromGps = gps) }
        compose.onNodeWithText("from GPS").assertIsDisplayed()

        kmh = null
        compose.onNodeWithText("–").assertIsDisplayed()
        compose.onNodeWithText("Waiting for GPS").assertIsDisplayed()

        gps = false
        compose.onNodeWithText("–").assertIsDisplayed()
        compose.onNodeWithText("GPS", substring = true).assertDoesNotExist()
    }

    // The M31 with its three buttons at the bottom leaves less than the 690 dp of a phone with gestures.
    @Test fun `everything fits upright without scrolling`() = assertFits(sideways = false, visible = 640.dp)

    @Test
    @Config(qualifiers = SIDEWAYS)
    fun `everything fits sideways without scrolling`() = assertFits(sideways = true, visible = 300.dp)

    @Test
    @Config(qualifiers = SIDEWAYS)
    fun `speed is still shown in a very low window`() {
        compose.setContent { Panel(speed = 118.0, sideways = true, visible = 90.dp) }
        assertFalse(speed("118 kilometres per hour").assertIsDisplayed().textLayout().hasVisualOverflow)
        assertClearOfStrip("4,200 rpm")
    }

    @Test fun `speed stays clear of the strip in a low window`() {
        compose.setContent { Panel(speed = 118.0, visible = 300.dp) }
        assertClearOfStrip("4,200 rpm")
    }

    /** The words at the bottom of the strip hang a little over its edge. */
    private fun assertClearOfStrip(revs: String) {
        val gap = speed("118 kilometres per hour").getBoundsInRoot().top - compose.onNodeWithContentDescription(revs).getBoundsInRoot().bottom
        assertTrue("only $gap between the strip and the speed", gap >= 8.dp)
    }

    @Test
    @Config(qualifiers = SIDEWAYS)
    fun `a warning stays in sight when the readings don't fit`() {
        compose.setContent { Panel(speed = 118.0, warning = longestWarning, sideways = true, visible = 250.dp) }
        val warning = compose.onNodeWithText(longestWarning.text).getBoundsInRoot()
        assertTrue("ends at ${warning.bottom}", warning.bottom <= 250.dp)
    }

    @Test fun `the speed stays in place when a warning comes or goes, upright`() = assertSpeedStays(sideways = false)

    @Test
    @Config(qualifiers = SIDEWAYS)
    fun `the speed stays in place when a warning comes or goes, sideways`() = assertSpeedStays(sideways = true)

    private fun assertSpeedStays(sideways: Boolean) {
        var warning by mutableStateOf<RidingWarning?>(null)
        compose.setContent { Panel(speed = 118.0, warning = warning, sideways = sideways) }
        val places = listOf(null, RidingWarning("Battery is low", stop = false), longestWarning).map {
            warning = it
            compose.waitForIdle()
            speed("118 kilometres per hour").getBoundsInRoot()
        }
        assertEquals("a short warning", places[0], places[1])
        assertEquals("the longest warning", places[0], places[2])
    }

    @Test fun `text on both warning colours is readable, also outside`() {
        var warning by mutableStateOf(longestWarning)
        compose.setContent { Panel(speed = 48.0, warning = warning) }
        for (stop in listOf(true, false)) {
            warning = longestWarning.copy(stop = stop)
            assertReadable(longestWarning.text)
            // A cloudy day: 10,000 lux on a screen of 420 nits that reflects 4.5 %.
            assertReadable(longestWarning.text, reflected = 0.34, atLeast = 2.5)
        }
    }

    private fun assertFits(sideways: Boolean, visible: Dp) {
        compose.setContent { Panel(speed = 118.0, fromGps = true, warning = longestWarning, sideways = sideways, visible = visible) }
        val rows = fourReadings.map { compose.onNodeWithText(it.label).assertIsDisplayed().getBoundsInRoot() }
        val digits = speed("118 kilometres per hour").getBoundsInRoot()
        val warning = compose.onNodeWithText(longestWarning.text).assertIsDisplayed().getBoundsInRoot()
        assertTrue("warning under the speed", warning.top >= digits.bottom)
        if (sideways) assertTrue("readings beside the speed", rows.all { it.left >= digits.right })
        else assertTrue("readings under the warning", rows.all { it.top >= warning.bottom })
        val height = compose.onNodeWithTag("panel").getBoundsInRoot().height
        assertTrue("$height is more than $visible", height <= visible + 1.dp)
    }

    // --- the whole Bike tab ---

    private val adapter = ObdState.Connected(
        "OBDLink CX", ObdInfo("ELM327 v1.4b", "CAN 11-bit 500 kbit/s", setOf(0x04, 0x05, 0x0B, 0x0C, 0x0D, 0x0F, 0x11)), "MD2ABCDEFG1234567",
    )
    private val checkedAt = 1_794_000_000_000L
    private val noCodes = FaultCodes.Read(emptyList(), checkedAt)

    private fun live(rpm: Double, speed: Double, celsius: Double, volts: Double, stale: Boolean = false) = ObdLive(
        values = mapOf(
            ObdPid.RPM to rpm, ObdPid.SPEED to speed, ObdPid.COOLANT_TEMP to celsius,
            ObdPid.THROTTLE to 22.0, ObdPid.ENGINE_LOAD to 38.0, ObdPid.INTAKE_AIR_TEMP to 31.0,
        ),
        batteryVolts = volts, fuelRate = FuelRate(litresPerHour = 1.9, kmPerLitre = 32.6), tripKm = 18.4, tripLitres = 0.55, stale = stale,
    )

    private val cruising = live(rpm = 4_180.0, speed = 62.0, celsius = 86.0, volts = 13.8)
    private val engineOff = live(rpm = 0.0, speed = 0.0, celsius = 72.0, volts = 12.6)

    /** Records a real ride: 12.4 km in 42 minutes, 86 km/h at most, now at [kmh]. */
    private fun recordRide(kmh: Double?) = runBlocking {
        val start = System.currentTimeMillis() - 42 * 60_000L
        app.rideRecorder.start(start)
        app.rideRecorder.onLocation(start, 18.52, 73.85, 86.0, 5f)
        app.rideRecorder.onLocation(start + 42 * 60_000L, 18.52 + 0.11152, 73.85, kmh, 5f)
    }

    private fun fillUps(vararg odometerKm: Double) = runBlocking {
        odometerKm.forEachIndexed { i, km ->
            app.database.rides().insertFillUp(FillUp(time = checkedAt + i * 500_000_000L, odometerKm = km, litres = 9.1 + i * 0.2, fullTank = true))
        }
    }

    private fun tab(name: String) = compose.onNode(hasText(name) and isSelectable())

    /** On a phone whose status bar, buttons and camera take the given room, in pixels. */
    private fun openBike(fontScale: Float = 1f, statusBar: Insets = Insets.NONE, buttons: Insets = Insets.NONE, camera: Insets = Insets.NONE) {
        lateinit var view: View
        compose.setContent {
            view = LocalView.current
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale)) { YezdiAppUi(app) }
        }
        val insets = WindowInsetsCompat.Builder()
            .setInsets(WindowInsetsCompat.Type.statusBars(), statusBar)
            .setInsets(WindowInsetsCompat.Type.navigationBars(), buttons)
            .setInsets(WindowInsetsCompat.Type.displayCutout(), camera)
            .build()
        compose.runOnUiThread { ViewCompat.dispatchApplyWindowInsets(view, insets) }
        tapBikeTab()
    }

    /** With the M31's status bar and three buttons, and sideways also its camera. */
    private fun openBikeOnPhone(fontScale: Float = 1f) {
        if (app.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE)
            openBike(fontScale, Insets.of(0, 63, 0, 0), Insets.of(0, 0, 126, 0), camera = Insets.of(80, 0, 0, 0))
        else openBike(fontScale, Insets.of(0, 87, 0, 0), Insets.of(0, 0, 0, 126))
    }

    /** Also waits for the database: once the fuel section has its content, the page stands still. */
    private fun tapBikeTab() {
        tab("Bike").performClick()
        compose.waitUntil(10_000) { isThere("Average") || isThere("For exact economy") }
    }

    private fun isThere(text: String) = compose.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty()

    private fun waitFor(text: String) = compose.waitUntil(10_000) { isThere(text) }

    private fun shows(vararg texts: String) = texts.forEach { compose.onAllNodesWithText(it).onFirst().assertExists("\"$it\" is missing") }

    private fun shot(name: String) = compose.onRoot().captureRoboImage("build/screenshots/$name.png")

    @Test fun `riding upright`() {
        recordRide(kmh = 61.0)
        app.obd.showSample(adapter, cruising, noCodes)
        openBike()
        speed("62 kilometres per hour").assertIsDisplayed()
        compose.onNodeWithContentDescription("4,200 rpm").assertIsDisplayed()
        shows("Engine", "86", "Battery", "13.8", "This trip (est.)", "33")
        compose.onNodeWithText("12.4").assertIsDisplayed()
        compose.onNodeWithText("GPS", substring = true).assertDoesNotExist()
        val rows = listOf("Engine", "Battery", "This trip (est.)", "Distance").map { compose.onNodeWithText(it).getBoundsInRoot().top }
        assertEquals("order", rows.sorted(), rows)
        shot("3a-riding")
    }

    @Test
    @Config(qualifiers = SIDEWAYS)
    fun `riding sideways`() {
        recordRide(kmh = 61.0)
        app.obd.showSample(adapter, cruising, noCodes)
        openBike()
        speed("62 kilometres per hour").assertIsDisplayed()
        listOf("Engine", "Battery", "This trip (est.)", "Distance").forEach { compose.onNodeWithText(it).assertIsDisplayed() }
        shot("3b-riding-sideways")
    }

    @Test fun `riding with only the phone's GPS`() {
        recordRide(kmh = 58.0)
        openBike()
        speed("58 kilometres per hour").assertIsDisplayed()
        compose.onNodeWithText("from GPS").assertIsDisplayed()
        listOf("Distance", "12.4", "Time", "42", "Top speed", "86").forEach { compose.onNodeWithText(it).assertIsDisplayed() }
        compose.onAllNodes(hasContentDescription("rpm", substring = true)).assertCountEquals(0)
        shot("3c-riding-gps")
    }

    @Test fun `the screen stays on while riding, also without an adapter`() {
        lateinit var view: View
        compose.setContent {
            view = LocalView.current
            YezdiAppUi(app)
        }
        tapBikeTab()
        assertFalse("parked", view.keepScreenOn)
        app.obd.showSample(adapter, engineOff, noCodes)
        compose.waitForIdle()
        assertTrue("connected", view.keepScreenOn)
        app.obd.disconnect()
        recordRide(kmh = 58.0)
        compose.waitForIdle()
        assertTrue("riding", view.keepScreenOn)
    }

    private fun openApp(): View {
        lateinit var view: View
        compose.setContent {
            view = LocalView.current
            YezdiAppUi(app)
        }
        return view
    }

    private fun openRecorder() {
        compose.onNodeWithText("Open recorder").performScrollTo().performClick()
        compose.waitForIdle()
    }

    @Test fun `the screen stays on after a look into the recorder`() {
        app.obd.showSample(adapter, live(rpm = 4_180.0, speed = 62.0, celsius = 86.0, volts = 13.8), noCodes)
        val view = openApp()
        tapBikeTab()
        openRecorder()
        tapBikeTab()
        assertTrue(view.keepScreenOn)
        app.obd.disconnect()
        compose.waitForIdle()
        assertFalse("parked, not connected", view.keepScreenOn)
    }

    @Test fun `the screen stays on when the recorder is opened again while recording`() {
        val view = openApp()
        tapBikeTab()
        openRecorder()
        app.bikeRecorder.showSample(RecorderState.Recording("Bike", System.currentTimeMillis(), File("x.txt")), emptyList(), null)
        compose.waitForIdle()
        tapBikeTab()
        openRecorder()
        assertTrue(view.keepScreenOn)
        app.bikeRecorder.showSample(RecorderState.Idle, emptyList(), null)
        compose.waitForIdle()
        assertFalse(view.keepScreenOn)
    }

    @Test fun `the screen stays on during a ride after a look into the recorder`() {
        recordRide(kmh = 58.0)
        val view = openApp()
        tapBikeTab()
        openRecorder()
        tapBikeTab()
        assertTrue(view.keepScreenOn)
        runBlocking { app.rideRecorder.stop(System.currentTimeMillis()) }
        compose.waitForIdle()
        assertFalse(view.keepScreenOn)
    }

    @Test fun `the pairing notice names no button that isn't there`() =
        assertFalse("Record again" in app.getString(R.string.rec_needs_pairing))

    @Test fun `too hot while riding`() = tooHot("3d-riding-too-hot")

    @Test
    @Config(qualifiers = SIDEWAYS)
    fun `too hot while riding sideways`() = tooHot("3d2-riding-too-hot-sideways")

    private fun tooHot(shot: String) {
        recordRide(kmh = 47.0)
        app.obd.showSample(adapter, live(rpm = 5_200.0, speed = 48.0, celsius = 121.0, volts = 13.9), noCodes)
        openBike()
        compose.onNodeWithText("Engine too hot. Stop and let it cool.").assertIsDisplayed()
        speed("48 kilometres per hour").assertIsDisplayed()
        compose.onNodeWithText("Distance").assertIsDisplayed()
        shot(shot)
    }

    @Test fun `adapter drops during a recorded ride`() {
        recordRide(kmh = 58.0)
        app.obd.showSample(ObdState.Failed("OBDLink CX", "The adapter stopped answering."), null, FaultCodes.NotRead)
        openBike()
        speed("58 kilometres per hour").assertIsDisplayed()
        compose.onNodeWithText("from GPS").assertIsDisplayed()
        compose.onAllNodesWithText("Adapter not connected").assertCountEquals(1)
        compose.onNodeWithText("Adapter not connected").assertIsDisplayed()
    }

    @Test fun `old readings are not shown as current while riding, but keep their rows`() {
        recordRide(kmh = 58.0)
        app.obd.showSample(adapter, cruising.copy(stale = true, batteryVolts = 12.6), noCodes)
        openBike()
        speed("58 kilometres per hour").assertIsDisplayed()
        compose.onNodeWithText("12.6").assertIsDisplayed()
        compose.onNodeWithText("86").assertDoesNotExist()
        compose.onNodeWithText("Engine").assertIsDisplayed().assert(hasText("–"))
        compose.onAllNodes(hasContentDescription("rpm", substring = true)).assertCountEquals(0)
        compose.onAllNodesWithText("No answer from the bike").onFirst().assertIsDisplayed()
        shot("3a2-riding-no-answer")

        // An adapter without a meter of its own: the voltage comes from the bike, and gets old with it.
        val fromBike = cruising.copy(values = cruising.values + (ObdPid.MODULE_VOLTAGE to 13.9), batteryVolts = 0.0)
        app.obd.showSample(adapter, fromBike, noCodes)
        compose.onNodeWithText("Battery").assert(hasText("13.9"))
        app.obd.showSample(adapter, fromBike.copy(stale = true), noCodes)
        compose.onNodeWithText("Battery").assert(hasText("–"))
    }

    @Test fun `starting to ride brings the riding view into sight`() {
        app.obd.showSample(adapter, engineOff, noCodes)
        openBike()
        compose.onNodeWithText("Open recorder").performScrollTo()
        app.obd.showSample(adapter, cruising, noCodes)
        compose.waitForIdle()
        speed("62 kilometres per hour").assertIsDisplayed()
        val strip = compose.onNodeWithContentDescription("4,200 rpm").getUnclippedBoundsInRoot()
        assertTrue("strip scrolled out of sight: $strip", strip.top > 0.dp)
        // The check-up is further down, without a second battery and engine reading.
        compose.onNodeWithText("Looks fine").performScrollTo().assertIsDisplayed()
        compose.onAllNodesWithText("Battery").assertCountEquals(1)
        compose.onAllNodesWithText("Engine").assertCountEquals(1)
    }

    @Test fun `largest font leaves everything whole and on screen, upright`() = assertAllWhole("3i-largest-font")

    @Test
    @Config(qualifiers = SIDEWAYS)
    fun `largest font leaves everything whole and on screen, sideways`() = assertAllWhole("3i2-largest-font-sideways")

    /** With the most to show: three digits, the longest warning and four readings. */
    private fun assertAllWhole(shot: String) {
        recordRide(kmh = 117.0)
        app.obd.showSample(adapter, live(rpm = 7_300.0, speed = 118.0, celsius = 121.0, volts = 13.9), noCodes)
        openBikeOnPhone(fontScale = 2f)
        shot(shot)
        fun place(node: SemanticsNodeInteraction) = node.assertIsDisplayed().getUnclippedBoundsInRoot()
        val digits = speed("118 kilometres per hour")
        val warning = compose.onNodeWithText(longestWarning.text)
        assertFalse("118 is cut off", digits.textLayout().hasVisualOverflow)
        assertFalse("the warning is cut off", warning.textLayout().hasVisualOverflow)
        assertClearOfStrip("7,300 rpm")
        assertTrue("the warning touches the speed", place(warning).top >= place(digits).bottom)
        val bottomBar = place(tab("Bike")).top
        assertTrue("the warning leaves the screen", place(warning).bottom <= bottomBar)
        for (reading in fourReadings) {
            val row = place(compose.onNodeWithText(reading.label))
            assertTrue("${reading.label} ends at ${row.bottom}, behind the bar at $bottomBar", row.bottom <= bottomBar)
        }
    }

    // --- second by second: what a real manager reports about a simulated bike, replayed on the screen ---

    private class Moment(val state: ObdState, val live: ObdLive?, val codes: FaultCodes)

    /** Every [STEP_MS]: what the manager reports while [script] happens to the bike, which has been connected for [connectedMs]. */
    private fun record(bike: SimBike, connectedMs: Long, lengthMs: Long, script: suspend SimBike.() -> Unit): List<Moment> {
        val moments = mutableListOf<Moment>()
        runTest {
            val manager = ObdManager(app, backgroundScope, DiagLog())
            manager.start("OBDII", "00:11:22:33:44:55", true) { bike }
            delay(connectedMs)
            backgroundScope.launch { bike.script() }
            repeat((lengthMs / STEP_MS).toInt()) {
                delay(STEP_MS)
                moments += Moment(manager.state.value, manager.live.value, manager.faultCodes.value)
            }
        }
        return moments
    }

    private fun show(moment: Moment, forMs: Long = STEP_MS) {
        compose.mainClock.autoAdvance = false // so that no more time passes than this
        app.obd.showSample(moment.state, moment.live, moment.codes)
        compose.mainClock.advanceTimeBy(forMs)
    }

    /** The words on the riding view's coloured band. The check-up further down has headings instead. */
    private fun warnings(): List<String> = listOf(
        "Engine too hot. Stop and let it cool.", "Engine running hot", "Battery isn't charging", "Battery is low",
        "Battery voltage is high", "No answer from the bike", "Adapter not connected",
    ).flatMap { text -> compose.onAllNodes(hasText(text) and !isHeading()).fetchSemanticsNodes().map { text } }

    private val nothing = emptyList<String>()
    private val notCharging = listOf("Battery isn't charging")

    /** The warnings after [forMs] of riding with this voltage. */
    private fun warningsAt(volts: Double, forMs: Long): List<String> {
        show(Moment(adapter, cruising.copy(batteryVolts = volts), noCodes), forMs)
        return warnings()
    }

    @Test fun `a battery warning shows once the problem has lasted 10 s`() {
        app.obd.showSample(adapter, cruising, noCodes)
        openBike()
        assertEquals(nothing, warningsAt(12.6, 5_000))
        assertEquals("9 s", nothing, warningsAt(12.4, 4_000))
        assertEquals("11 s", notCharging, warningsAt(12.7, 2_000))
        assertEquals("the same problem, whether too low or too high", listOf("Battery voltage is high"), warningsAt(15.4, 100))
    }

    @Test fun `charging in between starts the 10 s again`() {
        app.obd.showSample(adapter, cruising, noCodes)
        openBike()
        assertEquals(nothing, warningsAt(12.6, 9_000))
        assertEquals(nothing, warningsAt(13.9, 500))
        assertEquals(nothing, warningsAt(12.6, 9_000))
        assertEquals(notCharging, warningsAt(12.6, 2_000))
        assertEquals("gone at once", nothing, warningsAt(13.9, 100))
    }

    @Test fun `only the battery waits, and the next warning shows meanwhile`() {
        recordRide(kmh = 41.0)
        app.obd.showSample(adapter, cruising, noCodes)
        openBike()
        show(Moment(adapter, live(rpm = 4_180.0, speed = 62.0, celsius = 121.0, volts = 12.6), noCodes))
        assertEquals(listOf("Engine too hot. Stop and let it cool."), warnings())
        show(Moment(adapter, cruising.copy(stale = true, batteryVolts = 11.6), noCodes))
        assertEquals(listOf("No answer from the bike"), warnings())
        show(Moment(adapter, cruising.copy(stale = true, batteryVolts = 11.6), noCodes), forMs = 11_000)
        assertEquals(listOf("Battery is low"), warnings())
        // Starting the engine is a new situation: "isn't charging" has to last by itself.
        show(Moment(adapter, cruising.copy(batteryVolts = 11.6), noCodes))
        assertEquals(nothing, warnings())
    }

    @Test fun `the check-up says at once that the battery is low`() {
        app.obd.showSample(adapter, engineOff, noCodes)
        openBike()
        show(Moment(adapter, engineOff.copy(batteryVolts = 11.6), noCodes))
        compose.onNodeWithText("Battery is low").assertIsDisplayed()
        compose.onNodeWithText("Looks fine").assertDoesNotExist()
    }

    @Test fun `a battery warning is still there after turning the phone`() {
        app.obd.showSample(adapter, cruising, noCodes)
        val restorer = StateRestorationTester(compose)
        restorer.setContent { YezdiAppUi(app) }
        tapBikeTab()
        assertEquals(notCharging, warningsAt(12.6, 11_000))
        compose.mainClock.autoAdvance = true
        restorer.emulateSavedInstanceStateRestore()
        assertEquals(notCharging, warnings())
    }

    @Test fun `nothing is called fine before the first readings are there`() {
        openBike()
        val connecting = record(SimBike(), connectedMs = 0, lengthMs = 3_000) {}
        val early = connecting.filter { it.state is ObdState.Connected && it.live == null }
        assertTrue("the codes never came before the readings", early.any { it.codes is FaultCodes.Read })
        early.forEach {
            show(it)
            compose.onNodeWithText("Checking the bike…").assertIsDisplayed()
            compose.onNodeWithText("Looks fine").assertDoesNotExist()
            assertEquals("nothing to tap yet", 0, mainButtons())
        }
        show(connecting.last())
        compose.onNodeWithText("Looks fine").assertIsDisplayed()
    }

    @Test fun `starting and stopping a healthy engine shows no battery warning`() {
        app.obd.showSample(adapter, engineOff, noCodes)
        openBike()
        // The voltage is only read every 2.3 s, so start at different moments of that turn.
        for (connectedMs in 5_000L..7_000L step 500) {
            val ride = record(SimBike(), connectedMs, lengthMs = 12_000) {
                startEngine()
                delay(5_000)
                ignition = false
                volts = 12.7
            }
            assertTrue("the voltage never looked wrong", ride.any { BikeCheck.isRunning(it.live) && it.live!!.volts!! < 13 })
            ride.forEach {
                show(it)
                val expected = if (it.live!!.stale) listOf("No answer from the bike") else nothing
                assertEquals("engine started after $connectedMs ms", expected, warnings())
            }
        }
    }

    /** The unit of the speed: only the riding view has it. */
    private fun ridingViewIsThere() = isThere("km/h")

    /** Without a recorded ride, only the adapter knows that the bike is moving. */
    private fun replayRide(lengthMs: Long, script: suspend SimBike.() -> Unit): List<Pair<Moment, Boolean>> {
        app.obd.showSample(adapter, cruising, noCodes)
        openBike()
        return record(SimBike().apply { ride() }, connectedMs = 5_000, lengthMs, script).map {
            show(it)
            it to ridingViewIsThere()
        }
    }

    private suspend fun SimBike.missOneReply() {
        silent = true
        delay(1_000)
        silent = false
    }

    @Test fun `one late reply doesn't end the riding view`() {
        val ride = replayRide(lengthMs = 6_000) { missOneReply() }
        assertTrue("no reply was late", ride.any { (moment, _) -> moment.live!!.stale })
        assertTrue("the riding view left the screen", ride.all { (_, there) -> there })
    }

    @Test fun `turning the key off ends the riding view after 5 s`() {
        val ride = replayRide(lengthMs = 12_000) { ignition = false }
        val silentFrom = ride.indexOfFirst { (moment, _) -> moment.live!!.stale }
        val end = ride.indexOfFirst { (_, there) -> !there }
        assertEquals(5_000.0, (end - silentFrom) * STEP_MS.toDouble(), 1.5 * STEP_MS)
        assertTrue("it came back", ride.drop(end).none { (_, there) -> there })
        compose.onNodeWithText("No answer from the bike").assertIsDisplayed()
    }

    @Test fun `stopping the engine ends the riding view at once, also when the key follows`() {
        val ride = replayRide(lengthMs = 8_000) {
            stop()
            delay(1_000)
            ignition = false
        }
        val engineOff = ride.indexOfFirst { (moment, _) -> BikeCheck.fresh(moment.live, ObdPid.RPM) == 0.0 }
        assertTrue(ride.take(engineOff).all { (_, there) -> there })
        assertTrue("the bike never fell silent", ride.last().first.live!!.stale)
        assertTrue("still there, or back again", ride.drop(engineOff).none { (_, there) -> there })
    }

    @Test fun `a lost adapter ends the riding view at once`() {
        app.obd.showSample(adapter, cruising, noCodes)
        openBike()
        show(Moment(adapter, cruising.copy(stale = true), noCodes))
        assertTrue(ridingViewIsThere())
        app.obd.showSample(adapterFailed, null, noCodes)
        while (!isThere(adapterFailed.message)) compose.mainClock.advanceTimeByFrame()
        assertFalse("not even for one more frame", ridingViewIsThere())
    }

    @Test fun `ending a recorded ride during a long silence ends the riding view at once`() {
        recordRide(kmh = 41.0)
        app.obd.showSample(adapter, cruising, noCodes)
        openBike()
        show(Moment(adapter, cruising.copy(stale = true), noCodes), forMs = 6_000)
        assertTrue(ridingViewIsThere())
        runBlocking { app.rideRecorder.stop(System.currentTimeMillis()) }
        compose.mainClock.advanceTimeBy(STEP_MS)
        assertFalse(ridingViewIsThere())
    }

    @Test fun `one late reply moves nothing, upright`() = assertLateReplyMovesNothing()

    @Test
    @Config(qualifiers = SIDEWAYS)
    fun `one late reply moves nothing, sideways`() = assertLateReplyMovesNothing()

    /** With a recorded ride, so that GPS takes over the speed meanwhile. */
    private fun assertLateReplyMovesNothing() {
        recordRide(kmh = 41.0)
        app.obd.showSample(adapter, cruising, noCodes)
        openBikeOnPhone()
        val places = record(SimBike().apply { ride() }, connectedMs = 5_000, lengthMs = 5_000) { missOneReply() }.map {
            show(it)
            val speed = compose.onNode(hasContentDescription("kilometres per hour", substring = true))
            Triple(it.live!!.stale, speed.getBoundsInRoot(), speed.lastDigitEnd())
        }
        assertEquals("before, during and after", listOf(false, true, false), places.map { it.first }.fold(emptyList<Boolean>()) { seen, now -> if (seen.lastOrNull() == now) seen else seen + now })
        places.forEach { (stale, place, digitEnd) ->
            assertEquals("stale: $stale", places[0].second, place)
            assertEquals("stale: $stale", places[0].third, digitEnd, 1f)
        }
    }

    @Test fun `adapter goes silent in the middle of a recorded ride`() {
        recordRide(kmh = 41.0)
        app.obd.showSample(adapter, cruising, noCodes)
        openBike()
        val moments = record(SimBike().apply { ride() }, connectedMs = 5_000, lengthMs = 14_000) { silent = true }
        moments.forEachIndexed { i, moment ->
            show(moment)
            val silentMs = (i + 1) * STEP_MS
            if (silentMs >= 2_500) {
                speed("41 kilometres per hour").assertIsDisplayed()
                compose.onNodeWithText("from GPS").assertIsDisplayed()
                val expected = if (moment.state is ObdState.Failed) "Adapter not connected" else "No answer from the bike"
                assertEquals("after $silentMs ms", listOf(expected), warnings())
            }
        }
        assertTrue(moments.last().state is ObdState.Failed)
    }

    // --- parked ---

    @Test fun `parked and fine`() {
        app.obd.showSample(adapter, engineOff, noCodes)
        fillUps(4_210.0, 4_512.0, 4_830.0)
        openBike()
        shows("Average", "Looks fine", "Read fault codes", "Battery", "12.6", "Normal with the engine off", "Engine", "72", "Normal")
        compose.onNodeWithText("No fault codes. Checked", substring = true).assertIsDisplayed()
        shot("3e-parked-fine")
    }

    @Test fun `a green lamp only when the bike is fine`() {
        openBike()
        fun lamp(headline: String, live: ObdLive?, codes: FaultCodes): Color {
            app.obd.showSample(adapter, live, codes)
            compose.waitForIdle()
            val words = compose.onNodeWithText(headline).fetchSemanticsNode().boundsInRoot
            val screen = compose.onRoot().captureToImage().asAndroidBitmap()
            return Color(screen.getPixel((words.left - 19 * screen.width / 411f).toInt(), words.center.y.toInt()))
        }
        val unlit = YezdiColors.Background
        assertEquals(YezdiColors.Ok, lamp("Looks fine", engineOff, noCodes))
        assertEquals(YezdiColors.Warn, lamp("1 fault code", engineOff, FaultCodes.Read(listOf(Dtc("P0133")), checkedAt)))
        assertEquals(YezdiColors.Warn, lamp("1 fault being watched", engineOff, FaultCodes.Read(listOf(Dtc("P0301", pending = true)), checkedAt)))
        assertEquals(YezdiColors.Warn, lamp("No answer from the bike", engineOff.copy(stale = true), noCodes))
        assertEquals(YezdiColors.Warn, lamp("Battery is low", engineOff.copy(batteryVolts = 11.6), noCodes))
        assertEquals(YezdiColors.Warn, lamp("Couldn't check for faults", engineOff, FaultCodes.Failed("No answer.")))
        assertEquals(YezdiColors.Stop, lamp("Engine too hot", live(rpm = 0.0, speed = 0.0, celsius = 121.0, volts = 12.6), noCodes))
        assertEquals(unlit, lamp("Not checked yet", engineOff, FaultCodes.NotRead))
        assertEquals(unlit, lamp("Checking the bike…", engineOff, FaultCodes.Reading))
    }

    @Test fun `parked with fault codes`() {
        app.obd.showSample(adapter, engineOff, FaultCodes.Read(listOf(Dtc("P0133"), Dtc("P0301", pending = true)), checkedAt))
        openBike()
        shows("1 fault code", "P0133", "Oxygen (O2) sensor slow response", "P0301", "Misfire detected (cylinder 1)")
        compose.onAllNodesWithText("watching").assertCountEquals(1)
        compose.onNodeWithText("Show this list to your service centre. Checked", substring = true).assertIsDisplayed()
        shot("3f-parked-faults")
    }

    // --- the bike's own numbers, without an adapter ---

    /** As the bike says it: speed and revs in messages, the rest as whole values. */
    private fun bikeSays(vararg values: Pair<UUID, String>) = values.foldIndexed(BikeLive()) { second, live, (address, hex) ->
        live.with(address, hex.split(' ').map { it.toInt(16) }, whole = address != BikeUuids.SPEED && address != BikeUuids.REVS, now = second * 1_000L)
    }

    private val slow = arrayOf(BikeUuids.ODOMETER to "00 3E 8D 00", BikeUuids.LAMPS to "00 01 00 01 00 7E", BikeUuids.RANGE to "16 00 70")
    private val ignitionOn = bikeSays(BikeUuids.SPEED to "00 00", BikeUuids.REVS to "00 00", BikeUuids.FUEL_AND_GEAR to "05 00 01", *slow)
    private val rolling = arrayOf(BikeUuids.SPEED to "2A 00", BikeUuids.REVS to "0E 74")
    private val inThird = arrayOf(BikeUuids.FUEL_AND_GEAR to "05 01 01", BikeUuids.FUEL_AND_GEAR to "05 02 01", BikeUuids.FUEL_AND_GEAR to "05 03 01")

    private fun row(label: String, value: String) = compose.onAllNodesWithText(label).onFirst().assert(hasText(value))

    @Test fun `the bike's own numbers while parked`() {
        app.dash.showSample(ignitionOn)
        openBike()
        shows("Bike connected", "bars", "Warning lamps on: engine, ABS.")
        row("Fuel", "5"); row("Range", "112"); row("Bike's average", "22"); row("Odometer", "1601"); row("Battery", "12.6")
        for (text in listOf("Not connected", "Looks fine")) compose.onNodeWithText(text).assertDoesNotExist()
        shot("3l-own-numbers")
        app.dash.showSample(bikeSays(BikeUuids.LAMPS to "00 00 00 00 00 7E"))
        compose.waitForIdle()
        shows("No warning lamp is on.")
        app.dash.showSample(bikeSays(BikeUuids.LAMPS to "00 00"))
        compose.waitForIdle()
        compose.onNodeWithText("No warning lamp is on.").assertDoesNotExist()
    }

    @Test fun `for the first two minutes some of them are missing`() {
        app.dash.showSample(bikeSays(BikeUuids.SPEED to "00 00", BikeUuids.REVS to "00 00"))
        openBike()
        shows("Bike connected", "Fuel, range and battery can take up to two minutes after connecting.")
        row("Fuel", "–"); row("Range", "–"); row("Odometer", "–")
    }

    @Test fun `a silent bike keeps its last numbers, and the tab says so`() {
        app.dash.showSample(ignitionOn.aged(60_000))
        openBike()
        shows("No answer from the bike")
        row("Range", "112")
        compose.onNodeWithText("Bike connected").assertDoesNotExist()
    }

    private fun ownRide(shot: String) {
        recordRide(kmh = 44.0)
        app.dash.showSample(bikeSays(*rolling, *inThird, *slow))
        openBike()
        speed("42 kilometres per hour").assertIsDisplayed()
        compose.onNodeWithContentDescription("3,700 rpm").assertIsDisplayed()
        compose.onNodeWithText("from GPS").assertDoesNotExist()
        for ((label, value) in listOf("Gear" to "3", "Fuel" to "5", "Range" to "112", "Distance" to "12.4")) {
            compose.onAllNodesWithText(label).onFirst().assertIsDisplayed()
            row(label, value)
        }
        assertEquals("the check-up below doesn't repeat them", 1, compose.onAllNodesWithText("Range").fetchSemanticsNodes().size)
        assertEquals("the engine lamp waits for the end of the ride", nothing, warnings())
        shot(shot)
    }

    @Test fun `riding with the bike's own numbers`() = ownRide("3m-own-riding")

    @Test
    @Config(qualifiers = SIDEWAYS)
    fun `riding with the bike's own numbers sideways`() = ownRide("3m2-own-riding-sideways")

    @Test fun `a gear that may be old isn't shown, neutral is an N`() {
        app.dash.showSample(bikeSays(*rolling, inThird.last(), *slow))
        openBike()
        compose.onNodeWithText("Gear").assertDoesNotExist()
        compose.onAllNodesWithText("Battery").onFirst().assertIsDisplayed()
        // One that was proven keeps its row, with a dash while the bike doesn't tell it.
        app.dash.showSample(bikeSays(*rolling, *inThird, *slow).aged(60_000))
        recordRide(kmh = 44.0)
        compose.waitForIdle()
        row("Gear", "–")
        app.dash.showSample(bikeSays(*rolling, *inThird, BikeUuids.FUEL_AND_GEAR to "05 00 01", *slow))
        compose.waitForIdle()
        row("Gear", "N")
    }

    @Test fun `low fuel is said while riding, and a heat lamp that nobody has checked yet is no reason to stop`() {
        app.dash.showSample(bikeSays(*rolling, BikeUuids.LAMPS to "00 01 01 01 01 8A"))
        openBike()
        compose.onNodeWithText("Fuel is low").assertIsDisplayed()
        assertEquals(nothing, warnings())
        compose.onNodeWithText("Warning lamps on: engine, fuel, ABS, engine heat.").assertExists()
        // With the engine off, lamps only show that they work.
        app.dash.showSample(bikeSays(BikeUuids.SPEED to "00 00", BikeUuids.REVS to "00 00", BikeUuids.LAMPS to "01 01 01 01 01 7E"))
        recordRide(kmh = 0.0)
        compose.waitForIdle()
        assertEquals(nothing, warnings())
        compose.onNodeWithText("Fuel is low").assertDoesNotExist()
    }

    @Test fun `parked with an adapter, the bike's own numbers come first and the codes have their section`() {
        app.obd.showSample(adapter, engineOff, noCodes)
        app.dash.showSample(ignitionOn)
        openBike()
        fun top(text: String) = compose.onAllNodesWithText(text).onFirst().fetchSemanticsNode().positionInRoot.y
        row("Range", "112")
        val order = listOf("Bike connected", "Range", "Fault codes", "Looks fine", "Fuel economy")
        assertEquals(order, order.sortedBy(::top))
        app.obd.showSample(adapterFailed, null, noCodes)
        compose.waitForIdle()
        row("Range", "112")
        shows("Try again")
        app.dash.showSample(null)
        compose.waitForIdle()
        compose.onNodeWithText("Fault codes").assertDoesNotExist()
        shows("Adapter not connected")
    }

    @Test fun `a silent adapter doesn't silence the bike`() {
        app.obd.showSample(adapter, cruising.copy(stale = true), noCodes)
        app.dash.showSample(bikeSays(*rolling, *inThird, BikeUuids.LAMPS to "00 01 01 00 00 8A"))
        openBike()
        speed("42 kilometres per hour").assertIsDisplayed()
        compose.onNodeWithContentDescription("3,700 rpm").assertIsDisplayed()
        assertEquals(nothing, warnings())
        compose.onNodeWithText("Fuel is low").assertIsDisplayed()
    }

    @Test fun `without an adapter's battery voltage there is one battery, not two`() {
        val noCoolant = cruising.copy(values = cruising.values - ObdPid.COOLANT_TEMP, tripKm = 0.0, tripLitres = 0.0)
        app.obd.showSample(adapter, noCoolant, noCodes)
        app.dash.showSample(bikeSays(*rolling, BikeUuids.LAMPS to "00 01 00 00 00 8A"))
        openBike()
        assertEquals("one in the riding view, one below it", 2, compose.onAllNodesWithText("Battery").fetchSemanticsNodes().size)
        row("Battery", "13.8")
    }

    @Test fun `low fuel is said also when the adapter has failed`() {
        app.obd.showSample(adapterFailed, null, FaultCodes.NotRead)
        app.dash.showSample(bikeSays(*rolling, BikeUuids.LAMPS to "00 01 01 00 00 8A"))
        recordRide(kmh = 44.0)
        openBike()
        compose.onNodeWithText("Fuel is low").assertIsDisplayed()
    }

    @Test fun `an adapter comes first, and the bike adds what it can't tell`() {
        app.obd.showSample(adapter, cruising, noCodes)
        app.dash.showSample(bikeSays(*rolling, *inThird, *slow))
        openBike()
        speed("62 kilometres per hour").assertIsDisplayed()
        row("Engine", "86"); row("Gear", "3"); row("Fuel", "5"); row("Range", "112")
        assertTrue("four rows have room", compose.onAllNodesWithText("This trip (est.)").fetchSemanticsNodes().isEmpty())
    }

    @Test fun `says what is missing for the bike's own numbers`() {
        val bluetooth = BluetoothAdapter.getDefaultAdapter()
        val bike = bluetooth.getRemoteDevice("00:11:22:33:44:55").also { shadowOf(it).setName("MY YEZDI") }
        openBike()
        shows("Not connected", "Allow Bluetooth")
        compose.onNodeWithText("Start a ride on the Map tab", substring = true).assertIsDisplayed()
        shot("3g-not-connected")

        shadowOf(app).grantPermissions(Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.BLUETOOTH_SCAN)
        shadowOf(bluetooth).setBondedDevices(emptySet())
        compose.onNodeWithText("Allow Bluetooth").performClick()
        compose.waitForIdle()
        shows("Not connected", "Open Bluetooth settings")
        compose.onNodeWithText("the phone doesn't find a paired bike", substring = true).assertIsDisplayed()

        shadowOf(bluetooth).setBondedDevices(setOf(bike))
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(1))
        compose.waitForIdle()
        shows("Looking for your bike…", "Switch the ignition on and stay close to it.")
        shot("3n-looking-for-bike")
    }

    @Test fun `fault codes have their own place, because they need an adapter`() {
        openBike()
        compose.onNodeWithText("Fault codes").performScrollTo().assertIsDisplayed()
        shows("Find adapter", "How it works")
        compose.onNodeWithText("Last check", substring = true).assertDoesNotExist()
    }

    @Test fun `not connected with an adapter that worked before`() {
        app.getSharedPreferences("obd", 0).edit().putString("address", "00:11:22:33:44:55").putString("name", "OBDLink CX").apply()
        app.obd.showSample(ObdState.Idle, null, FaultCodes.Read(listOf(Dtc("P0133")), checkedAt))
        openBike()
        shows("Not connected", "Reconnect to OBDLink CX", "Find adapter", "How it works", "P0133")
        compose.onNodeWithText("Last check", substring = true).assert(hasText("1 fault code.", substring = true))
        app.obd.showSample(ObdState.Idle, null, noCodes)
        compose.waitForIdle()
        compose.onNodeWithText("Last check", substring = true).assert(hasText("no fault codes.", substring = true))
    }

    private val adapterFailed = ObdState.Failed("OBDLink CX", "The adapter stopped answering. Is it still plugged in and powered?")

    @Test fun `a failed adapter can be left at home`() {
        app.obd.showSample(adapterFailed, null, FaultCodes.Read(listOf(Dtc("P0133")), checkedAt))
        openBike()
        shows("Adapter not connected", adapterFailed.message, "Try again", "Find adapter", "Send me the details", "How it works", "P0133")
        compose.onNodeWithText("Last check", substring = true).assert(hasText("1 fault code.", substring = true))
        shot("3k-adapter-failed")
        val below = compose.onNodeWithText("Try again").getBoundsInRoot().bottom
        val next = compose.onNodeWithText("Ride without it").getBoundsInRoot().top
        assertTrue("directly under it", next >= below && next < compose.onNodeWithText("Find adapter").getBoundsInRoot().top)

        compose.onNodeWithText("Ride without it").performClick()
        shows("Not connected")
        recordRide(kmh = 58.0)
        compose.waitForIdle()
        speed("58 kilometres per hour").assertIsDisplayed()
        assertEquals(nothing, warnings())
    }

    @Test fun `buttons do what they say`() {
        app.obd.showSample(ObdState.Connecting("OBDLink CX", "Connecting to the adapter…"), null, FaultCodes.NotRead)
        openBike()
        shows("OBDLink CX", "Connecting to the adapter…")
        compose.onNodeWithText("Cancel").performClick()
        assertEquals(ObdState.Idle, app.obd.state.value)

        app.obd.showSample(adapter, engineOff, noCodes)
        compose.onNodeWithText("Disconnect").performScrollTo().performClick()
        assertEquals(ObdState.Idle, app.obd.state.value)

        compose.onNodeWithText("Find adapter").performScrollTo().performClick()
        shows("Choose your OBD adapter")
        compose.onNodeWithText("Close").performClick()
        compose.onNodeWithText("How it works").performScrollTo().performClick()
        shows("The app checks for fault codes by itself. Tap Read fault codes to check again.")
    }

    @Test fun `try again works after allowing Bluetooth, also when the adapter never connected before`() {
        val device = app.getSystemService(BluetoothManager::class.java).adapter.getRemoteDevice("00:11:22:33:44:55")
        app.obd.connect(device, ble = true)
        app.obd.disconnect()
        app.obd.showSample(ObdState.Failed("OBDLink CX", "Allow Bluetooth access."), null, FaultCodes.NotRead)
        val rider = object : ActivityResultRegistryOwner {
            override val activityResultRegistry = object : ActivityResultRegistry() {
                override fun <I, O> onLaunch(requestCode: Int, contract: ActivityResultContract<I, O>, input: I, options: ActivityOptionsCompat?) {
                    shadowOf(app).grantPermissions(*Permissions.bluetooth)
                    @Suppress("UNCHECKED_CAST")
                    dispatchResult(requestCode, Permissions.bluetooth.associateWith { true } as O)
                }
            }
        }
        compose.setContent { CompositionLocalProvider(LocalActivityResultRegistryOwner provides rider) { YezdiAppUi(app) } }
        tapBikeTab()
        compose.onNodeWithText("Try again").performClick()
        compose.waitUntil(5_000) { app.obd.state.value is ObdState.Connecting }
        app.obd.disconnect()
    }

    @Test fun `bike stops answering`() {
        app.obd.showSample(adapter, engineOff.copy(stale = true), noCodes)
        openBike()
        shows("No answer from the bike", "Battery", "12.6", "Engine", "72")
        compose.onNodeWithText("Is the ignition on", substring = true).assertIsDisplayed()
        shot("3h-no-answer")
    }

    @Test fun `low battery and hot engine say what to do`() {
        app.obd.showSample(adapter, live(rpm = 0.0, speed = 0.0, celsius = 112.0, volts = 11.6), noCodes)
        openBike()
        shows("Engine running hot", "Low. Charge it, or have it tested.")
        app.obd.showSample(adapter, live(rpm = 0.0, speed = 0.0, celsius = 42.0, volts = 11.6), noCodes)
        compose.waitForIdle()
        shows("Battery is low", "11.6 V with the engine off. Charge it, or have it tested.", "Cold")
    }

    @Test fun `all readings open on request`() {
        app.obd.showSample(adapter, engineOff, noCodes)
        openBike()
        compose.onNodeWithText("Protocol").assertDoesNotExist()
        compose.onNodeWithText("All readings").performScrollTo().performClick()
        shows("RPM", "Throttle", "22 %", "Protocol", "CAN 11-bit 500 kbit/s", "VIN", "MD2ABCDEFG1234567", "Values available", "7")
    }

    @Test fun `last ride is shown when there is one`() {
        openBike()
        compose.onNodeWithText("Last ride").assertDoesNotExist()
        runBlocking {
            app.database.rides().insert(Ride(startedAt = checkedAt - 86_400_000L, endedAt = checkedAt - 86_000_000L, distanceMeters = 5_000.0))
            app.database.rides().insert(Ride(startedAt = checkedAt, endedAt = checkedAt + 65 * 60_000, distanceMeters = 38_400.0))
        }
        waitFor("38.4") // the second of the two; "Last ride" is already there after the first
        shows("Last ride", "1:05", formatDateTime(checkedAt))
    }

    // --- fuel ---

    @Test fun `fuel shows the newest three entries until asked for all`() {
        app.obd.showSample(adapter, engineOff, noCodes)
        fillUps(4_210.0, 4_512.0, 4_830.0, 5_140.0)
        openBike()
        waitFor("5140 km")
        shows("Average", "Last tank", "4830 km", "4512 km")
        compose.onNodeWithText("4210 km").assertDoesNotExist()
        compose.onNodeWithText("Add fill-up").performScrollTo()
        compose.onAllNodesWithContentDescription("Delete fill-up").assertCountEquals(1)
        compose.onAllNodesWithContentDescription("Delete fill-up").onFirst().assertTouchWidthIsEqualTo(48.dp).assertTouchHeightIsEqualTo(48.dp)
        compose.onNodeWithText("Last ride", substring = true).assertDoesNotExist()
        compose.onNodeWithText("Show all").performScrollTo()
        shot("3j-parked-fuel")
        compose.onNodeWithText("Show all").performClick()
        shows("4210 km")
        compose.onNodeWithText("Show all").assertDoesNotExist()
    }

    @Test fun `only the newest fuel stop has a bin, and the next one gets it`() {
        fillUps(4_210.0, 4_512.0, 4_830.0)
        openBike()
        waitFor("4830 km")
        val bins = compose.onAllNodesWithContentDescription("Delete fill-up")
        fun assertBinBeside(odometer: String) {
            bins.assertCountEquals(1)
            val bin = bins.onFirst().getUnclippedBoundsInRoot()
            val row = compose.onNodeWithText(odometer).getUnclippedBoundsInRoot()
            assertTrue("$bin beside $row", row.top >= bin.top - 8.dp && row.top <= bin.bottom)
        }
        assertBinBeside("4830 km")
        bins.onFirst().performScrollTo().performClick()
        compose.onNodeWithText("Delete").performClick()
        compose.waitUntil(10_000) { savedFillUps() == listOf(4_512.0, 4_210.0) }
        waitFor("32.5") // 302 km on 9.3 l
        assertBinBeside("4512 km")
    }

    @Test fun `nothing jumps or misleads while the fill-ups are still loading`() {
        repeat(8) { ArchTaskExecutor.getIOThreadExecutor().execute { Thread.sleep(400) } } // a slow database
        compose.setContent { YezdiAppUi(app) }
        tab("Bike").performClick()
        val button = compose.onNodeWithText("Add fill-up")
        val before = button.getUnclippedBoundsInRoot()
        assertFalse("advice given before it is known to be needed", isThere("For exact economy"))
        assertTrue("advice shown before it is known to be needed", isBlankAbove(button))
        waitFor("For exact economy")
        assertFalse(isBlankAbove(button))
        assertEquals("the page jumped", before, button.getUnclippedBoundsInRoot())
    }

    /** Whether the three lines above [button] are empty. */
    private fun isBlankAbove(button: SemanticsNodeInteraction): Boolean {
        val screen = compose.onRoot().captureToImage().asAndroidBitmap()
        val top = button.fetchSemanticsNode().boundsInRoot.top.toInt()
        val density = screen.width / 411f
        val lines = (top - 80 * density).toInt() until (top - 18 * density).toInt()
        return lines.all { y -> (0 until screen.width).all { x -> screen.getPixel(x, y) == YezdiColors.Background.toArgb() } }
    }

    @Test fun `a wrong fill-up can be deleted, and then a lower odometer saved`() {
        fillUps(4_210.0, 48_300.0) // one digit too many
        openBike()
        waitFor("48300 km")

        addFillUp("4830")
        compose.onNodeWithText("Last entry: 48300 km. If that's wrong, delete it first.").assertExists()
        compose.onNodeWithText("Save").assertIsNotEnabled()
        compose.onNodeWithText("Cancel").performClick()

        val bin = compose.onAllNodesWithContentDescription("Delete fill-up").onFirst()
        bin.performScrollTo().performClick()
        shows("Delete this fill-up?")
        compose.onNodeWithText("Cancel").performClick()
        compose.waitForIdle()
        assertEquals(2, savedFillUps().size)

        bin.performScrollTo().performClick()
        compose.onNodeWithText("Delete").performClick()
        compose.waitUntil(10_000) { savedFillUps() == listOf(4_210.0) }

        addFillUp("4830")
        compose.onNodeWithText("Save").performClick()
        compose.waitUntil(10_000) { savedFillUps() == listOf(4_830.0, 4_210.0) }
    }

    @Test fun `the first odometer of a fill-up has to be between 0 and 1,000,000`() {
        openBike()
        compose.onNodeWithText("Add fill-up").performScrollTo().performClick()
        compose.onNodeWithText("Litres added").performTextInput("9.4")
        val field = compose.onNode(hasSetTextAction() and hasText("Odometer (km)"))
        val save = compose.onNodeWithText("Save")

        for (bad in listOf("-1", "-0.1", "1000000.1", "1000001", "NaN", "Infinity")) {
            field.performTextReplacement(bad)
            save.assertIsNotEnabled()
        }
        for (good in listOf("0", "4830", "1000000")) {
            field.performTextReplacement(good)
            save.assertIsEnabled()
        }
    }

    private fun savedFillUps() = runBlocking { app.database.rides().fillUps().first().map { it.odometerKm } }

    private fun addFillUp(odometer: String) {
        compose.onNodeWithText("Add fill-up").performScrollTo().performClick()
        compose.onNodeWithText("Odometer (km)").performTextInput(odometer)
        compose.onNodeWithText("Litres added").performTextInput("9.4")
    }

    @Test fun `what was typed survives turning the phone`() {
        val restorer = StateRestorationTester(compose)
        restorer.setContent { YezdiAppUi(app) }
        tapBikeTab()
        addFillUp("4830")
        restorer.emulateSavedInstanceStateRestore()
        compose.onNodeWithText("4830").assertIsDisplayed()
        compose.onNodeWithText("9.4").assertIsDisplayed()
    }

    // As low as the space above the keyboard when the phone lies sideways.
    @Test
    @Config(qualifiers = "w891dp-h260dp-land-420dpi")
    fun `the whole fill-up dialog can be reached above the keyboard`() {
        openBike()
        compose.onNodeWithText("Add fill-up").performScrollTo().performClick()
        listOf("Odometer (km)", "Litres added", "Filled to full tank").forEach { compose.onNodeWithText(it).performScrollTo().assertIsDisplayed() }
        compose.onNodeWithText("Save").assertIsDisplayed()
    }

    @Test fun `a long value doesn't break its label at the largest font`() {
        app.obd.showSample(adapter, engineOff, noCodes)
        openBike(fontScale = 2f)
        compose.onNodeWithText("All readings").performScrollTo().performClick()
        assertEquals(1, compose.onNodeWithText("Protocol").textLayout().lineCount)
    }

    // --- one main button, no needless strip ---

    @Test
    @Config(qualifiers = WHOLE_PAGE)
    fun `one main button at most`() {
        openBike()
        assertEquals("not connected", 1, mainButtons())
        app.obd.showSample(ObdState.Failed("OBDLink CX", "Couldn't reach the adapter."), null, FaultCodes.NotRead)
        assertEquals("adapter failed", 1, mainButtons())
        app.obd.showSample(adapter, engineOff, FaultCodes.NotRead)
        assertEquals("codes not read", 1, mainButtons())
        app.obd.showSample(adapter, engineOff, FaultCodes.Failed("No answer."))
        assertEquals("codes failed", 1, mainButtons())
        app.obd.showSample(adapter, engineOff.copy(batteryVolts = 11.6), FaultCodes.Failed("No answer."))
        assertEquals("codes failed, behind a weak battery", 1, mainButtons())
        shows("Battery is low")
        // Nothing needs doing, so nothing asks to be tapped.
        app.obd.showSample(adapter, engineOff, noCodes)
        assertEquals("fine", 0, mainButtons())
    }

    /** Counts orange areas at least a quarter of the screen wide. The needle, icon and wordmark are far narrower. */
    private fun mainButtons(): Int {
        compose.waitForIdle()
        val screen = compose.onRoot().captureToImage().asAndroidBitmap()
        val orange = YezdiColors.Accent.toArgb()
        val row = IntArray(screen.width)
        val wide = (0 until screen.height).map { y ->
            screen.getPixels(row, 0, screen.width, 0, y, screen.width, 1)
            row.count { it == orange } > screen.width / 4
        }
        return wide.zipWithNext().count { (above, here) -> here && !above }
    }

    // --- the shell around it ---

    @Test fun `a status strip only when there is something to say`() {
        openBike()
        assertFalse("not connected", hasStrip())
        app.obd.showSample(ObdState.Connecting("OBDLink CX", "Connecting to the adapter…"), null, FaultCodes.NotRead)
        assertTrue("connecting", hasStrip())
        app.obd.showSample(adapter, engineOff, noCodes)
        assertTrue("connected", hasStrip())

        // The Bike screen says itself that the adapter is gone; every other screen needs the strip for that.
        app.obd.showSample(ObdState.Failed("OBDLink CX", "Couldn't reach the adapter."), null, FaultCodes.NotRead)
        compose.waitForIdle()
        compose.onAllNodesWithText("Adapter not connected").assertCountEquals(1)
        assertFalse("failed, on the Bike screen", hasStrip())
        compose.onNodeWithText("Open recorder").performScrollTo().performClick()
        assertTrue("failed, in the recorder", hasStrip())
        tab("Rides").performClick()
        assertTrue("failed, on another tab", hasStrip())
        compose.onNodeWithText("Adapter not connected").assertIsDisplayed()
    }

    /** Whether a coloured band touches the left edge right under the app's name. */
    private fun hasStrip(): Boolean {
        compose.waitForIdle()
        val screen = compose.onRoot().captureToImage().asAndroidBitmap()
        return (0 until screen.width / 4).any { y -> screen.getPixel(0, y) != YezdiColors.Background.toArgb() }
    }

    @Test
    @Config(qualifiers = SIDEWAYS)
    fun `sideways stays clear of the camera, the phone's buttons and the status bar`() {
        recordRide(kmh = 58.0)
        app.obd.showSample(adapter, live(rpm = 0.0, speed = 48.0, celsius = 121.0, volts = 13.9), noCodes)
        val camera = 80
        val statusBar = 63
        val buttons = 126
        openBike(statusBar = Insets.of(0, statusBar, 0, 0), buttons = Insets.of(0, 0, buttons, 0), camera = Insets.of(camera, 0, 0, 0))
        shot("3b2-riding-sideways-phone")

        val width = compose.onRoot().fetchSemanticsNode().size.width
        val texts = compose.onAllNodes(hasText("", substring = true) and !isSelectable(), useUnmergedTree = true).fetchSemanticsNodes()
        assertTrue(texts.size > 10)
        texts.forEach {
            val text = it.config[SemanticsProperties.Text]
            // The speed's field may hang over by the empty space beside a digit.
            val slack = if (text.toString() == "[48]") 40 else 0
            assertTrue("$text under the camera", it.positionInRoot.x >= camera - slack)
            assertTrue("$text under the buttons", it.positionInRoot.x + it.size.width <= width - buttons)
            assertTrue("$text under the status bar", it.positionInRoot.y >= statusBar)
        }
        // The rev bar itself still runs off both edges, but its scale starts beside the camera.
        val strip = compose.onNodeWithContentDescription("0 rpm")
        assertEquals(width, strip.fetchSemanticsNode().size.width)
        assertTrue(needleCentre() > camera)

        // Other tabs stay clear as well.
        tab("Setup").performClick()
        compose.waitForIdle()
        assertTrue(compose.onNodeWithText("Permissions", ignoreCase = true).fetchSemanticsNode().positionInRoot.x >= camera)
    }

    @Test
    @Config(qualifiers = SIDEWAYS)
    fun `sideways the app's name and the strip make room`() {
        app.obd.showSample(adapter, engineOff, noCodes)
        openBike()
        compose.onNodeWithText("YEZDICONNECT").assertDoesNotExist()
        compose.onNodeWithText("OBD connected", substring = true).assertDoesNotExist()
        compose.onNodeWithText("Looks fine").assertIsDisplayed()
        shot("3e2-parked-sideways")
    }

    @Test fun `text on orange buttons is readable`() {
        openBike()
        assertReadable("Allow Bluetooth")
        tab("Map").performClick()
        assertReadable("Go")
        assertReadable("Start ride")
        tab("Setup").performClick()
        assertReadable("Allow")
    }

    /** The contrast between the most common colour behind [text] and the text itself. Indoors, 0.05 of white is [reflected]. */
    private fun assertReadable(text: String, reflected: Double = 0.05, atLeast: Double = 4.5) {
        compose.waitForIdle()
        val image = compose.onAllNodesWithText(text).onFirst().captureToImage().asAndroidBitmap()
        val pixels = IntArray(image.width * image.height).also { image.getPixels(it, 0, image.width, 0, 0, image.width, image.height) }
        val background = pixels.toList().groupingBy { it }.eachCount().maxBy { it.value }.key
        // Away from the rounded corners, only the text differs from the background.
        val middle = (image.width / 4 until image.width * 3 / 4).flatMap { x -> (image.height / 4 until image.height * 3 / 4).map { y -> image.getPixel(x, y) } }
        val best = middle.distinct().maxOf {
            val (dark, light) = listOf(it, background).map(ColorUtils::calculateLuminance).sorted()
            (light + reflected) / (dark + reflected)
        }
        assertTrue("$text: only $best to 1", best >= atLeast)
    }
}
