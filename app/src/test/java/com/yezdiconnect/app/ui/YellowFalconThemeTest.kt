package com.yezdiconnect.app.ui

import android.content.Context
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.core.graphics.ColorUtils
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.yezdiconnect.app.R
import com.yezdiconnect.app.dash.BikeLive
import com.yezdiconnect.app.dash.DashState
import com.yezdiconnect.app.protocol.BikeUuids
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-port-420dpi")
class YellowFalconThemeTest {
    @get:Rule val compose = createComposeRule()

    private fun contrast(first: Color, second: Color, reflected: Double): Double {
        val (dark, light) = listOf(first, second).map { ColorUtils.calculateLuminance(it.toArgb()) }.sorted()
        return (light + reflected) / (dark + reflected)
    }

    @Test fun `obsidian palette separates brand yellow from warnings and stays readable outdoors`() {
        assertEquals(Color(0xFF060709), YezdiColors.Background)
        assertEquals(Color(0xFFF4C414), YezdiColors.Accent)
        assertEquals(Color(0xFFFF7A1A), YezdiColors.Warn)
        assertNotEquals(YezdiColors.Accent, YezdiColors.Warn)
        assertNotEquals(YezdiColors.Warn, YezdiColors.Stop)
        assertNotEquals(YezdiColors.Accent, YezdiColors.Stop)

        assertTrue("Accent/OnAccent indoor", contrast(YezdiColors.Accent, YezdiColors.OnAccent, 0.05) >= 10.0)
        assertTrue("Accent/OnAccent outdoor", contrast(YezdiColors.Accent, YezdiColors.OnAccent, 0.34) >= 2.5)
        assertTrue("WarnBg/Text indoor", contrast(YezdiColors.WarnBg, YezdiColors.Text, 0.05) >= 14.0)
        assertTrue("WarnBg/Text outdoor", contrast(YezdiColors.WarnBg, YezdiColors.Text, 0.34) >= 2.5)
        assertTrue("StopBg/White indoor", contrast(YezdiColors.StopBg, Color.White, 0.05) >= 4.5)
        assertTrue("StopBg/White outdoor", contrast(YezdiColors.StopBg, Color.White, 0.34) >= 2.5)
    }

    @Test fun `parked own numbers shows Yellow Falcon hero and real readings, and hides hero while riding`() {
        val sample = listOf(
            BikeUuids.SPEED to "00 00",
            BikeUuids.REVS to "00 00",
            BikeUuids.FUEL_AND_GEAR to "05 00 01",
            BikeUuids.ODOMETER to "00 3E 8D 00",
            BikeUuids.LAMPS to "00 00 00 00 00 7E",
            BikeUuids.RANGE to "16 00 70",
        ).foldIndexed(BikeLive()) { second, live, (address, hex) ->
            live.with(address, hex.split(' ').map { it.toInt(16) }, whole = address != BikeUuids.SPEED && address != BikeUuids.REVS, now = second * 1_000L)
        }
        var riding by mutableStateOf(false)
        compose.setContent {
            YezdiTheme {
                Column { OwnNumbers(bike = sample, state = DashState.Connected, riding = riding, onAllow = null) }
            }
        }

        compose.onNodeWithTag("yellow_falcon_hero").assertIsDisplayed()
        for ((label, value) in listOf("Range" to "112", "Fuel" to "5", "Battery" to "12.6", "Odometer" to "1601", "Bike's average" to "22")) {
            compose.onAllNodesWithText(label).onFirst().assert(hasText(value))
        }
        for (fake in listOf("PSI", "TPMS", "Intercom", "Helmet", "Service", "Road ·")) {
            compose.onNodeWithText(fake, substring = true, ignoreCase = true).assertDoesNotExist()
        }

        riding = true
        compose.waitForIdle()
        compose.onNodeWithTag("yellow_falcon_hero").assertDoesNotExist()
        compose.onNodeWithText("Range").assertDoesNotExist()
        compose.onNodeWithText("Fuel").assertDoesNotExist()
        compose.onAllNodesWithText("Battery").onFirst().assert(hasText("12.6"))
    }

    @Test fun `parked telemetry tiles fit without visual overflow at largest font scale`() {
        // 0x027168 = 160,104 tenths = 16,010.4 km (5-digit odometer).
        val sample = listOf(
            BikeUuids.SPEED to "00 00",
            BikeUuids.REVS to "00 00",
            BikeUuids.FUEL_AND_GEAR to "05 00 01",
            BikeUuids.ODOMETER to "02 71 68 00",
            BikeUuids.LAMPS to "00 00 00 00 00 7E",
            BikeUuids.RANGE to "16 00 70",
        ).foldIndexed(BikeLive()) { second, live, (address, hex) ->
            live.with(address, hex.split(' ').map { it.toInt(16) }, whole = address != BikeUuids.SPEED && address != BikeUuids.REVS, now = second * 1_000L)
        }
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale = 2f)) {
                YezdiTheme {
                    Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 24.dp)) {
                        OwnNumbers(bike = sample, state = DashState.Connected, riding = false, onAllow = null)
                    }
                }
            }
        }
        compose.waitForIdle()

        val rootWidth = compose.onRoot().fetchSemanticsNode().size.width
        val expectedTexts = listOf("Range", "112", "Fuel", "5", "bars", "Battery", "12.6", "V", "Odometer", "16010", "km", "Bike's average", "22", "km/l")
        for (text in expectedTexts) {
            val nodes = compose.onAllNodes(hasText(text), useUnmergedTree = true).fetchSemanticsNodes()
            assertTrue("missing text \"$text\"", nodes.isNotEmpty())
            nodes.forEach { node ->
                assertTrue("\"$text\" has zero width", node.size.width > 0)
                val layouts = mutableListOf<TextLayoutResult>()
                node.config[SemanticsActions.GetTextLayoutResult].action!!(layouts)
                val layout = layouts.single()
                val shownChars = layout.getLineEnd(layout.lineCount - 1)
                assertEquals("\"$text\" truncated characters", text.length, shownChars)
                val maxLineRight = (0 until layout.lineCount).maxOf { layout.getLineRight(it) }
                assertTrue(
                    "\"$text\" clipped horizontally: lineRight=$maxLineRight > boxWidth=${layout.size.width}",
                    maxLineRight <= layout.size.width + 1f,
                )
                assertFalse("\"$text\" overflowed vertically", layout.didOverflowHeight)
                assertTrue(
                    "\"$text\" extends past screen edge: right=${node.boundsInRoot.right} > $rootWidth",
                    node.boundsInRoot.right <= rootWidth,
                )
            }
        }
    }

    @Test fun `picker hints describe likely devices as yellow, matching the accent color`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val hints = listOf(
            "obd_scanning" to R.string.obd_scanning,
            "obd_pick_hint" to R.string.obd_pick_hint,
            "rec_pick_scanning" to R.string.rec_pick_scanning,
            "rec_pick_hint" to R.string.rec_pick_hint,
        )
        for ((name, resId) in hints) {
            val text = context.getString(resId)
            assertTrue("$name should mention yellow: \"$text\"", "yellow" in text.lowercase())
            assertFalse("$name should not mention orange: \"$text\"", "orange" in text.lowercase())
        }
    }

    private fun showParked(fuelAndGear: String = "05 00 01", lamps: String = "00 00 00 00 00 7E") {
        val bike = listOf(
            BikeUuids.SPEED to "00 00", BikeUuids.REVS to "00 00", BikeUuids.FUEL_AND_GEAR to fuelAndGear,
            BikeUuids.ODOMETER to "00 3E 8D 00", BikeUuids.LAMPS to lamps, BikeUuids.RANGE to "16 00 70",
        ).foldIndexed(BikeLive()) { second, live, (address, hex) ->
            live.with(address, hex.split(' ').map { it.toInt(16) }, whole = address != BikeUuids.SPEED && address != BikeUuids.REVS, now = second * 1_000L)
        }
        compose.setContent { YezdiTheme { Column { OwnNumbers(bike, DashState.Connected, riding = false, onAllow = null) } } }
    }

    @Test fun `a full tank fills the arc on both sides`() {
        showParked(fuelAndGear = "07 00 01") // seven bars are all that the dash has
        val arc = compose.onNodeWithTag("fuel_arc").captureToImage().toPixelMap()
        fun bright(columns: IntRange) = columns.sumOf { x -> (0 until arc.height).count { y -> arc[x, y].red > 0.6f } }
        val left = bright(0 until arc.width / 2)
        val right = bright(arc.width / 2 until arc.width)
        assertTrue("$left bright dots on the left, $right on the right", left > 100 && right > left * 0.95)
    }

    @Test fun `a weak battery gets no green dot`() {
        showParked(lamps = "01 00 00 00 00 6D") // 10.9 V, with its lamp on
        val battery = compose.onAllNodesWithText("Battery").onFirst().assert(hasText("10.9")).captureToImage().toPixelMap()
        val green = (0 until battery.width).sumOf { x -> (0 until battery.height).count { y -> battery[x, y].toArgb() == YezdiColors.Ok.toArgb() } }
        assertEquals(0, green)
    }

    @Test @Config(qualifiers = "w891dp-h411dp-land-420dpi")
    fun `sideways the numbers come first`() {
        showParked()
        compose.onNodeWithTag("yellow_falcon_hero").assertDoesNotExist()
        for (label in listOf("Range", "Fuel", "Battery", "Odometer")) compose.onAllNodesWithText(label).onFirst().assertIsDisplayed()
    }
}
