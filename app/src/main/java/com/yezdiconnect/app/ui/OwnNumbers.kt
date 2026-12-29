package com.yezdiconnect.app.ui

import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.yezdiconnect.app.R
import com.yezdiconnect.app.dash.BikeLive
import com.yezdiconnect.app.dash.DashState
import com.yezdiconnect.app.dash.Lamp
import kotlin.math.floor

/** What the [bike] says about itself over its own Bluetooth, or what is still missing for that. [onAllow] asks for the permission, if it is. */
@Composable
fun OwnNumbers(bike: BikeLive?, state: DashState, riding: Boolean, onAllow: (() -> Unit)?) {
    val context = LocalContext.current
    val notConnected = stringResource(R.string.obd_not_connected)
    val button = Modifier.padding(top = 20.dp)
    when {
        bike != null -> {
            // The bike has none of its slow values yet, or all of them.
            val waiting = bike.fuelBars == null && bike.volts == null
            if (bike.stale) Headline(stringResource(R.string.health_no_answer), YezdiColors.Warn, stringResource(R.string.health_no_answer_body))
            else Headline(stringResource(R.string.own_connected), YezdiColors.Ok, if (waiting) stringResource(R.string.own_waiting) else null)
            Numbers(bike, riding)
        }
        onAllow != null -> {
            Headline(notConnected, lamp = null, stringResource(R.string.own_allow_body))
            PrimaryButton(stringResource(R.string.own_allow), onAllow, button)
        }
        state == DashState.NoBike -> {
            Headline(notConnected, lamp = null, stringResource(R.string.own_no_bike))
            PrimaryButton(stringResource(R.string.dash_open_bluetooth), { context.startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS)) }, button)
        }
        else -> Headline(stringResource(R.string.own_searching), lamp = null, stringResource(R.string.own_searching_body), busy = true)
    }
    if (bike == null && !riding) {
        Text(stringResource(R.string.obd_gps_hint), Modifier.padding(top = 16.dp), style = MaterialTheme.typography.bodyLarge, color = YezdiColors.Muted)
    }
}

@Composable
private fun Numbers(bike: BikeLive, riding: Boolean) {
    Column(Modifier.padding(top = 20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        // While riding, the view above has these.
        if (!riding) {
            ReadingRow(fuel(bike))
            ReadingRow(range(bike))
        }
        ReadingRow(Reading(stringResource(R.string.stat_bike_average), number(bike.kmPerLitre?.toDouble()), "km/l"))
        // Cut off, not rounded, like the one on the dash.
        ReadingRow(Reading(stringResource(R.string.stat_odometer), number(bike.odometerKm?.let(::floor)), "km"))
        ReadingRow(battery(bike))
    }
    val names = bike.lamps.orEmpty().map { stringResource(name(it)) }
    if (names.isEmpty() && !bike.allLampsKnown) return
    Text(
        if (names.isEmpty()) stringResource(R.string.own_no_lamps) else stringResource(R.string.own_lamps, names.joinToString()),
        Modifier.padding(top = 24.dp), style = MaterialTheme.typography.bodyLarge,
    )
    // shortcut: the app only names them, and doesn't judge the battery either. Both can be 100 seconds old, so that needs the engine's state from back then.
    if (names.isNotEmpty()) Text(stringResource(R.string.own_lamps_hint), style = MaterialTheme.typography.bodyMedium, color = YezdiColors.Muted)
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
