package com.yezdiconnect.app.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.yezdiconnect.app.R
import com.yezdiconnect.app.obd.BikeCheck
import com.yezdiconnect.app.obd.Dtc
import com.yezdiconnect.app.obd.FaultCodes
import com.yezdiconnect.app.obd.Level
import com.yezdiconnect.app.obd.ObdLive
import com.yezdiconnect.app.obd.ObdPid
import com.yezdiconnect.app.obd.Scale
import com.yezdiconnect.app.obd.Verdict

/** "Is my bike OK?": the verdict, any fault codes, and battery and engine against their normal range. */
@Composable
fun CheckUp(live: ObdLive?, codes: FaultCodes, showRanges: Boolean, onRead: () -> Unit) {
    val verdict = BikeCheck.verdict(live, codes)
    val lamp = when (verdict) {
        Verdict.Fine -> YezdiColors.Ok
        Verdict.EngineTooHot -> YezdiColors.Stop
        Verdict.Checking, Verdict.NotChecked -> null
        else -> YezdiColors.Warn
    }
    Headline(headlineFor(verdict), lamp, explanation(verdict, live, codes), busy = verdict == Verdict.Checking)
    CodeList((codes as? FaultCodes.Read)?.codes.orEmpty())

    val read = stringResource(R.string.health_read)
    val gap = Modifier.padding(top = 20.dp)
    if (verdict == Verdict.NotChecked || verdict is Verdict.CheckFailed) PrimaryButton(read, onRead, gap)
    else SecondaryButton(read, onRead, gap, enabled = codes != FaultCodes.Reading)

    if (showRanges) {
        val running = BikeCheck.isRunning(live)
        live?.volts?.let { BatteryRange(it, running) }
        live?.values?.get(ObdPid.COOLANT_TEMP)?.let { EngineRange(it, running, old = live.stale) }
    }
}

/** The last saved result, for when no adapter is connected. */
@Composable
fun LastCheck(codes: FaultCodes) {
    if (codes !is FaultCodes.Read) return
    val at = dateInText(codes.at)
    // Without readings, only the codes can say something.
    val verdict = BikeCheck.verdict(live = null, codes)
    val text = if (verdict == Verdict.Fine) stringResource(R.string.health_last_none, at) else stringResource(R.string.health_last, at, headlineFor(verdict))
    Sentence(text, Modifier.padding(top = 16.dp))
    CodeList(codes.codes)
}

/**
 * The most important words on the parked view, with a warning lamp in front. A null [lamp] is an unlit one: nothing is
 * known. While the app is [busy] finding out, the lamp turns into a progress ring.
 */
@Composable
fun Headline(text: String, lamp: Color?, explanation: String?, busy: Boolean = false) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        val size = Modifier.size(14.dp)
        when {
            busy -> CircularProgressIndicator(size, color = YezdiColors.Text, strokeWidth = 2.dp, trackColor = YezdiColors.Outline)
            lamp == null -> Box(size.border(2.dp, YezdiColors.Muted, CircleShape))
            else -> Box(size.background(lamp, CircleShape))
        }
        Text(text, Modifier.padding(start = 12.dp).semantics { heading() }, style = MaterialTheme.typography.headlineLarge)
    }
    if (explanation != null) Sentence(explanation, Modifier.padding(top = 8.dp))
}

/** Broken into lines of about the same length, so that no word ends up alone. */
@Composable
private fun Sentence(text: String, modifier: Modifier) =
    Text(text, modifier, style = MaterialTheme.typography.bodyLarge.copy(lineBreak = LineBreak.Heading))

/** With spaces that keep the date on one line. */
private fun dateInText(time: Long) = formatDateTime(time).replace(' ', '\u00A0')

@Composable
fun headlineFor(verdict: Verdict): String = when (verdict) {
    Verdict.EngineTooHot -> stringResource(R.string.health_too_hot)
    is Verdict.Faults -> pluralStringResource(R.plurals.health_faults, verdict.count, verdict.count)
    Verdict.EngineHot -> stringResource(R.string.health_hot)
    is Verdict.Battery -> stringResource(
        when {
            verdict.level != Level.Low -> R.string.health_battery_high
            verdict.running -> R.string.health_not_charging
            else -> R.string.health_battery_low
        },
    )
    is Verdict.Watching -> pluralStringResource(R.plurals.health_watching, verdict.count, verdict.count)
    Verdict.NoAnswer -> stringResource(R.string.health_no_answer)
    Verdict.Checking -> stringResource(R.string.health_checking)
    is Verdict.CheckFailed -> stringResource(R.string.health_failed)
    Verdict.NotChecked -> stringResource(R.string.health_not_checked)
    Verdict.Fine -> stringResource(R.string.health_ok)
}

@Composable
private fun explanation(verdict: Verdict, live: ObdLive?, codes: FaultCodes): String? {
    val checked = (codes as? FaultCodes.Read)?.let { dateInText(it.at) }.orEmpty()
    val volts = live?.volts?.let { number(it, 1) }.orEmpty()
    return when (verdict) {
        Verdict.EngineTooHot -> stringResource(R.string.health_too_hot_body)
        is Verdict.Faults -> stringResource(R.string.health_faults_body, checked)
        Verdict.EngineHot -> stringResource(R.string.health_hot_body)
        is Verdict.Battery -> stringResource(
            when {
                verdict.level != Level.Low -> R.string.health_battery_high_body
                verdict.running -> R.string.health_not_charging_body
                else -> R.string.health_battery_low_body
            },
            volts,
        )
        is Verdict.Watching -> stringResource(R.string.health_watching_body)
        Verdict.NoAnswer -> stringResource(R.string.health_no_answer_body)
        Verdict.Checking -> null
        is Verdict.CheckFailed -> verdict.message
        Verdict.NotChecked -> stringResource(R.string.health_not_checked_body)
        Verdict.Fine -> stringResource(R.string.health_ok_body, checked)
    }
}

@Composable
private fun CodeList(codes: List<Dtc>) {
    codes.forEachIndexed { i, dtc ->
        if (i > 0) HorizontalDivider(color = YezdiColors.Outline)
        Column(Modifier.padding(top = if (i == 0) 20.dp else 12.dp, bottom = 12.dp).semantics(mergeDescendants = true) {}) {
            Row {
                Text(dtc.code, Modifier.weight(1f).alignByBaseline(), fontFamily = InstrumentFont, fontSize = 22.sp)
                if (dtc.pending) Text(stringResource(R.string.health_pending), Modifier.alignByBaseline(), style = MaterialTheme.typography.bodyLarge, color = YezdiColors.Warn)
            }
            Text(dtc.description, style = MaterialTheme.typography.bodyLarge, color = YezdiColors.Muted)
        }
    }
}

@Composable
private fun BatteryRange(volts: Double, running: Boolean) {
    val (words, color) = when (BikeCheck.battery(volts, running)) {
        Level.Low -> (if (running) R.string.range_battery_not_charging else R.string.range_battery_low) to YezdiColors.Warn
        Level.Normal -> (if (running) R.string.range_battery_running else R.string.range_battery_off) to null
        else -> R.string.range_battery_high to YezdiColors.Warn
    }
    RangeRow(Reading(stringResource(R.string.stat_battery), number(volts, 1), "V"), volts, BikeCheck.batteryScale(running), stringResource(words), color)
}

/** An [old] value is shown, but not judged. */
@Composable
private fun EngineRange(celsius: Double, running: Boolean, old: Boolean) {
    val (words, color) = if (old) R.string.range_old to null else when (BikeCheck.engine(celsius)) {
        Level.Low -> (if (running) R.string.range_engine_warming else R.string.range_engine_cold) to null
        Level.Normal -> R.string.range_engine_normal to null
        Level.High -> R.string.range_engine_hot to YezdiColors.Warn
        Level.TooHigh -> R.string.range_engine_too_hot to YezdiColors.Stop
    }
    RangeRow(Reading(stringResource(R.string.stat_engine), number(celsius), "°C"), celsius, BikeCheck.engineScale, stringResource(words), color)
}

/** A reading, a dot at its place on the scale, and what that means. [color] only when something is wrong. */
@Composable
private fun RangeRow(reading: Reading, value: Double, scale: Scale, words: String, color: Color?) {
    Column(Modifier.padding(top = 24.dp).semantics(mergeDescendants = true) {}) {
        ReadingRow(reading)
        Canvas(Modifier.fillMaxWidth().padding(vertical = 8.dp).height(12.dp)) {
            fun line(from: Double, to: Double, height: Dp, color: Color) {
                val start = scale.at(from) * size.width
                drawRect(color, Offset(start, center.y - height.toPx() / 2), Size(scale.at(to) * size.width - start, height.toPx()))
            }
            line(scale.from, scale.to, 2.dp, YezdiColors.Outline)
            line(scale.normalFrom, scale.normalTo, 8.dp, YezdiColors.Muted.copy(alpha = 0.45f).compositeOver(YezdiColors.Background))
            val radius = 5.dp.toPx()
            drawCircle(color ?: YezdiColors.Text, radius, Offset(radius + scale.at(value) * (size.width - 2 * radius), center.y))
        }
        Text(words, style = MaterialTheme.typography.bodyMedium, color = color ?: YezdiColors.Muted)
    }
}
