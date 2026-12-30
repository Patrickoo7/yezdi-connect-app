package com.yezdiconnect.app.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.asPaddingValues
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
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.layout.LastBaseline
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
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

/** A number for [InstrumentFont], which only has the digits 0 to 9, whatever language the phone is in; a dash when it is unknown. */
fun number(value: Double?, decimals: Int = 0): String = if (value == null) "–" else String.format(Locale.ROOT, "%.${decimals}f", value)

private val MARGIN = 16.dp
private val STRIP_HEIGHT = 80.dp
private val MIN_DIGITS = 72.dp

/** Every number on the Bike tab ends on the same line; its unit starts right after it, in a column this wide. */
private val UNIT_WIDTH = 68.dp
private val UNIT_GAP = 8.dp

// B612 digits, in em: all equally wide, with some air on both sides of the figure and nothing below the line.
private const val DIGIT_WIDTH = 0.65f
private const val DIGIT_AIR = 0.065f
private const val DIGIT_HEIGHT = 0.8f

/** Three digits without the air at both ends, so that the figures themselves line up with the rest. */
private const val SPEED_WIDTH = 3 * DIGIT_WIDTH - 2 * DIGIT_AIR

/**
 * What the rider sees at a glance. Its minimum height is the visible height, which it fills.
 * With an adapter that [hasRevs], the strip stays while [rpm] is unknown for a moment, so that nothing moves.
 */
@Composable
fun RidingPanel(
    speedKmh: Double?,
    rpm: Double?,
    hasRevs: Boolean,
    fromGps: Boolean,
    warning: RidingWarning?,
    readings: List<Reading>,
    sideways: Boolean,
    modifier: Modifier = Modifier,
) {
    // Colour runs to the edges of the screen; numbers and words stay clear of the camera and the phone's own buttons.
    val sides = sideInsets().asPaddingValues()
    val left = MARGIN + sides.calculateLeftPadding(LayoutDirection.Ltr)
    val right = MARGIN + sides.calculateRightPadding(LayoutDirection.Ltr)
    BoxWithConstraints(modifier) {
        val width = maxWidth
        val visible = (minHeight - if (hasRevs) STRIP_HEIGHT else 0.dp).coerceAtLeast(0.dp)
        Column {
            if (hasRevs) RevStrip(rpm, left, right)
            if (sideways) {
                val byWidth = (width / 2 - left - MARGIN - UNIT_WIDTH) / SPEED_WIDTH
                val byHeight = ((visible - 85.dp) / DIGIT_HEIGHT).coerceAtLeast(MIN_DIGITS) // a warning of two lines fits below
                Row {
                    Column(Modifier.weight(1f).heightIn(min = visible), SpeedInTheMiddle) {
                        Speed(speedKmh, fromGps, min(byWidth, byHeight), Modifier.padding(start = left, end = MARGIN))
                        WarningRoom(warning, 22.dp, left)
                    }
                    Readings(readings, 30.dp, Modifier.weight(1f).align(Alignment.CenterVertically).padding(start = MARGIN, end = right))
                }
            } else {
                Column(Modifier.heightIn(min = visible), SpeedInTheMiddle) {
                    Speed(speedKmh, fromGps, (width - left - right - UNIT_WIDTH) / SPEED_WIDTH, Modifier.padding(start = left, end = right))
                    WarningRoom(warning, 28.dp, left)
                    Readings(readings, 34.dp, Modifier.padding(start = left, end = right))
                }
            }
        }
    }
}

/** The first child, the speed, in the middle of the free room, or higher when the warning needs more of it. The rest at the bottom. */
private object SpeedInTheMiddle : Arrangement.Vertical {
    override fun Density.arrange(totalSize: Int, sizes: IntArray, outPositions: IntArray) {
        val free = totalSize - sizes.sum()
        outPositions[0] = ((free + sizes[1]) / 2).coerceAtMost(free)
        for (i in 1..sizes.lastIndex) outPositions[i] = free + sizes.take(i).sum()
    }
}

/**
 * The tachometer: its bar runs off both edges of the screen, while the scale starts and ends [left] and [right] of them.
 * While the revs are unknown, it has no needle and no fill; both come back in the right place, without sweeping up from 0.
 */
@Composable
private fun RevStrip(rpm: Double?, left: Dp, right: Dp) {
    val needle = rpm?.let { animateFloatAsState((it / BikeCheck.MAX_RPM).coerceIn(0.0, 1.0).toFloat(), tween(250), label = "revs") }
    val spoken = rpm?.let { stringResource(R.string.revs_spoken, String.format(Locale.ROOT, "%,d", (it / 100).roundToInt() * 100)) }
    val unit = stringResource(R.string.revs_unit)
    val texts = rememberTextMeasurer(cacheSize = 11)
    val numeral = fixedStyle(20.dp).copy(fontFamily = InstrumentFont)
    val small = fixedStyle(12.dp)
    Canvas(Modifier.fillMaxWidth().height(STRIP_HEIGHT).semantics { if (spoken != null) contentDescription = spoken }) {
        val at = needle?.value
        val halfDigit = 20.dp.toPx() * DIGIT_WIDTH / 2
        val zero = left.toPx() + halfDigit
        val nine = size.width - right.toPx() - halfDigit
        fun x(share: Float) = zero + share * (nine - zero)
        val redShare = (BikeCheck.RED_ZONE_RPM / BikeCheck.MAX_RPM).toFloat()
        val red = YezdiColors.Stop
        val top = 40.dp.toPx()
        val bar = 22.dp.toPx()
        val cap = 2.dp.toPx()

        // Base track: stays exact YezdiColors.Outline across the middle band when rpm is unknown.
        drawRect(YezdiColors.Outline, Offset(0f, top), Size(size.width, bar))
        // Subtle TFT redzone wash and diagonal hatching.
        drawRect(red.copy(alpha = 0.14f), Offset(x(redShare), top), Size(size.width - x(redShare), bar))
        clipRect(left = x(redShare), top = top, bottom = top + bar) {
            val gap = 8.dp.toPx()
            var line = x(redShare) - bar
            while (line < size.width) {
                drawLine(red, Offset(line, top + bar), Offset(line + bar, top), strokeWidth = 2.5.dp.toPx())
                line += gap
            }
        }
        // Subtle under-bar OLED reflection below the bar (strictly below top + bar so y = 50.dp stays solid).
        if (at != null) {
            val aura = if (at > redShare) red else YezdiColors.Accent
            val auraH = 10.dp.toPx()
            drawRect(
                Brush.verticalGradient(listOf(aura.copy(alpha = 0.22f), Color.Transparent), top + bar, top + bar + auraH),
                Offset(0f, top + bar),
                Size(x(at), auraH),
            )
            drawRect(YezdiColors.Text, Offset(0f, top), Size(x(at.coerceAtMost(redShare)), bar))
            if (at > redShare) drawRect(red, Offset(x(redShare), top), Size(x(at) - x(redShare), bar))
            // Thin translucent Falcon Yellow top cap along the non-red active sweep (never hits exact Accent or y = 50.dp).
            drawRect(YezdiColors.Accent.copy(alpha = 0.72f), Offset(0f, top), Size(x(at.coerceAtMost(redShare)), cap))
        }
        // Machined hairline specular borders along the track edges.
        drawLine(Color.White.copy(alpha = 0.10f), Offset(0f, top), Offset(size.width, top), strokeWidth = 1.dp.toPx())
        drawLine(Color.White.copy(alpha = 0.06f), Offset(0f, top + bar), Offset(size.width, top + bar), strokeWidth = 1.dp.toPx())

        // Fine quarter-thousand ticks (strictly below y = 27.dp so numerals stay invariant).
        for (revs in 250 until BikeCheck.MAX_RPM.toInt() step 500) {
            val tick = x(revs / BikeCheck.MAX_RPM.toFloat())
            val color = if (revs >= BikeCheck.RED_ZONE_RPM) red.copy(alpha = 0.45f) else Color.White.copy(alpha = 0.18f)
            drawLine(color, Offset(tick, top - 3.dp.toPx()), Offset(tick, top), strokeWidth = 1.dp.toPx())
        }
        // Major and half-thousand machined ticks + numerals.
        for (revs in 0..BikeCheck.MAX_RPM.toInt() step 500) {
            val tick = x(revs / BikeCheck.MAX_RPM.toFloat())
            val inRed = revs >= BikeCheck.RED_ZONE_RPM
            val thousand = revs % 1_000 == 0
            val color = when {
                inRed -> red
                thousand -> YezdiColors.Text
                else -> YezdiColors.Muted
            }
            drawLine(
                color,
                Offset(tick, top - (if (thousand) 10.dp else 6.dp).toPx()),
                Offset(tick, top),
                strokeWidth = (if (thousand) 2.dp else 1.5.dp).toPx(),
            )
            if (thousand) {
                // Subtle bottom-edge notch on the track without touching the bar centre line.
                drawLine(YezdiColors.Background.copy(alpha = 0.35f), Offset(tick, top + bar - 4.dp.toPx()), Offset(tick, top + bar), strokeWidth = 1.dp.toPx())
                val n = texts.measure("${revs / 1_000}", numeral)
                drawText(n, color, Offset(tick - n.size.width / 2f, 25.dp.toPx() - n.firstBaseline))
            }
        }
        val u = texts.measure(unit, small)
        drawText(u, YezdiColors.Muted, Offset(left.toPx(), size.height - u.lastBaseline))

        // Illuminated Falcon Yellow needle: starts at 28.dp (below top 27.dp) and glow stays within +/- 6.dp (< 8.dp).
        if (at != null) {
            val nx = x(at)
            val glowHalf = 6.dp.toPx()
            drawRect(
                Brush.horizontalGradient(
                    listOf(Color.Transparent, YezdiColors.Accent.copy(alpha = 0.32f), Color.Transparent),
                    nx - glowHalf,
                    nx + glowHalf,
                ),
                Offset(nx - glowHalf, 28.dp.toPx()),
                Size(glowHalf * 2f, 38.dp.toPx()),
            )
            // The dark edge keeps the needle razor-sharp over white and red fills.
            for ((color, w) in listOf(YezdiColors.Background to 8.dp.toPx(), YezdiColors.Accent to 4.5.dp.toPx())) {
                drawRect(color, Offset(nx - w / 2, 28.dp.toPx()), Size(w, 38.dp.toPx()))
            }
        }
    }
}

@Composable
private fun Speed(kmh: Double?, fromGps: Boolean, digits: Dp, modifier: Modifier) {
    val spoken = kmh?.let { stringResource(R.string.speed_spoken, number(it)) }
    // The gap keeps the digits clear of the strip's words when there is no other room.
    Row(modifier.fillMaxWidth().padding(top = 8.dp), Arrangement.End) {
        Text(
            number(kmh),
            Modifier
                .width(digits * SPEED_WIDTH)
                .requiredWidth(digits * (3 * DIGIT_WIDTH))
                .alignByBaseline()
                .semantics { if (spoken != null) contentDescription = spoken },
            color = if (kmh == null) YezdiColors.Muted else Color.White,
            textAlign = TextAlign.Right,
            softWrap = false,
            maxLines = 1,
            // A hair smaller than the field, so rounding can't push a digit over its edge.
            style = fixedStyle(digits * 0.99f).copy(
                fontFamily = InstrumentFont,
                lineHeight = DIGIT_HEIGHT.em,
                lineHeightStyle = LineHeightStyle(LineHeightStyle.Alignment.Center, LineHeightStyle.Trim.Both, LineHeightStyle.Mode.Tight),
            ),
        )
        // The note is above the unit, where it can't push the digits up when GPS takes over.
        Column(Modifier.width(UNIT_WIDTH).padding(start = UNIT_GAP).alignBy(LastBaseline)) {
            if (fromGps) Text(stringResource(if (kmh == null) R.string.speed_waiting_gps else R.string.speed_from_gps), style = fixedStyle(14.dp))
            Text(stringResource(R.string.unit_kmh), softWrap = false, fontWeight = FontWeight.SemiBold, style = fixedStyle(22.dp))
        }
    }
}

/** Always as high as the longest warning, so that nothing else moves when one comes or goes. */
@Composable
private fun WarningRoom(warning: RidingWarning?, size: Dp, left: Dp) {
    Box(Modifier.padding(top = 12.dp), contentAlignment = Alignment.BottomStart) {
        val longest = RidingWarning(stringResource(R.string.health_too_hot_riding), stop = true)
        Warning(longest, size, left, Modifier.alpha(0f).clearAndSetSemantics {})
        warning?.let { Warning(it, size, left) }
    }
}

@Composable
private fun Warning(warning: RidingWarning, size: Dp, left: Dp, modifier: Modifier = Modifier) {
    // Non-stop warnings pair crisp ivory text with deep dark amber-brown + aviation amber-orange borders for outdoor readability.
    Text(
        warning.text,
        modifier
            .fillMaxWidth()
            .background(if (warning.stop) YezdiColors.StopBg else YezdiColors.WarnBg)
            .drawBehind {
                if (!warning.stop) {
                    val rule = 2.dp.toPx()
                    drawRect(YezdiColors.Warn, Offset.Zero, Size(this.size.width, rule))
                    drawRect(YezdiColors.Warn, Offset(0f, this.size.height - rule), Size(this.size.width, rule))
                }
            }
            .padding(start = left, end = MARGIN, top = 10.dp, bottom = 10.dp),
        color = if (warning.stop) Color.White else YezdiColors.Text,
        fontWeight = FontWeight.Bold,
        style = fixedStyle(size).copy(lineBreak = LineBreak.Heading),
    )
}

@Composable
private fun Readings(readings: List<Reading>, size: Dp, modifier: Modifier) {
    Column(modifier) {
        for (r in readings) {
            HorizontalDivider(color = Color.White.copy(alpha = 0.08f))
            ReadingRow(r, Modifier.padding(vertical = 8.dp), size.fixed(), labelSize = (size * 0.65f).fixed())
        }
    }
}

/** Label on the left, number and unit on the right, all in the light text colour: grey disappears in the sun. */
@Composable
fun ReadingRow(r: Reading, modifier: Modifier = Modifier, size: TextUnit = 28.sp, labelSize: TextUnit = 18.sp) {
    Row(modifier.fillMaxWidth().semantics(mergeDescendants = true) {}) {
        Text(r.label, Modifier.weight(1f).alignByBaseline(), fontSize = labelSize, fontWeight = FontWeight.Medium, lineHeight = 1.2.em)
        Text(r.value, Modifier.alignByBaseline(), fontFamily = InstrumentFont, fontSize = size, lineHeight = 1.2.em)
        Text(
            r.unit, Modifier.widthIn(min = UNIT_WIDTH).padding(start = UNIT_GAP).alignByBaseline(),
            fontSize = labelSize * 0.92f, lineHeight = 1.2.em,
        )
    }
}

/** A text size that ignores the phone's font setting, for what is drawn to fit the screen. */
@Composable
private fun Dp.fixed(): TextUnit = with(LocalDensity.current) { toSp() }

@Composable
private fun fixedStyle(size: Dp) = TextStyle(fontSize = size.fixed(), lineHeight = 1.2.em)
