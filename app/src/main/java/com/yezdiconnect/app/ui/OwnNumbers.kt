package com.yezdiconnect.app.ui

import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.yezdiconnect.app.R
import com.yezdiconnect.app.dash.BikeLive
import com.yezdiconnect.app.dash.DashState
import com.yezdiconnect.app.dash.Lamp
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.min
import kotlin.math.sin

private const val MAX_FUEL_BARS = 8
private val MicroBentoShape = RoundedCornerShape(20.dp)
private val HeroAspect = 711f / 440f

/** What the [bike] says about itself over its own Bluetooth, or what is still missing for that. [onAllow] asks for the permission, if it is. */
@Composable
fun OwnNumbers(bike: BikeLive?, state: DashState, riding: Boolean, onAllow: (() -> Unit)?) {
    val context = LocalContext.current
    val notConnected = stringResource(R.string.obd_not_connected)
    val button = Modifier.padding(top = 16.dp)
    when {
        bike != null -> {
            // The bike has none of its slow values yet, or all of them.
            val waiting = bike.fuelBars == null && bike.volts == null
            if (bike.stale) Headline(stringResource(R.string.health_no_answer), YezdiColors.Warn, stringResource(R.string.health_no_answer_body))
            else Headline(stringResource(R.string.own_connected), YezdiColors.Ok, if (waiting) stringResource(R.string.own_waiting) else null)
            if (!riding) YellowFalconHero(Modifier.padding(top = 12.dp))
            Numbers(bike, riding)
        }
        onAllow != null -> {
            Headline(notConnected, lamp = null, stringResource(R.string.own_allow_body))
            if (!riding) YellowFalconHero(Modifier.padding(top = 12.dp), compact = true)
            PrimaryButton(stringResource(R.string.own_allow), onAllow, button)
        }
        state == DashState.NoBike -> {
            Headline(notConnected, lamp = null, stringResource(R.string.own_no_bike))
            if (!riding) YellowFalconHero(Modifier.padding(top = 12.dp), compact = true)
            PrimaryButton(stringResource(R.string.dash_open_bluetooth), { context.openSettings(Intent(Settings.ACTION_BLUETOOTH_SETTINGS)) }, button)
        }
        else -> {
            Headline(stringResource(R.string.own_searching), lamp = null, stringResource(R.string.own_searching_body), busy = true)
            if (!riding) YellowFalconHero(Modifier.padding(top = 12.dp), compact = true)
        }
    }
    if (bike == null && !riding) {
        Text(stringResource(R.string.obd_gps_hint), Modifier.padding(top = 16.dp), style = MaterialTheme.typography.bodyLarge, color = YezdiColors.Muted)
    }
}

/** Studio Yellow Falcon render faded seamlessly into the obsidian background, with no bounding box. */
@Composable
private fun YellowFalconHero(modifier: Modifier = Modifier, compact: Boolean = false) {
    Box(modifier.fillMaxWidth().testTag("yellow_falcon_hero"), contentAlignment = Alignment.Center) {
        Box(Modifier.widthIn(max = if (compact) 256.dp else 312.dp).fillMaxWidth().aspectRatio(HeroAspect)) {
            Image(
                painter = painterResource(R.drawable.hero_yellow_falcon),
                contentDescription = null,
                contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxSize(),
            )
            // Soft obsidian edge fade melts the studio floor and corners into the screen background.
            Canvas(Modifier.matchParentSize()) {
                val bg = YezdiColors.Background
                val topH = size.height * 0.14f
                val bottomH = size.height * 0.24f
                val sideW = size.width * 0.16f
                drawRect(Brush.verticalGradient(listOf(bg, Color.Transparent), 0f, topH), Offset.Zero, Size(size.width, topH))
                drawRect(
                    Brush.verticalGradient(listOf(Color.Transparent, bg), size.height - bottomH, size.height),
                    Offset(0f, size.height - bottomH),
                    Size(size.width, bottomH),
                )
                drawRect(Brush.horizontalGradient(listOf(bg, Color.Transparent), 0f, sideW), Offset.Zero, Size(sideW, size.height))
                drawRect(
                    Brush.horizontalGradient(listOf(Color.Transparent, bg), size.width - sideW, size.width),
                    Offset(size.width - sideW, 0f),
                    Size(sideW, size.height),
                )
            }
        }
    }
}

@Composable
private fun Numbers(bike: BikeLive, riding: Boolean) {
    val average = Reading(stringResource(R.string.stat_bike_average), number(bike.kmPerLitre?.toDouble()), "km/l")
    // Cut off, not rounded, like the one on the dash.
    val odometer = Reading(stringResource(R.string.stat_odometer), number(bike.odometerKm?.let(::floor)), "km")
    val names = bike.lamps.orEmpty().map { stringResource(name(it)) }
    val showLamps = names.isNotEmpty() || bike.allLampsKnown

    if (!riding) {
        val largeFont = LocalDensity.current.fontScale >= 1.4f
        val rangeFuelTile: @Composable (Modifier) -> Unit = { tileModifier ->
            GlassTile(tileModifier, padding = PaddingValues(14.dp)) {
                FuelArcGauge(bike.fuelBars, Modifier.fillMaxWidth().height(60.dp))
                Spacer(Modifier.height(4.dp))
                BentoReading(range(bike), valueSize = 30.sp)
                HorizontalDivider(Modifier.padding(vertical = 10.dp), color = Color.White.copy(alpha = 0.07f))
                val bars = bike.fuelBars
                val fuelColor = when {
                    bars == null -> YezdiColors.Muted
                    bars <= 1 -> YezdiColors.Warn
                    else -> YezdiColors.Accent.copy(alpha = 0.90f)
                }
                BentoInlineReading(fuel(bike), valueColor = fuelColor)
            }
        }
        val batteryTile: @Composable (Modifier) -> Unit = { tileModifier ->
            GlassTile(tileModifier, shape = MicroBentoShape, padding = PaddingValues(14.dp)) {
                BentoReading(battery(bike), valueSize = 24.sp, dot = if (bike.volts != null) YezdiColors.Ok else null)
            }
        }
        val odometerTile: @Composable (Modifier) -> Unit = { tileModifier ->
            GlassTile(tileModifier, shape = MicroBentoShape, padding = PaddingValues(14.dp)) {
                BentoReading(odometer, valueSize = 22.sp)
            }
        }
        Column(Modifier.padding(top = 12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (largeFont) {
                // Full-width stack at large font scales so values and units never clip on 411 dp screens.
                rangeFuelTile(Modifier.fillMaxWidth())
                batteryTile(Modifier.fillMaxWidth())
                odometerTile(Modifier.fillMaxWidth())
            } else {
                Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    // Featured left Bento tile: swept TFT fuel arc + Range & Fuel readings.
                    rangeFuelTile(Modifier.weight(1.25f).fillMaxHeight())
                    // Stacked right micro-Bento tiles: Battery + Odometer.
                    Column(Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        batteryTile(Modifier.fillMaxWidth().weight(1f))
                        odometerTile(Modifier.fillMaxWidth().weight(1f))
                    }
                }
            }
            // Unified hairline glass tile for Bike's average and real warning-lamp status.
            GlassTile(Modifier.fillMaxWidth(), padding = PaddingValues(horizontal = 16.dp, vertical = 14.dp)) {
                ReadingRow(average, size = 24.sp, labelSize = 16.sp)
                if (showLamps) {
                    HorizontalDivider(Modifier.padding(vertical = 12.dp), color = Color.White.copy(alpha = 0.07f))
                    LampsSummary(names)
                }
            }
        }
    } else {
        // While riding, the riding view above already shows fuel and range.
        GlassTile(Modifier.fillMaxWidth().padding(top = 16.dp), padding = PaddingValues(16.dp)) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                ReadingRow(average, size = 24.sp, labelSize = 16.sp)
                ReadingRow(odometer, size = 24.sp, labelSize = 16.sp)
                ReadingRow(battery(bike), size = 24.sp, labelSize = 16.sp)
            }
            if (showLamps) {
                HorizontalDivider(Modifier.padding(vertical = 12.dp), color = Color.White.copy(alpha = 0.07f))
                LampsSummary(names)
            }
        }
    }
}

/** Pure-Compose 8-segment swept TFT fuel arc; uses translucent strokes so it never reads as a solid button. */
@Composable
private fun FuelArcGauge(fuelBars: Int?, modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val pad = 8.dp.toPx()
        val r = min((size.width - 2 * pad) / 1.97f, (size.height - 2 * pad) / 0.83f).coerceAtLeast(1f)
        val topLeft = Offset(center.x - r, pad)
        val arcSize = Size(r * 2f, r * 2f)
        val stroke = 6.dp.toPx()
        val glow = 12.dp.toPx()
        val start = 190.25f
        val segSweep = 16f
        val gap = 4.5f
        val filled = fuelBars?.coerceIn(0, MAX_FUEL_BARS) ?: 0

        for (i in 0 until MAX_FUEL_BARS) {
            val angle = start + i * (segSweep + gap)
            val lit = fuelBars != null && i < filled
            val color = when {
                !lit -> Color.White.copy(alpha = 0.10f)
                i == 0 -> YezdiColors.Warn.copy(alpha = 0.94f)
                else -> YezdiColors.Accent.copy(alpha = 0.88f)
            }
            if (lit) {
                drawArc(
                    color = color.copy(alpha = 0.18f),
                    startAngle = angle,
                    sweepAngle = segSweep,
                    useCenter = false,
                    topLeft = topLeft,
                    size = arcSize,
                    style = Stroke(width = glow, cap = StrokeCap.Round),
                )
            }
            drawArc(
                color = color,
                startAngle = angle,
                sweepAngle = segSweep,
                useCenter = false,
                topLeft = topLeft,
                size = arcSize,
                style = Stroke(width = stroke, cap = StrokeCap.Round),
            )
            // Precision inner tick at the midpoint of each segment.
            val rad = (angle + segSweep / 2f) * PI / 180.0
            val cx = center.x
            val cy = pad + r
            val innerR = r - 11.dp.toPx()
            val outerR = r - 7.5.dp.toPx()
            drawLine(
                color = Color.White.copy(alpha = if (lit) 0.30f else 0.10f),
                start = Offset(cx + (cos(rad) * innerR).toFloat(), cy + (sin(rad) * innerR).toFloat()),
                end = Offset(cx + (cos(rad) * outerR).toFloat(), cy + (sin(rad) * outerR).toFloat()),
                strokeWidth = 1.dp.toPx(),
            )
        }
    }
}

/** Stacked Bento reading preserving merged semantics (label, value, unit) for accessibility and tests. */
@Composable
private fun BentoReading(r: Reading, valueSize: TextUnit, dot: Color? = null) {
    Column(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
            Text(r.label, style = MaterialTheme.typography.bodySmall, color = YezdiColors.Muted, maxLines = 1)
            if (dot != null) Box(Modifier.size(7.dp).background(dot, CircleShape))
        }
        Spacer(Modifier.height(4.dp))
        Row(Modifier.fillMaxWidth()) {
            Text(r.value, Modifier.alignByBaseline(), fontFamily = InstrumentFont, fontSize = valueSize, lineHeight = 1.15.em, maxLines = 1)
            Text(
                r.unit,
                Modifier.padding(start = 5.dp).alignByBaseline(),
                style = MaterialTheme.typography.bodySmall,
                color = YezdiColors.Muted,
                maxLines = 1,
            )
        }
    }
}

/** Compact single-line Bento reading preserving merged semantics for label, value, and unit. */
@Composable
private fun BentoInlineReading(r: Reading, valueColor: Color = YezdiColors.Text) {
    Row(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}) {
        Text(r.label, Modifier.weight(1f).alignByBaseline(), style = MaterialTheme.typography.bodySmall, color = YezdiColors.Muted, maxLines = 1)
        Text(r.value, Modifier.alignByBaseline(), fontFamily = InstrumentFont, fontSize = 18.sp, color = valueColor, lineHeight = 1.15.em, maxLines = 1)
        Text(
            r.unit,
            Modifier.padding(start = 5.dp).alignByBaseline(),
            style = MaterialTheme.typography.bodySmall,
            color = YezdiColors.Muted,
            maxLines = 1,
        )
    }
}

@Composable
private fun LampsSummary(names: List<String>) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(8.dp).background(if (names.isEmpty()) YezdiColors.Ok else YezdiColors.Warn, CircleShape))
        Spacer(Modifier.size(10.dp))
        Text(
            if (names.isEmpty()) stringResource(R.string.own_no_lamps) else stringResource(R.string.own_lamps, names.joinToString()),
            style = MaterialTheme.typography.bodyLarge,
        )
    }
    // shortcut: the app only names them, and doesn't judge the battery either. Both can be 100 seconds old, so that needs the engine's state from back then.
    if (names.isNotEmpty()) {
        Text(
            stringResource(R.string.own_lamps_hint),
            Modifier.padding(top = 6.dp),
            style = MaterialTheme.typography.bodyMedium,
            color = YezdiColors.Muted,
        )
    }
}

@Composable
fun fuel(bike: BikeLive) = Reading(stringResource(R.string.stat_fuel), number(bike.fuelBars?.toDouble()), stringResource(R.string.unit_bars))

@Composable
fun range(bike: BikeLive) = Reading(stringResource(R.string.stat_range), number(bike.rangeKm?.toDouble()), "km")

@Composable
fun battery(bike: BikeLive) = Reading(stringResource(R.string.stat_battery), number(bike.volts, 1), "V")

private fun name(lamp: Lamp): Int = when (lamp) {
    Lamp.Battery -> R.string.lamp_battery
    Lamp.Engine -> R.string.lamp_engine
    Lamp.Fuel -> R.string.lamp_fuel
    Lamp.Abs -> R.string.lamp_abs
    Lamp.Heat -> R.string.lamp_heat
}
