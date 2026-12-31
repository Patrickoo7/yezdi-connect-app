package com.yezdiconnect.app.ui

import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Spacer
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.keepScreenOn
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.yezdiconnect.app.R
import com.yezdiconnect.app.YezdiApp
import com.yezdiconnect.app.ble.DeviceScanner
import com.yezdiconnect.app.dash.BikeLive
import com.yezdiconnect.app.dash.DashState
import com.yezdiconnect.app.dash.Lamp
import com.yezdiconnect.app.dash.Watcher
import com.yezdiconnect.app.diag.DiagReport
import com.yezdiconnect.app.obd.BikeCheck
import com.yezdiconnect.app.obd.FaultCodes
import com.yezdiconnect.app.obd.FillUpEntry
import com.yezdiconnect.app.obd.FuelEconomy
import com.yezdiconnect.app.obd.ObdAdapters
import com.yezdiconnect.app.obd.ObdLive
import com.yezdiconnect.app.obd.ObdPid
import com.yezdiconnect.app.obd.ObdState
import com.yezdiconnect.app.obd.Verdict
import com.yezdiconnect.app.rides.FillUp
import com.yezdiconnect.app.rides.LiveRide
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** While riding, the riding panel fills the screen and the check-up is below it. Otherwise the check-up comes first. */
@Composable
fun BikeScreen(app: YezdiApp, onOpenRecorder: () -> Unit = {}) {
    val context = LocalContext.current
    val state by app.obd.state.collectAsStateWithLifecycle()
    val adapter by app.obd.live.collectAsStateWithLifecycle()
    val dash by app.dash.state.collectAsStateWithLifecycle()
    val bike by app.dash.live.collectAsStateWithLifecycle()
    // An adapter asks the engine computer itself, several times a second. While it is silent, the bike may still tell its speed and revs.
    val own = bike?.asObd()
    val live = adapter ?: own
    val moving = listOfNotNull(adapter, own).firstOrNull { !it.stale } ?: live
    val codes by app.obd.faultCodes.collectAsStateWithLifecycle()
    val ride by app.rideRecorder.live.collectAsStateWithLifecycle()
    var showPicker by remember { mutableStateOf(false) }
    var showGuide by remember { mutableStateOf(false) }
    var allowed by remember { mutableStateOf(Permissions.hasBluetooth(context)) }
    LifecycleResumeEffect(Unit) {
        allowed = Permissions.hasBluetooth(context)
        app.dash.watch(Watcher.BikeTab, true)
        onPauseOrDispose { app.dash.watch(Watcher.BikeTab, false) }
    }
    val allow = withBluetooth { allowed = true }
    // The engine runs or the bike moves. One late reply must not end the riding view, so silence only does so after 5 s.
    val active = BikeCheck.isRiding(moving, recording = false)
    val silent = moving?.stale == true
    var wasActive by remember { mutableStateOf(false) }
    LaunchedEffect(active, silent) {
        if (silent) delay(5_000)
        wasActive = active
    }
    val riding = ride != null || active || silent && wasActive

    // A phone mounted on the handlebar shouldn't go dark.
    val awake = if (riding || state is ObdState.Connected) Modifier.keepScreenOn() else Modifier

    BoxWithConstraints(Modifier.fillMaxSize().then(awake)) {
        val visible = maxHeight
        // Back at the top whenever the view switches, so the riding view is there without a tap.
        val scroll = rememberSaveable(riding, saver = ScrollState.Saver) { ScrollState(0) }
        Column(Modifier.fillMaxSize().verticalScroll(scroll), horizontalAlignment = Alignment.CenterHorizontally) {
            if (riding) RidingView(state, live, moving, bike, ride, Modifier.fillMaxWidth().heightIn(min = visible))
            Column(Modifier.windowInsetsPadding(sideInsets()).widthIn(max = 600.dp).padding(horizontal = 16.dp, vertical = 24.dp)) {
                if (bike != null || state == ObdState.Idle) OwnNumbers(bike, dash, riding, onAllow = allow.takeUnless { allowed })
                val withAdapter = @Composable {
                    when (val s = state) {
                        ObdState.Idle -> {}
                        is ObdState.Connecting -> Connecting(s, onCancel = app.obd::disconnect)
                        is ObdState.Connected -> CheckUp(adapter, codes, showRanges = !riding, onRead = app.obd::readFaultCodes)
                        is ObdState.Failed -> AdapterFailed(app, s, codes, riding, onFind = { showPicker = true }, onHelp = { showGuide = true })
                    }
                }
                // Without the bike's own numbers, the adapter's check-up is what the rider came for.
                if (bike != null && state != ObdState.Idle) Section(stringResource(R.string.section_codes)) { withAdapter() } else withAdapter()
                Fuel(app)
                LastRide(app)
                if (state == ObdState.Idle) AdapterForCodes(app, codes, onFind = { showPicker = true }, onHelp = { showGuide = true })
                (state as? ObdState.Connected)?.let { Adapter(it, adapter, onDisconnect = app.obd::disconnect) }
                Section(stringResource(R.string.section_bike_bluetooth)) {
                    Dash(app, bikeFound = dash != DashState.NoBike)
                    // Without an adapter in use, the top of the tab says so.
                    if (dash == DashState.NoBike && state != ObdState.Idle) Text(stringResource(R.string.own_no_bike), Modifier.padding(top = 16.dp))
                    SecondaryButton(stringResource(R.string.rec_open), onOpenRecorder, Modifier.padding(top = 16.dp))
                }
            }
        }
    }

    if (showPicker) AdapterPicker(app, onDismiss = { showPicker = false })
    if (showGuide) ObdGuideSheet(onDismiss = { showGuide = false })
}

/** Google Maps' turns on the bike's dash: how it works, and the test for its arrows. */
@Composable
private fun Dash(app: YezdiApp, bikeFound: Boolean) {
    var testing by rememberSaveable { mutableStateOf(false) }
    Text(stringResource(R.string.dash_how), style = MaterialTheme.typography.bodyMedium, color = YezdiColors.Muted)
    if (bikeFound) SecondaryButton(stringResource(R.string.dash_test), { testing = true }, Modifier.padding(top = 16.dp))
    if (testing) ArrowTestSheet(app, onDismiss = { testing = false })
}

/** Speed and revs from the bike's own Bluetooth, in the form of an adapter's. */
private fun BikeLive.asObd() = ObdLive(
    listOfNotNull(speedKmh?.let { ObdPid.SPEED to it.toDouble() }, rpm?.let { ObdPid.RPM to it.toDouble() }).toMap(),
    batteryVolts = null, fuelRate = null, tripKm = 0.0, tripLitres = 0.0, stale = stale,
)

@Composable
private fun RidingView(state: ObdState, live: ObdLive?, moving: ObdLive?, bike: BikeLive?, ride: LiveRide?, modifier: Modifier) {
    // The clock goes on while GPS is silent.
    val now by produceState(System.currentTimeMillis()) {
        while (true) {
            value = System.currentTimeMillis()
            delay(10_000)
        }
    }
    // Every start pulls the voltage down for a few seconds, so a battery problem has to last before it is worth a look.
    val battery = BikeCheck.batteryProblem(live)
    var batteryLasts by rememberSaveable(battery?.running) { mutableStateOf(false) }
    LaunchedEffect(battery?.running) {
        if (battery != null) {
            delay(10_000)
            batteryLasts = true
        }
    }
    val verdict = BikeCheck.ridingWarning(live, batteryLasts).takeUnless { it == Verdict.NoAnswer && moving?.stale == false }
    // With the engine off, the lamps only show that they work.
    // shortcut: the heat lamp is named below, but it isn't a red warning; make it one when a ride has shown that its byte is the lamp.
    val lamps = bike?.lamps.orEmpty().takeIf { BikeCheck.isRunning(moving) }.orEmpty()
    val warning = when {
        verdict == Verdict.EngineTooHot -> RidingWarning(stringResource(R.string.health_too_hot_riding), stop = true)
        verdict != null -> RidingWarning(headlineFor(verdict), stop = false)
        Lamp.Fuel in lamps -> RidingWarning(stringResource(R.string.own_low_fuel), stop = false)
        ride != null && state is ObdState.Failed -> RidingWarning(stringResource(R.string.banner_obd_failed), stop = false)
        else -> null
    }
    val given = live?.values.orEmpty()
    val readings = buildList {
        // An old reading keeps its row, with a dash, so that one late reply moves nothing.
        if (ObdPid.COOLANT_TEMP in given) add(Reading(stringResource(R.string.stat_engine), number(BikeCheck.fresh(live, ObdPid.COOLANT_TEMP)), "°C"))
        if (bike != null) {
            if (bike.tellsGear) add(Reading(stringResource(R.string.stat_gear), bike.gear?.let { if (it == 0) "N" else "$it" } ?: "–", ""))
            add(fuel(bike))
            add(range(bike))
        }
        val adapterHasVolts = live?.volts != null || ObdPid.MODULE_VOLTAGE in given
        if (adapterHasVolts) add(Reading(stringResource(R.string.stat_battery), number(live?.volts, 1), "V"))
        live?.tripKmPerLitre?.let { add(Reading(stringResource(R.string.stat_trip_economy), number(it), "km/l")) }
        ride?.let {
            add(distance(it.distanceMeters))
            if (live == null) {
                add(duration(now - it.startedAt))
                add(Reading(stringResource(R.string.stat_max_speed), number(it.maxSpeedKmh), "km/h"))
            }
        }
        if (bike != null && !adapterHasVolts) add(battery(bike))
    }.take(4) // more would push the warning or the speed off the screen
    RidingPanel(
        speedKmh = BikeCheck.speed(moving, ride?.speedKmh),
        rpm = BikeCheck.fresh(moving, ObdPid.RPM),
        hasRevs = ObdPid.RPM in moving?.values.orEmpty(),
        fromGps = ride != null && BikeCheck.fresh(moving, ObdPid.SPEED) == null,
        warning = warning,
        readings = readings,
        sideways = isSideways(),
        modifier = modifier,
    )
}

@Composable
private fun distance(meters: Double) = Reading(stringResource(R.string.stat_distance), number(meters / 1000, 1), "km")

@Composable
private fun duration(millis: Long): Reading {
    val minutes = millis / 60_000
    val label = stringResource(R.string.stat_time)
    return if (minutes < 60) Reading(label, "$minutes", "min") else Reading(label, "${minutes / 60}:${"${minutes % 60}".padStart(2, '0')}", "h")
}

// --- the adapter, when there is nothing to check yet ---

@Composable
private fun Connecting(state: ObdState.Connecting, onCancel: () -> Unit) {
    Headline(state.adapterName, lamp = null, state.step, busy = true)
    SecondaryButton(stringResource(R.string.cancel), onCancel, Modifier.padding(top = 20.dp))
}

@Composable
private fun AdapterFailed(app: YezdiApp, state: ObdState.Failed, codes: FaultCodes, riding: Boolean, onFind: () -> Unit, onHelp: () -> Unit) {
    val context = LocalContext.current
    val retry = withBluetooth(app.obd::retry)
    // While riding, the warning above already says that it isn't connected.
    Headline(if (riding) state.adapterName else stringResource(R.string.banner_obd_failed), YezdiColors.Warn, state.message)
    PrimaryButton(stringResource(R.string.obd_try_again), retry, Modifier.padding(top = 20.dp))
    QuietButton(stringResource(R.string.obd_ride_without), app.obd::disconnect)
    QuietButton(stringResource(R.string.obd_find_adapter), onFind)
    QuietButton(stringResource(R.string.obd_send_details), onClick = { DiagReport.share(context, app) })
    QuietButton(stringResource(R.string.guide_link), onHelp)
    LastCheck(codes)
}

/** Runs [action], after asking for the Bluetooth permission when it is missing. */
@Composable
private fun withBluetooth(action: () -> Unit): () -> Unit {
    val context = LocalContext.current
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        if (Permissions.hasBluetooth(context)) action()
    }
    return { if (Permissions.hasBluetooth(context)) action() else permission.launch(Permissions.bluetooth) }
}

/** Lists nearby/paired Bluetooth devices; tapping one connects to it as an OBD adapter. */
@Composable
private fun AdapterPicker(app: YezdiApp, onDismiss: () -> Unit) {
    DevicePicker(
        title = stringResource(R.string.obd_pick_title),
        scanningHint = stringResource(R.string.obd_scanning),
        idleHint = stringResource(R.string.obd_pick_hint),
        newScanner = { context ->
            DeviceScanner(context, pairedClassic = true, pairedLe = false, likely = { name, _ -> ObdAdapters.looksLikeObd(name) })
        },
        onPick = { app.obd.connect(it.device, it.ble) },
        onDismiss = onDismiss,
    )
}

// --- below the check-up ---

@Composable
private fun Section(title: String, content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.padding(top = 40.dp)) {
        Text(title, Modifier.padding(bottom = 8.dp).semantics { heading() }, style = MaterialTheme.typography.titleLarge)
        content()
    }
}

/** Only an adapter can ask the engine computer why its lamp is on. */
@Composable
private fun AdapterForCodes(app: YezdiApp, codes: FaultCodes, onFind: () -> Unit, onHelp: () -> Unit) {
    val saved = app.obd.savedAdapter
    val reconnect = withBluetooth(app.obd::reconnect)
    Section(stringResource(R.string.section_codes)) {
        Text(stringResource(R.string.codes_how), style = MaterialTheme.typography.bodyMedium, color = YezdiColors.Muted)
        val find = stringResource(R.string.obd_find_adapter)
        val first = Modifier.padding(top = 16.dp)
        if (saved == null) SecondaryButton(find, onFind, first) else SecondaryButton(stringResource(R.string.obd_reconnect, saved.name), reconnect, first)
        if (saved != null) QuietButton(find, onFind)
        QuietButton(stringResource(R.string.guide_link), onHelp)
        LastCheck(codes)
    }
}

@Composable
private fun Fuel(app: YezdiApp) {
    val dao = app.database.rides()
    val loaded by remember { dao.fillUps() }.collectAsStateWithLifecycle(initialValue = null)
    val fills = loaded.orEmpty()
    val economy = remember(fills) { FuelEconomy.fromFillUps(fills.map { FillUpEntry(it.odometerKm, it.litres, it.fullTank) }) }
    var adding by rememberSaveable { mutableStateOf(false) }
    var showAll by rememberSaveable { mutableStateOf(false) }
    var deleting by rememberSaveable { mutableStateOf<Long?>(null) }

    Section(stringResource(R.string.section_fuel)) {
        if (economy != null) {
            ReadingRow(Reading(stringResource(R.string.fuel_average), number(economy.average, 1), "km/l"), size = 44.sp)
            ReadingRow(Reading(stringResource(R.string.fuel_last_tank), number(economy.last, 1), "km/l"), Modifier.padding(top = 4.dp))
        } else {
            // Until the fill-ups are loaded, only its space is there: the page mustn't jump, or advise someone who has entries.
            val hidden = if (loaded == null) Modifier.alpha(0f).clearAndSetSemantics {} else Modifier
            Text(stringResource(R.string.fuel_how), hidden, style = MaterialTheme.typography.bodyMedium, color = YezdiColors.Muted)
        }
        SecondaryButton(stringResource(R.string.fuel_add), onClick = { adding = true }, Modifier.padding(top = 16.dp, bottom = if (fills.isEmpty()) 0.dp else 12.dp))
        val shown = if (showAll) fills else fills.take(3)
        shown.forEachIndexed { i, fill ->
            if (i > 0) HorizontalDivider(color = YezdiColors.Outline)
            // Only the newest, the one a mistyped odometer sits in: removing an older one would skew the average for good.
            FillUpRow(fill, onDelete = if (i == 0) ({ deleting = fill.id }) else null)
        }
        if (shown.size < fills.size) QuietButton(stringResource(R.string.fuel_show_all), onClick = { showAll = true })
    }

    if (adding) {
        FillUpDialog(lastOdometer = fills.firstOrNull()?.odometerKm, onDismiss = { adding = false }) { fill ->
            adding = false
            app.appScope.launch { dao.insertFillUp(fill) }
        }
    }
    fills.find { it.id == deleting }?.let { fill ->
        ConfirmDelete(
            stringResource(R.string.fuel_delete_title),
            stringResource(R.string.fuel_delete_body, number(fill.litres, 2), number(fill.odometerKm), formatDateTime(fill.time)),
            onDismiss = { deleting = null },
        ) { app.appScope.launch { dao.deleteFillUp(fill.id) } }
    }
}

/** One fuel stop. Its litres end on the same line as the readings above; the bin, or its space, is at the right edge. */
@Composable
private fun FillUpRow(fill: FillUp, onDelete: (() -> Unit)?) {
    Row(Modifier.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text("${number(fill.odometerKm)} km", style = MaterialTheme.typography.bodyLarge)
            Text(
                formatDateTime(fill.time) + if (fill.fullTank) "" else ", " + stringResource(R.string.fuel_partial),
                style = MaterialTheme.typography.bodySmall, color = YezdiColors.Muted,
            )
        }
        Text(number(fill.litres, 2), fontFamily = InstrumentFont, fontSize = 20.sp)
        Text("L", Modifier.widthIn(min = 20.dp).padding(start = 8.dp), style = MaterialTheme.typography.bodyLarge)
        if (onDelete == null) Spacer(Modifier.size(48.dp))
        else IconButton(onDelete, Modifier.offset(x = 12.dp)) {
            Icon(painterResource(R.drawable.ic_delete), stringResource(R.string.fuel_delete), tint = YezdiColors.Muted)
        }
    }
}

@Composable
private fun FillUpDialog(lastOdometer: Double?, onDismiss: () -> Unit, onSave: (FillUp) -> Unit) {
    var odometer by rememberSaveable { mutableStateOf("") }
    var litres by rememberSaveable { mutableStateOf("") }
    var full by rememberSaveable { mutableStateOf(true) }
    val odo = odometer.replace(',', '.').toDoubleOrNull()
    val lit = litres.replace(',', '.').toDoubleOrNull()
    val valid = odo != null && odo in 0.0..1_000_000.0 && lit != null && lit > 0 && lit < 50 && (lastOdometer == null || odo > lastOdometer)
    // No yellow here either: on this tab it is only for the needle and the main button.
    val fieldColors = OutlinedTextFieldDefaults.colors(
        focusedBorderColor = YezdiColors.Text, unfocusedBorderColor = YezdiColors.Muted, cursorColor = YezdiColors.Text,
        focusedLabelColor = YezdiColors.Text,
    )

    AlertDialog(
        onDismissRequest = onDismiss,
        // Its own width instead of the narrow default, so that the odometer hint has room.
        modifier = Modifier.padding(horizontal = 24.dp),
        properties = DialogProperties(usePlatformDefaultWidth = false),
        containerColor = YezdiColors.Surface,
        title = { Text(stringResource(R.string.fuel_add)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    odometer, { odometer = it }, Modifier.fillMaxWidth(),
                    label = { Text(stringResource(R.string.fuel_odometer)) },
                    singleLine = true, colors = fieldColors,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    supportingText = lastOdometer?.let { { Text(stringResource(R.string.fuel_odometer_last, number(it))) } },
                )
                OutlinedTextField(
                    litres, { litres = it }, Modifier.fillMaxWidth(),
                    label = { Text(stringResource(R.string.fuel_litres)) },
                    singleLine = true, colors = fieldColors,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                )
                Row(Modifier.clickable { full = !full }, verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(full, { full = it }, colors = CheckboxDefaults.colors(checkedColor = YezdiColors.Text))
                    Text(stringResource(R.string.fuel_full_tank))
                }
            }
        },
        confirmButton = {
            TextButton(enabled = valid, onClick = {
                onSave(FillUp(time = System.currentTimeMillis(), odometerKm = odo!!, litres = lit!!, fullTank = full))
            }) { Text(stringResource(R.string.save), color = if (valid) YezdiColors.Accent else YezdiColors.Muted) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel), color = YezdiColors.Muted) } },
    )
}

@Composable
private fun LastRide(app: YezdiApp) {
    val rides by remember { app.database.rides().finishedRides() }.collectAsStateWithLifecycle(initialValue = emptyList())
    val last = rides.firstOrNull() ?: return
    Section(stringResource(R.string.ride_last)) {
        Text(formatDateTime(last.startedAt), style = MaterialTheme.typography.bodyMedium, color = YezdiColors.Muted)
        ReadingRow(distance(last.distanceMeters), Modifier.padding(top = 8.dp))
        last.durationMillis?.let { ReadingRow(duration(it), Modifier.padding(top = 4.dp)) }
    }
}

@Composable
private fun Adapter(state: ObdState.Connected, live: ObdLive?, onDisconnect: () -> Unit) {
    var open by rememberSaveable { mutableStateOf(false) }
    Section(stringResource(R.string.section_obd)) {
        Text(state.adapterName, style = MaterialTheme.typography.bodyLarge)
        QuietButton(stringResource(if (open) R.string.all_readings_hide else R.string.all_readings), onClick = { open = !open })
        if (open) {
            val shown = listOf(
                ObdPid.RPM to R.string.stat_rpm, ObdPid.THROTTLE to R.string.stat_throttle, ObdPid.ENGINE_LOAD to R.string.stat_engine_load,
                ObdPid.INTAKE_AIR_TEMP to R.string.stat_intake_temp, ObdPid.OIL_TEMP to R.string.stat_oil_temp, ObdPid.FUEL_LEVEL to R.string.stat_fuel_level,
            )
            for ((pid, label) in shown) {
                val value = live?.values?.get(pid) ?: continue
                InfoLine(stringResource(label), if (pid == ObdPid.RPM) number(value) else "${number(value)} ${pid.unit}", InstrumentFont)
            }
            InfoLine(stringResource(R.string.obd_protocol), state.info.protocol)
            state.vin?.let { InfoLine(stringResource(R.string.obd_vin), it) }
            InfoLine(stringResource(R.string.obd_values), state.info.supportedPids.size.toString())
        }
        QuietButton(stringResource(R.string.obd_disconnect), onDisconnect)
    }
}

@Composable
private fun InfoLine(label: String, value: String, font: FontFamily? = null) {
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
        Text(label, style = MaterialTheme.typography.bodyMedium, color = YezdiColors.Muted)
        Text(value, Modifier.weight(1f).padding(start = 16.dp), style = MaterialTheme.typography.bodyMedium, fontFamily = font, textAlign = TextAlign.End)
    }
}
