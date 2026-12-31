package com.yezdiconnect.app.ui

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.location.LocationManager
import android.net.Uri
import android.os.SystemClock
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.height
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.keepScreenOn
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.core.location.LocationManagerCompat
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.yezdiconnect.app.R
import com.yezdiconnect.app.YezdiApp
import com.yezdiconnect.app.dash.DashState
import com.yezdiconnect.app.map.Place
import com.yezdiconnect.app.map.Plan
import com.yezdiconnect.app.map.RoutePlanner
import com.yezdiconnect.app.map.Trip
import com.yezdiconnect.app.map.googleMapsAlong
import com.yezdiconnect.app.map.googleMapsOnFoot
import com.yezdiconnect.app.map.googleMapsTo
import com.yezdiconnect.app.nav.NavigationState
import com.yezdiconnect.app.nav.PhoneNotificationListener
import com.yezdiconnect.app.rides.RideTrackingService
import com.yezdiconnect.app.rides.Seen

private const val DOUBLE_TAP_MS = 1_000L

@Composable
fun MapScreen(app: YezdiApp, liveMap: KeptMap = rememberMap(), wish: MapWish = rememberMapWish()) {
    val context = LocalContext.current
    var hasLocation by remember { mutableStateOf(Permissions.hasLocation(context)) }
    // Permission may be granted in system settings while the app was in the background.
    LifecycleResumeEffect(Unit) { hasLocation = Permissions.hasLocation(context); onPauseOrDispose { } }
    var stoppedAt by remember { mutableLongStateOf(-DOUBLE_TAP_MS) }
    val locationOn = { LocationManagerCompat.isLocationEnabled(context.getSystemService(LocationManager::class.java)) }
    val startRide = {
        if (locationOn()) {
            RideTrackingService.start(context)
        } else {
            Toast.makeText(context, R.string.location_off, Toast.LENGTH_LONG).show()
            context.openSettings(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS))
        }
    }
    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        hasLocation = Permissions.hasLocation(context)
        if (hasLocation) startRide()
        else Toast.makeText(context, R.string.location_precise_needed, Toast.LENGTH_LONG).show()
    }
    val live by app.rideRecorder.live.collectAsStateWithLifecycle()
    val navigating by NavigationState.active.collectAsStateWithLifecycle()
    val turn by NavigationState.maneuver.collectAsStateWithLifecycle()
    val words by NavigationState.words.collectAsStateWithLifecycle()
    val line by app.routePlanner.line.collectAsStateWithLifecycle()
    val planned by app.routePlanner.plan.collectAsStateWithLifecycle()
    val plan = planned
    val hasKey = app.mapKey.value.collectAsStateWithLifecycle().value != null
    val trips by app.savedTrips.trips.collectAsStateWithLifecycle()
    val dashState by app.dash.state.collectAsStateWithLifecycle()
    val parked = app.parkedBike.place.collectAsStateWithLifecycle().value.takeIf { dashState != DashState.Connected }
    var editPlaces by rememberSaveable { mutableStateOf(false) }
    val followed = app.followedRide.collectAsStateWithLifecycle().value.takeIf { plan == null }
    val unknown by app.turnPictures.unknown.collectAsStateWithLifecycle()
    var showTurnPictures by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(navigating) { if (navigating) showTurnPictures = false }

    var asking by rememberSaveable { mutableStateOf<Uri?>(null) }
    val prefs = remember { context.getSharedPreferences("map", Context.MODE_PRIVATE) }
    // Without a way on our map, the rider is better off with Google Maps' own. And its first turn only tells when to come back if it doesn't navigate yet.
    val comesBack = plan is Plan.Ready && !navigating
    val start = { link: Uri ->
        app.routePlanner.ride()
        if (comesBack) NavigationState.startedHere()
        // Before Google Maps opens, while Android still lets this app start a foreground service.
        if (app.rideRecorder.live.value == null && Permissions.hasLocation(context) && locationOn()) {
            RideTrackingService.start(context, endsByItself = true)
        }
        // Google Maps has a map of its own. The phone comes back with the next turn, so ours isn't needed in memory any more.
        wish.forget()
        liveMap.done = !wish.keepsMap
        context.openGoogleMaps(link)
    }
    val navigate = { link: Uri ->
        // Google Maps' notification tells when to come back. Without access to it there is nothing to ask for.
        val ask = comesBack && Permissions.hasNotificationAccess(context) && !Permissions.canComeBack(context) && !prefs.getBoolean("stayInGoogleMaps", false)
        if (ask) asking = link else start(link)
    }
    val suggestions by app.routePlanner.suggestions.collectAsStateWithLifecycle()
    val suggested = suggestions.places.takeUnless { suggestions.forStop }.orEmpty()

    val map = @Composable { modifier: Modifier ->
        val way = line
        val ways = when {
            plan is Plan.Ready -> {
                val shown = listOf(plan.fastest, plan.saver).distinct()
                Ways(shown.map { it.path }, shown.indexOf(plan.chosen))
            }
            plan == null && navigating && way != null -> Ways(listOf(way.path), 0, riding = true)
            else -> null
        }
        MapArea(app, live?.path.orEmpty(), live = true, modifier, ways, followed?.path.orEmpty(), app.routePlanner::leftTheLine, liveMap, hasLocation && live == null)
    }
    val directions = @Composable {
        if (navigating) {
            TurnCard(turn, words, onEnd = {
                // Google Maps may have ended by itself in the meantime. Then there is nothing left to press.
                val pressed = NavigationState.exit?.let { runCatching(it::send).isSuccess } == true
                if (!pressed) context.openGoogleMaps(null)
            })
        } else {
            // Google only gives bike routes to an app with a key. Without one, its own app does everything.
            NavigateBar(app.routePlanner, suggested, onGo = { if (hasKey) app.routePlanner.find(it) else navigate(googleMapsTo(it)) })
            if (plan == null && (parked != null || trips.isNotEmpty())) {
                SavedRow(
                    trips,
                    parked,
                    onBike = { context.openGoogleMaps(googleMapsOnFoot(it.lat, it.lng)) },
                    onGo = { if (hasKey) app.routePlanner.start(it) else navigate(googleMapsAlong(it.stops)) },
                    onEdit = { editPlaces = true },
                )
            }
        }
    }
    val rideCard = @Composable {
        SurfaceCard {
            val ride = live
            if (ride == null) {
                SectionLabel(stringResource(R.string.not_recording), Modifier.padding(bottom = 12.dp))
                PrimaryButton(stringResource(R.string.start_ride), onClick = {
                    // "Start ride" appears where "Stop ride" was: the second tap of a double tap is not a new ride.
                    if (SystemClock.elapsedRealtime() - stoppedAt < DOUBLE_TAP_MS) return@PrimaryButton
                    if (Permissions.hasLocation(context)) startRide()
                    else permissionLauncher.launch(Permissions.location)
                })
            } else {
                SectionLabel(stringResource(R.string.ride_recording), Modifier.padding(bottom = 8.dp))
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    StatValue(ride.speedKmh?.let(::formatKmh) ?: "–", stringResource(R.string.stat_speed), Modifier.weight(1f))
                    StatValue(formatKm(ride.distanceMeters), stringResource(R.string.stat_distance), Modifier.weight(1f))
                    OutlinedButton(
                        onClick = {
                            // It appears where "Start ride" was: the second tap of a double tap stops nothing.
                            if (System.currentTimeMillis() - ride.startedAt in 0 until DOUBLE_TAP_MS) return@OutlinedButton
                            stoppedAt = SystemClock.elapsedRealtime()
                            RideTrackingService.stop(context)
                        },
                        shape = MaterialTheme.shapes.small,
                        border = BorderStroke(1.dp, YezdiColors.Accent),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = YezdiColors.Accent),
                    ) { Text(stringResource(R.string.stop_ride)) }
                }
            }
            if (navigating) {
                SecondaryButton(stringResource(if (wish.keepsMap) R.string.map_rest else R.string.map_keep), { wish.keepMap(!wish.keepsMap) }, Modifier.padding(top = 12.dp))
            }
        }
    }

    val cards = @Composable {
        if (plan != null) RouteCard(plan, app.routePlanner, app.savedTrips, onStart = navigate)
        if (followed != null) {
            SurfaceCard {
                Header(
                    stringResource(R.string.follow_title, formatDateTime(followed.startedAt)), stringResource(R.string.follow_hint),
                    onClose = { app.followedRide.value = null },
                )
            }
        }
        if (!navigating && plan == null && unknown.isNotEmpty()) {
            TurnPicturesCard(onOpen = { showTurnPictures = true })
        }
        // The map needs the room while there are ways to choose from. But a ride being recorded can always be stopped.
        if (plan == null || live != null) rideCard()
    }

    asking?.let { link ->
        ComeBackDialog(
            onAllow = {
                asking = null
                context.openSettings(Permissions.comeBackSettings(context))
            },
            onNotNow = {
                asking = null
                prefs.edit().putBoolean("stayInGoogleMaps", true).apply()
                start(link)
            },
            onDismiss = { asking = null },
        )
    }
    if (editPlaces) {
        PlacesDialog(
            trips,
            onRemove = {
                app.savedTrips.remove(it)
                if (app.savedTrips.trips.value.isEmpty()) editPlaces = false
            },
            onDismiss = { editPlaces = false },
        )
    }
    if (showTurnPictures && !navigating) {
        TurnPictureSheet(app.turnPictures, onDismiss = { showTurnPictures = false })
    }

    // Nobody can tap a phone on the handlebar all the time.
    val awake = (if (navigating) Modifier.keepScreenOn() else Modifier).onTouch(wish::touch)
    if (isSideways()) {
        MapBesideCards(map, awake) {
            directions()
            cards()
        }
    } else {
        BoxWithConstraints(awake) {
            val atMost = maxHeight * 0.55f
            Column(Modifier.fillMaxSize()) {
                Box(Modifier.weight(1f)) {
                    map(Modifier.fillMaxSize())
                    Column(
                        Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) { directions() }
                }
                Column(
                    Modifier.heightIn(max = atMost).verticalScroll(rememberScrollState()).padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    // Five places need the room of these cards.
                    if (suggested.isEmpty()) cards()
                }
            }
        }
    }
}

/** Asked once: Google Maps has to open for its navigation, but the rider can look at this app meanwhile. */
@Composable
private fun ComeBackDialog(onAllow: () -> Unit, onNotNow: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = YezdiColors.Surface,
        title = { Text(stringResource(R.string.come_back_title)) },
        text = { Text(stringResource(R.string.come_back_body)) },
        confirmButton = { TextButton(onAllow) { Text(stringResource(R.string.grant), color = YezdiColors.Accent) } },
        dismissButton = { TextButton(onNotNow) { Text(stringResource(R.string.not_now), color = YezdiColors.Muted) } },
    )
}

@Composable
private fun StatValue(value: String, label: String, modifier: Modifier = Modifier) {
    Column(modifier) {
        Text(value, style = MaterialTheme.typography.headlineMedium)
        Text(label, style = MaterialTheme.typography.bodySmall, color = YezdiColors.Muted)
    }
}

/** Opens Google Maps with [link], or as the rider left it. While it navigates, the notification listener forwards its turns. */
fun Context.openGoogleMaps(link: Uri?) {
    val maps = PhoneNotificationListener.GOOGLE_MAPS
    try {
        val intent = if (link == null) packageManager.getLaunchIntentForPackage(maps) else Intent(Intent.ACTION_VIEW, link).setPackage(maps)
        startActivity(intent ?: throw ActivityNotFoundException())
    } catch (_: ActivityNotFoundException) {
        Toast.makeText(this, R.string.google_maps_missing, Toast.LENGTH_LONG).show()
    }
}

/** The parked bike (on foot) and the rider's places and trips, each one tap away. */
@Composable
private fun SavedRow(trips: List<Trip>, parked: Seen?, onBike: (Seen) -> Unit, onGo: (Trip) -> Unit, onEdit: () -> Unit) {
    val focus = LocalFocusManager.current
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), Arrangement.spacedBy(8.dp)) {
        if (parked != null) {
            MapButton(stringResource(R.string.my_bike)) {
                focus.clearFocus() // puts the keyboard away
                onBike(parked)
            }
        }
        for (trip in trips) {
            MapButton(trip.name) {
                focus.clearFocus() // puts the keyboard away
                onGo(trip)
            }
        }
        if (trips.isNotEmpty()) MapButton(stringResource(R.string.places_edit), YezdiColors.Muted, onEdit)
    }
}

@Composable
private fun MapButton(text: String, color: Color = YezdiColors.Text, onClick: () -> Unit) {
    OutlinedButton(
        onClick, Modifier.height(48.dp),
        shape = MaterialTheme.shapes.small,
        border = BorderStroke(1.dp, YezdiColors.Outline),
        colors = ButtonDefaults.outlinedButtonColors(containerColor = YezdiColors.Surface, contentColor = color),
    ) { Text(text, style = MaterialTheme.typography.labelLarge, maxLines = 1) }
}

/** The saved places and trips, to delete them. */
@Composable
private fun PlacesDialog(trips: List<Trip>, onRemove: (Trip) -> Unit, onDismiss: () -> Unit) {
    var deleting by remember { mutableStateOf<Trip?>(null) }
    deleting?.let { trip ->
        ConfirmDelete(stringResource(R.string.places_delete_title, trip.name), stringResource(R.string.places_delete_body), onDismiss = { deleting = null }) { onRemove(trip) }
        return
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = YezdiColors.Surface,
        title = { Text(stringResource(R.string.places_title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                for (trip in trips) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f).padding(vertical = 8.dp)) {
                            Text(trip.name, style = MaterialTheme.typography.bodyLarge, color = YezdiColors.Text)
                            Detail(trip.stops.joinToString { it.label })
                        }
                        IconButton({ deleting = trip }) {
                            Icon(painterResource(R.drawable.ic_delete), stringResource(R.string.places_delete, trip.name), tint = YezdiColors.Muted)
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onDismiss) { Text(stringResource(R.string.done), color = YezdiColors.Accent) } },
    )
}

/** The search field: suggests places while the rider types. Go looks for what they typed. */
@Composable
private fun NavigateBar(planner: RoutePlanner, suggested: List<Place>, onGo: (String) -> Unit) {
    val focus = LocalFocusManager.current
    var destination by rememberSaveable { mutableStateOf("") }
    fun type(text: String) {
        destination = text
        planner.typed(text)
    }
    // The planner outlives this field, and its places take the room of the other cards.
    DisposableEffect(Unit) { onDispose { planner.typed("") } }
    val go = {
        if (destination.isNotBlank()) {
            focus.clearFocus() // puts the keyboard away
            onGo(destination.trim())
        }
    }
    Row(
        Modifier
            .fillMaxWidth()
            .background(YezdiColors.Surface, MaterialTheme.shapes.medium)
            .border(1.dp, YezdiColors.Outline, MaterialTheme.shapes.medium)
            .padding(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        OutlinedTextField(
            value = destination,
            onValueChange = ::type,
            modifier = Modifier.weight(1f),
            singleLine = true,
            shape = MaterialTheme.shapes.small,
            placeholder = { Text(stringResource(R.string.where_to), color = YezdiColors.Muted) },
            trailingIcon = if (destination.isEmpty()) null else {
                { IconButton({ type("") }) { Icon(painterResource(R.drawable.ic_close), stringResource(R.string.clear), tint = YezdiColors.Muted) } }
            },
            colors = OutlinedTextFieldDefaults.colors(
                focusedContainerColor = YezdiColors.SurfaceHigh,
                unfocusedContainerColor = YezdiColors.SurfaceHigh,
                focusedBorderColor = YezdiColors.Accent,
                unfocusedBorderColor = YezdiColors.Outline,
                cursorColor = YezdiColors.Accent,
            ),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
            keyboardActions = KeyboardActions(onGo = { go() }),
        )
        Button(
            onClick = go,
            modifier = Modifier.padding(start = 8.dp).height(52.dp),
            shape = MaterialTheme.shapes.small,
            colors = ButtonDefaults.buttonColors(containerColor = YezdiColors.Accent, contentColor = YezdiColors.OnAccent),
        ) { Text(stringResource(R.string.navigate), style = MaterialTheme.typography.labelLarge) }
    }
    if (suggested.isNotEmpty()) {
        SurfaceCard {
            Places(suggested) {
                destination = it.name
                focus.clearFocus()
                planner.go(it)
            }
        }
    }
}
