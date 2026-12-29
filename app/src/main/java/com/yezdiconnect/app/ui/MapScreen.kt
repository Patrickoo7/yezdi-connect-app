package com.yezdiconnect.app.ui

import android.content.ActivityNotFoundException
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
import androidx.compose.foundation.layout.height
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedTextFieldDefaults
import com.yezdiconnect.app.nav.Maneuver
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.core.location.LocationManagerCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.yezdiconnect.app.R
import com.yezdiconnect.app.YezdiApp
import com.yezdiconnect.app.nav.NavigationState
import com.yezdiconnect.app.nav.PhoneNotificationListener
import com.yezdiconnect.app.rides.RideTrackingService

private const val DOUBLE_TAP_MS = 1_000L

@Composable
fun MapScreen(app: YezdiApp) {
    val context = LocalContext.current
    var hasLocation by remember { mutableStateOf(Permissions.hasLocation(context)) }
    var stoppedAt by remember { mutableLongStateOf(-DOUBLE_TAP_MS) }
    val startRide = {
        if (LocationManagerCompat.isLocationEnabled(context.getSystemService(LocationManager::class.java))) {
            RideTrackingService.start(context)
        } else {
            Toast.makeText(context, R.string.location_off, Toast.LENGTH_LONG).show()
            // Android doesn't promise that this screen exists.
            runCatching { context.startActivity(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS)) }
        }
    }
    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        hasLocation = Permissions.hasLocation(context)
        if (hasLocation) startRide()
        else Toast.makeText(context, R.string.location_precise_needed, Toast.LENGTH_LONG).show()
    }
    val live by app.rideRecorder.live.collectAsStateWithLifecycle()
    val maneuver by NavigationState.maneuver.collectAsStateWithLifecycle()

    val map = @Composable { modifier: Modifier ->
        // The page asks for the position when it loads, so it has to load again once that is allowed.
        key(hasLocation) { MapArea(app, live?.path.orEmpty(), live = true, modifier) }
    }
    val directions = @Composable {
        NavigateBar()
        maneuver?.let { m -> ManeuverCard(m) }
    }
    val rideCard = @Composable { modifier: Modifier ->
        SurfaceCard(modifier) {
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
        }
    }

    if (isSideways()) {
        MapBesideCards(map) {
            directions()
            rideCard(Modifier)
        }
    } else {
        Column(Modifier.fillMaxSize()) {
            Box(Modifier.weight(1f)) {
                map(Modifier.fillMaxSize())
                Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) { directions() }
            }
            rideCard(Modifier.padding(16.dp))
        }
    }
}

@Composable
private fun StatValue(value: String, label: String, modifier: Modifier = Modifier) {
    Column(modifier) {
        Text(value, style = MaterialTheme.typography.headlineMedium)
        Text(label, style = MaterialTheme.typography.bodySmall, color = YezdiColors.Muted)
    }
}

/** Next turn from Google Maps: distance in accent, instruction and road below. */
@Composable
private fun ManeuverCard(m: Maneuver) {
    SurfaceCard {
        Row(verticalAlignment = Alignment.Bottom) {
            Text(m.distance?.display() ?: "", style = MaterialTheme.typography.headlineMedium, color = YezdiColors.Accent)
            Text(
                "  " + m.type.name.replace('_', ' ').lowercase(),
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.padding(bottom = 2.dp),
            )
        }
        m.road?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = YezdiColors.Muted) }
    }
}

/** Opens Google Maps turn-by-turn in two-wheeler mode; the notification listener forwards it to the dash. */
@Composable
private fun NavigateBar() {
    val context = LocalContext.current
    var destination by rememberSaveable { mutableStateOf("") }
    val go = {
        if (destination.isNotBlank()) {
            val uri = Uri.parse("google.navigation:q=${Uri.encode(destination.trim())}&mode=l")
            try {
                context.startActivity(Intent(Intent.ACTION_VIEW, uri).setPackage(PhoneNotificationListener.GOOGLE_MAPS))
            } catch (_: ActivityNotFoundException) {
                Toast.makeText(context, R.string.google_maps_missing, Toast.LENGTH_LONG).show()
            }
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
            onValueChange = { destination = it },
            modifier = Modifier.weight(1f),
            singleLine = true,
            shape = MaterialTheme.shapes.small,
            placeholder = { Text(stringResource(R.string.where_to), color = YezdiColors.Muted) },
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
}
