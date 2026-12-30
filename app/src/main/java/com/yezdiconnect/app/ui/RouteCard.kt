package com.yezdiconnect.app.ui

import android.net.Uri
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.yezdiconnect.app.R
import com.yezdiconnect.app.map.BikeRoute
import com.yezdiconnect.app.map.Place
import com.yezdiconnect.app.map.Plan
import com.yezdiconnect.app.map.RoutePlanner
import com.yezdiconnect.app.map.SavedTrips
import com.yezdiconnect.app.map.Trip
import com.yezdiconnect.app.map.googleMapsAlong

/** As many stops on the way as Google Maps takes from another app. */
private const val GOOGLE_MAPS_STOPS = 9

/** The ways to a destination: the rider's kind of way is already chosen, one tap starts Google Maps. */
@Composable
fun RouteCard(plan: Plan, planner: RoutePlanner, saved: SavedTrips, onStart: (Uri) -> Unit, modifier: Modifier = Modifier) {
    SurfaceCard(modifier) {
        when (plan) {
            is Plan.Searching -> Header(stringResource(R.string.route_searching, plan.text), null, planner::close, busy = true)
            is Plan.Failed -> {
                Header(plan.text, stringResource(plan.problem.text), planner::close)
                SecondaryButton(
                    stringResource(R.string.route_open_anyway),
                    onClick = { onStart(plan.link) },
                    Modifier.padding(top = 14.dp),
                )
            }
            is Plan.Ready -> {
                val goal = plan.stops.last().label
                Header(plan.place?.name ?: plan.text, plan.place?.address ?: goal.takeIf { it != plan.text }, planner::close)
                OtherPlaces(plan, planner::goTo)
                StopsOnTheWay(plan, planner::removeStop)
                plan.problem?.let { NoticeBox(stringResource(it.text), Modifier.padding(vertical = 8.dp)) }
                Column(Modifier.selectableGroup()) {
                    if (plan.fastest === plan.saver) {
                        Way(plan, plan.fastest, if (plan.saver.savesFuel) R.string.route_both else R.string.route_only, onPick = null)
                    } else {
                        Way(plan, plan.fastest, R.string.route_fastest) { planner.prefer(saveFuel = false) }
                        HorizontalDivider(color = YezdiColors.Outline)
                        Way(plan, plan.saver, if (plan.saver.savesFuel) R.string.route_saver else R.string.route_shortest) { planner.prefer(saveFuel = true) }
                    }
                }
                if (plan.chosen.savesFuel && plan.chosen !== plan.fastest) Detail(stringResource(R.string.route_saver_hint))
                PrimaryButton(
                    stringResource(R.string.route_start),
                    onClick = { onStart(googleMapsAlong(plan.stops)) },
                    Modifier.padding(top = 8.dp),
                )
                TripButtons(plan, saved, planner)
                for (warning in plan.chosen.warnings) Detail(warning)
            }
        }
    }
}

/** The title of a card that can be closed. */
@Composable
fun Header(title: String, detail: String?, onClose: () -> Unit, busy: Boolean = false) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        if (busy) CircularProgressIndicator(Modifier.padding(end = 14.dp).size(22.dp), color = YezdiColors.Accent, strokeWidth = 2.dp)
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleMedium, maxLines = 2)
            if (detail != null) Detail(detail)
        }
        IconButton(onClose, Modifier.offset(x = 12.dp)) { Icon(painterResource(R.drawable.ic_close), stringResource(R.string.close), tint = YezdiColors.Muted) }
    }
}

@Composable
private fun OtherPlaces(plan: Plan.Ready, onPick: (Place) -> Unit) {
    if (plan.otherPlaces.isEmpty()) return
    var open by remember(plan.place) { mutableStateOf(false) }
    if (open) {
        HorizontalDivider(color = YezdiColors.Outline)
        Places(plan.otherPlaces, onPick)
    } else {
        LinkButton(stringResource(R.string.route_other_place), Modifier.offset(x = (-12).dp)) { open = true }
    }
}

/** Places to pick from, each one tap away. */
@Composable
fun Places(places: List<Place>, onPick: (Place) -> Unit) {
    places.forEachIndexed { i, place ->
        if (i > 0) HorizontalDivider(color = YezdiColors.Outline)
        Row(
            Modifier.fillMaxWidth().selectable(selected = false, role = Role.Button) { onPick(place) }.padding(vertical = 10.dp),
            Arrangement.spacedBy(12.dp), Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(place.name, style = MaterialTheme.typography.bodyLarge, color = YezdiColors.Text)
                if (place.address.isNotEmpty()) Detail(place.address)
            }
            place.meters?.let { Detail(formatKm(it.toDouble())) }
        }
    }
}

@Composable
private fun StopsOnTheWay(plan: Plan.Ready, onRemove: (Int) -> Unit) {
    plan.stops.dropLast(1).forEachIndexed { index, stop ->
        HorizontalDivider(color = YezdiColors.Outline)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f).padding(vertical = 8.dp)) {
                Text(stringResource(R.string.route_via, stop.label), style = MaterialTheme.typography.bodyLarge)
                // Shows whether Google found the right one.
                plan.found[stop.placeId]?.let { Detail(if (it.address.startsWith(it.name)) it.address else "${it.name}, ${it.address}") }
            }
            IconButton({ onRemove(index) }, Modifier.offset(x = 12.dp)) {
                Icon(painterResource(R.drawable.ic_close), stringResource(R.string.route_remove_stop, stop.label), tint = YezdiColors.Muted)
            }
        }
    }
}

/** To add a stop, and to save the trip. */
@Composable
private fun TripButtons(plan: Plan.Ready, saved: SavedTrips, planner: RoutePlanner) {
    val trips by saved.trips.collectAsStateWithLifecycle()
    val same = trips.find { it.stops == plan.stops }
    var adding by rememberSaveable { mutableStateOf(false) }
    var naming by rememberSaveable { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
        // Places for the search field would hide this card, and its dialogs.
        if (plan.stops.size <= GOOGLE_MAPS_STOPS) LinkButton(stringResource(R.string.route_add_stop), Modifier.offset(x = (-12).dp)) {
            planner.typed("")
            adding = true
        }
        if (same == null) LinkButton(stringResource(R.string.save), Modifier.offset(x = 12.dp)) {
            planner.typed("")
            naming = true
        }
        else Detail(stringResource(R.string.route_saved, same.name))
    }
    if (adding) {
        val suggestions by planner.suggestions.collectAsStateWithLifecycle()
        AskDialog(
            stringResource(R.string.route_add_stop), stringResource(R.string.route_stop_label), stringResource(R.string.route_add),
            onType = { planner.typed(it, forStop = true) },
            below = {
                Places(suggestions.places) {
                    adding = false
                    planner.addStop(it)
                }
            },
            onDismiss = {
                adding = false
                planner.typed("")
            },
        ) {
            adding = false
            planner.addStop(it)
        }
    }
    if (naming) {
        AskDialog(
            stringResource(R.string.route_save_title), stringResource(R.string.route_save_label), stringResource(R.string.save), plan.text,
            hint = { name -> trips.find { it.name.equals(name, ignoreCase = true) }?.let { stringResource(R.string.route_save_replaces, it.name) } },
            onDismiss = { naming = false },
        ) {
            naming = false
            saved.save(Trip(it, plan.stops))
        }
    }
}

@Composable
private fun LinkButton(text: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    TextButton(onClick, modifier) { Text(text, style = MaterialTheme.typography.labelLarge, color = YezdiColors.Accent) }
}

/** Asks for one line; typing replaces the one from [before], and [below] the field there is room for more. A dialog, because the keyboard would cover a field in the card. */
@Composable
private fun AskDialog(
    title: String, label: String, button: String, before: String = "", hint: @Composable (String) -> String? = { null },
    onType: (String) -> Unit = {}, below: @Composable () -> Unit = {}, onDismiss: () -> Unit, onDone: (String) -> Unit,
) {
    var text by rememberSaveable(stateSaver = TextFieldValue.Saver) { mutableStateOf(TextFieldValue(before, TextRange(0, before.length))) }
    val answer = text.text.trim()
    val field = remember { FocusRequester() }
    LaunchedEffect(Unit) { field.requestFocus() }
    AlertDialog(
        onDismissRequest = onDismiss,
        // Its own width, like the fuel dialog: at Android's default width, a dialog with a text field never stops measuring itself in the tests.
        modifier = Modifier.padding(horizontal = 24.dp),
        properties = DialogProperties(usePlatformDefaultWidth = false),
        containerColor = YezdiColors.Surface,
        title = { Text(title) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                OutlinedTextField(
                    text,
                    {
                        if (it.text != text.text) onType(it.text) // moving the cursor isn't typing
                        text = it
                    },
                    Modifier.fillMaxWidth().focusRequester(field),
                    label = { Text(label) },
                    singleLine = true,
                    supportingText = hint(answer)?.let { { Text(it, color = YezdiColors.Warn) } },
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { if (answer.isNotEmpty()) onDone(answer) }),
                )
                below()
            }
        },
        confirmButton = {
            TextButton({ onDone(answer) }, enabled = answer.isNotEmpty()) {
                Text(button, color = if (answer.isNotEmpty()) YezdiColors.Accent else YezdiColors.Muted)
            }
        },
        dismissButton = { TextButton(onDismiss) { Text(stringResource(R.string.cancel), color = YezdiColors.Muted) } },
    )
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
            if (costs.isNotEmpty()) Detail(costs.joinToString(", "))
        }
        Column(horizontalAlignment = Alignment.End) {
            Text(formatDuration(route.seconds * 1000L), style = MaterialTheme.typography.titleLarge)
            Detail(formatKm(route.meters.toDouble()))
        }
    }
}
