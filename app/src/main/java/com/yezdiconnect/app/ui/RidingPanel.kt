package com.yezdiconnect.app.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.min
import androidx.compose.ui.unit.sp
import com.yezdiconnect.app.R
import com.yezdiconnect.app.obd.BikeCheck
import java.util.Locale
import kotlin.math.roundToInt

/** One instrument line, e.g. "Engine", "86", "°C". */
data class Reading(val label: String, val value: String, val unit: String)

/** [stop] is red: pull over. Otherwise amber: keep an eye on it. */
data class RidingWarning(val text: String, val stop: Boolean)

private val MARGIN = 16.dp
private val STRIP_HEIGHT = 80.dp
private val MIN_DIGITS = 72.dp

/** Every number in the panel ends on the same line; the units start right after it, in a column this wide. */
private val UNIT_WIDTH = 68.dp
private val UNIT_GAP = 8.dp

// B612 digits, in em: all equally wide, with some air on both sides of the figure and nothing below the line.
private const val DIGIT_WIDTH = 0.65f
private const val DIGIT_AIR = 0.065f
private const val DIGIT_HEIGHT = 0.8f

/** Three digits without the air at both ends, so that the figures themselves line up with the rest. */
private const val SPEED_WIDTH = 3 * DIGIT_WIDTH - 2 * DIGIT_AIR

/** What the rider sees at a glance. Its minimum height is the visible height, which it fills. */
@Composable
fun RidingPanel(
    speedKmh: Double?,
    rpm: Double?,
    fromGps: Boolean,
    warning: RidingWarning?,
    readings: List<Reading>,
    sideways: Boolean,
    modifier: Modifier = Modifier,
) {
    BoxWithConstraints(modifier) {
        val visible = minHeight - if (rpm == null) 0.dp else STRIP_HEIGHT
        val width = if (sideways) maxWidth / 2 else maxWidth
        val byWidth = (width - MARGIN * 2 - UNIT_WIDTH) / SPEED_WIDTH
        Column {
            if (rpm != null) RevStrip(rpm)
            if (sideways) {
                // Room for a warning is always kept, so that the speed doesn't shrink when one comes.
                val byHeight = ((visible - 80.dp) / DIGIT_HEIGHT).coerceAtLeast(MIN_DIGITS)
                Row(Modifier.heightIn(min = visible), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Speed(speedKmh, fromGps, min(byWidth, byHeight))
                        warning?.let { Warning(it, 22.dp, Modifier.padding(top = 12.dp)) }
                    }
                    Readings(readings, 30.sp, Modifier.weight(1f))
                }
            } else {
                Column(Modifier.heightIn(min = visible)) {
                    Spacer(Modifier.weight(1f))
                    Speed(speedKmh, fromGps, byWidth)
                    Spacer(Modifier.weight(1f))
                    warning?.let { Warning(it, 28.dp) }
                    Readings(readings, 34.sp)
                }
            }
        }
    }
}

/** The tachometer: its bar runs off both edges of the screen, with the red zone hatched. */
@Composable
private fun RevStrip(rpm: Double) {
    val at by animateFloatAsState((rpm / BikeCheck.MAX_RPM).coerceIn(0.0, 1.0).toFloat(), tween(250), label = "revs")
    val spoken = stringResource(R.string.revs_spoken, String.format(Locale.ROOT, "%,d", (rpm / 100).roundToInt() * 100))
    val unit = stringResource(R.string.revs_unit)
    val texts = rememberTextMeasurer(cacheSize = 11)
    val numeral = fixedStyle(20.dp).copy(fontFamily = InstrumentFont)
    val small = fixedStyle(12.dp)
    Canvas(Modifier.fillMaxWidth().height(STRIP_HEIGHT).semantics { contentDescription = spoken }) {
        val half = 20.dp.toPx() * DIGIT_WIDTH / 2
        val start = MARGIN.toPx() + half
        fun x(share: Float) = start + share * (size.width - 2 * start)
        val redShare = (BikeCheck.RED_ZONE_RPM / BikeCheck.MAX_RPM).toFloat()
        val red = YezdiColors.Stop
        val top = 40.dp.toPx()
        val bar = 22.dp.toPx()

        drawRect(YezdiColors.Outline, Offset(0f, top), Size(size.width, bar))
        clipRect(left = x(redShare), top = top, bottom = top + bar) {
            val gap = 8.dp.toPx()
            var line = x(redShare) - bar
            while (line < size.width) {
                drawLine(red, Offset(line, top + bar), Offset(line + bar, top), strokeWidth = 3.dp.toPx())
                line += gap
            }
        }
        drawRect(YezdiColors.Text, Offset(0f, top), Size(x(at.coerceAtMost(redShare)), bar))
        if (at > redShare) drawRect(red, Offset(x(redShare), top), Size(x(at) - x(redShare), bar))

        for (revs in 0..BikeCheck.MAX_RPM.toInt() step 500) {
            val at500 = x(revs / BikeCheck.MAX_RPM.toFloat())
            val color = if (revs >= BikeCheck.RED_ZONE_RPM) red else YezdiColors.Text
            val thousand = revs % 1_000 == 0
            drawLine(color, Offset(at500, top - (if (thousand) 10.dp else 6.dp).toPx()), Offset(at500, top), strokeWidth = 2.dp.toPx())
            if (thousand) {
                val n = texts.measure("${revs / 1_000}", numeral)
                drawText(n, color, Offset(at500 - n.size.width / 2f, 25.dp.toPx() - n.firstBaseline))
            }
        }
        val u = texts.measure(unit, small)
        drawText(u, YezdiColors.Muted, Offset(MARGIN.toPx(), size.height - u.lastBaseline))

        // The dark edge keeps the needle visible in front of the red fill.
        for ((color, w) in listOf(YezdiColors.Background to 9.dp.toPx(), YezdiColors.Accent to 5.dp.toPx())) {
            drawRect(color, Offset(x(at) - w / 2, 28.dp.toPx()), Size(w, 38.dp.toPx()))
        }
    }
}

@Composable
private fun Speed(kmh: Double?, fromGps: Boolean, digits: Dp) {
    val number = kmh?.let { String.format(Locale.ROOT, "%.0f", it) }
    val spoken = number?.let { stringResource(R.string.speed_spoken, it) }
    Row(Modifier.fillMaxWidth().padding(horizontal = MARGIN), Arrangement.End) {
        Text(
            number ?: "–",
            Modifier
                .width(digits * SPEED_WIDTH)
                .requiredWidth(digits * (3 * DIGIT_WIDTH))
                .alignByBaseline()
                .semantics { if (spoken != null) contentDescription = spoken },
            color = if (number == null) YezdiColors.Muted else Color.White,
            textAlign = TextAlign.End,
            softWrap = false,
            maxLines = 1,
            // A hair smaller than the field, so rounding can't push a digit over its edge.
            style = fixedStyle(digits * 0.99f).copy(
                fontFamily = InstrumentFont,
                lineHeight = DIGIT_HEIGHT.em,
                lineHeightStyle = LineHeightStyle(LineHeightStyle.Alignment.Center, LineHeightStyle.Trim.Both, LineHeightStyle.Mode.Tight),
            ),
        )
        Column(Modifier.width(UNIT_WIDTH).padding(start = UNIT_GAP).alignByBaseline()) {
            Text(stringResource(R.string.unit_kmh), softWrap = false, fontWeight = FontWeight.SemiBold, style = fixedStyle(22.dp))
            if (fromGps) {
                Text(
                    stringResource(if (kmh == null) R.string.speed_waiting_gps else R.string.speed_from_gps),
                    color = if (kmh == null) YezdiColors.Text else YezdiColors.Muted, style = fixedStyle(14.dp),
                )
            }
        }
    }
}

@Composable
private fun Warning(warning: RidingWarning, size: Dp, modifier: Modifier = Modifier) {
    Text(
        warning.text,
        modifier
            .fillMaxWidth()
            .background(if (warning.stop) YezdiColors.Stop else YezdiColors.Warn)
            .padding(horizontal = MARGIN, vertical = 10.dp),
        color = if (warning.stop) Color.White else YezdiColors.Background,
        fontWeight = FontWeight.Bold,
        style = fixedStyle(size).copy(lineBreak = LineBreak.Heading),
    )
}

@Composable
private fun Readings(readings: List<Reading>, size: TextUnit, modifier: Modifier = Modifier) {
    Column(modifier.padding(horizontal = MARGIN)) {
        readings.forEachIndexed { i, r ->
            if (i > 0) HorizontalDivider(color = YezdiColors.Outline)
            Row(Modifier.fillMaxWidth().padding(vertical = 8.dp).semantics(mergeDescendants = true) {}) {
                Text(r.label, Modifier.weight(1f).alignByBaseline(), fontSize = size * 0.65f, lineHeight = 1.2.em)
                Text(r.value, Modifier.alignByBaseline(), fontFamily = InstrumentFont, fontSize = size, lineHeight = 1.2.em)
                Text(
                    r.unit, Modifier.widthIn(min = UNIT_WIDTH).padding(start = UNIT_GAP).alignByBaseline(),
                    color = YezdiColors.Muted, fontSize = size * 0.6f, lineHeight = 1.2.em,
                )
            }
        }
    }
}

/** Text that ignores the phone's font setting, because it is drawn to fit the screen. */
@Composable
private fun fixedStyle(size: Dp) = TextStyle(fontSize = with(LocalDensity.current) { size.toSp() }, lineHeight = 1.2.em)
