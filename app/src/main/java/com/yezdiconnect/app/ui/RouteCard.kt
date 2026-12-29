package com.yezdiconnect.app.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.yezdiconnect.app.R
import com.yezdiconnect.app.map.BikeRoute
import com.yezdiconnect.app.map.Place
import com.yezdiconnect.app.map.Plan
import com.yezdiconnect.app.map.RoutePlanner

/** The ways to a destination: the rider's kind of way is already chosen, one tap starts Google Maps. */
@Composable
fun RouteCard(plan: Plan, planner: RoutePlanner, onStart: (String) -> Unit, modifier: Modifier = Modifier) {
    SurfaceCard(modifier) {
        when (plan) {
            is Plan.Searching -> Header(stringResource(R.string.route_searching, plan.text), null, planner::close, busy = true)
            is Plan.Failed -> {
                Header(plan.text, stringResource(plan.problem.text), planner::close)
                SecondaryButton(stringResource(R.string.route_open_anyway), onClick = { onStart(plan.text) }, Modifier.padding(top = 14.dp))
            }
            is Plan.Ready -> {
                Header(plan.place.name, plan.place.address, planner::close)
                OtherPlaces(plan, planner::goTo)
                Column(Modifier.selectableGroup()) {
                    if (plan.fastest === plan.saver) {
                        Way(plan, plan.fastest, if (plan.saver.savesFuel) R.string.route_both else R.string.route_only, onPick = null)
                    } else {
                        Way(plan, plan.fastest, R.string.route_fastest) { planner.prefer(saveFuel = false) }
                        HorizontalDivider(color = YezdiColors.Outline)
                        Way(plan, plan.saver, if (plan.saver.savesFuel) R.string.route_saver else R.string.route_shortest) { planner.prefer(saveFuel = true) }
                    }
                }
                if (plan.chosen.savesFuel && plan.chosen !== plan.fastest) Small(stringResource(R.string.route_saver_hint))
                // The full address, so that Google Maps finds the same place.
                PrimaryButton(
                    stringResource(R.string.route_start),
                    onClick = {
                        onStart("${plan.place.name}, ${plan.place.address}")
                        planner.close()
                    },
                    Modifier.padding(vertical = 8.dp),
                )
                for (warning in plan.chosen.warnings) Small(warning)
            }
        }
    }
}

@Composable
private fun Header(title: String, detail: String?, onClose: () -> Unit, busy: Boolean = false) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        if (busy) CircularProgressIndicator(Modifier.padding(end = 14.dp).size(22.dp), color = YezdiColors.Accent, strokeWidth = 2.dp)
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleMedium, maxLines = 2)
            if (detail != null) Text(detail, style = MaterialTheme.typography.bodySmall, color = YezdiColors.Muted)
        }
        IconButton(onClose, Modifier.offset(x = 12.dp)) { Icon(painterResource(R.drawable.ic_close), stringResource(R.string.close), tint = YezdiColors.Muted) }
    }
}

@Composable
private fun OtherPlaces(plan: Plan.Ready, onPick: (Place) -> Unit) {
    if (plan.otherPlaces.isEmpty()) return
    var open by remember(plan.place) { mutableStateOf(false) }
    if (open) {
        for (place in plan.otherPlaces) {
            HorizontalDivider(color = YezdiColors.Outline)
            Column(Modifier.fillMaxWidth().selectable(selected = false, role = Role.Button) { onPick(place) }.padding(vertical = 10.dp)) {
                Text(place.name, style = MaterialTheme.typography.bodyLarge)
                Small(place.address)
            }
        }
    } else {
        TextButton(onClick = { open = true }, Modifier.offset(x = (-12).dp)) {
            Text(stringResource(R.string.route_other_place), style = MaterialTheme.typography.labelLarge, color = YezdiColors.Accent)
        }
    }
}

/** One way: time and distance on the right, what it costs in traffic and fuel below its name. Without [onPick] it is the only one. */
@Composable
private fun Way(plan: Plan.Ready, route: BikeRoute, name: Int, onPick: (() -> Unit)?) {
    val row = if (onPick == null) Modifier else Modifier.selectable(plan.chosen === route, role = Role.RadioButton, onClick = onPick)
    Row(row.fillMaxWidth().padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        if (onPick != null) {
            RadioButton(
                plan.chosen === route, onClick = null, Modifier.padding(end = 12.dp),
                colors = RadioButtonDefaults.colors(selectedColor = YezdiColors.Accent, unselectedColor = YezdiColors.Muted),
            )
        }
        Column(Modifier.weight(1f)) {
            Text(stringResource(name), style = MaterialTheme.typography.titleMedium)
            val costs = listOfNotNull(
                route.trafficSeconds.takeIf { it >= 60 }?.let { stringResource(R.string.route_in_traffic, formatDuration(it * 1000L)) },
                plan.litres(route)?.let { stringResource(R.string.route_litres, number(it, if (it < 1) 2 else 1)) },
            )
            if (costs.isNotEmpty()) Small(costs.joinToString(", "))
        }
        Column(horizontalAlignment = Alignment.End) {
            Text(formatDuration(route.seconds * 1000L), style = MaterialTheme.typography.titleLarge)
            Small(formatKm(route.meters.toDouble()))
        }
    }
}

@Composable
private fun Small(text: String) = Text(text, style = MaterialTheme.typography.bodySmall, color = YezdiColors.Muted)
