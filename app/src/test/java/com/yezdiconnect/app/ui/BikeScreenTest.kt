package com.yezdiconnect.app.ui

import android.graphics.Bitmap
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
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
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.yezdiconnect.app.YezdiApp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

private const val SIDEWAYS = "w891dp-h411dp-land-420dpi"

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
        sideways: Boolean = false, visible: Dp = if (sideways) 300.dp else 640.dp,
    ) = YezdiTheme {
        Column(Modifier.background(YezdiColors.Background).verticalScroll(rememberScrollState())) {
            RidingPanel(speed, rpm, fromGps, warning, fourReadings, sideways, Modifier.fillMaxWidth().heightIn(min = visible).testTag("panel"))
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

    @Test fun `revs in the red zone fill red`() {
        var rpm by mutableStateOf(7_900.0)
        compose.setContent { Panel(speed = 0.0, rpm = rpm) }
        assertEquals(YezdiColors.Text, fillBehindNeedle())
        rpm = 8_600.0
        compose.waitForIdle()
        assertEquals(YezdiColors.Stop, fillBehindNeedle())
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

    @Test fun `largest font can't break the speed upright`() = assertSpeedWhole(sideways = false)

    @Test
    @Config(qualifiers = SIDEWAYS)
    fun `largest font can't break the speed sideways`() = assertSpeedWhole(sideways = true)

    private fun assertSpeedWhole(sideways: Boolean) {
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale = 2f)) {
                Box(Modifier.testTag("screen")) { Panel(speed = 118.0, fromGps = true, warning = longestWarning, sideways = sideways) }
            }
        }
        val node = speed("118 kilometres per hour")
        assertFalse("118 is cut off", node.textLayout().hasVisualOverflow)
        val screen = compose.onNodeWithTag("screen").fetchSemanticsNode().boundsInRoot
        val digits = node.fetchSemanticsNode().let { Rect(it.positionInRoot, Size(it.size.width.toFloat(), it.size.height.toFloat())) }
        assertTrue("$digits outside $screen", digits.left >= screen.left && digits.right <= screen.right && digits.top >= screen.top && digits.bottom <= screen.bottom)
    }
}
