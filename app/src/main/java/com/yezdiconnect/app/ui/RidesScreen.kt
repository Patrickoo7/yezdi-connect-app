package com.yezdiconnect.app.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.yezdiconnect.app.R
import com.yezdiconnect.app.YezdiApp
import com.yezdiconnect.app.diag.DiagReport
import com.yezdiconnect.app.rides.GPX_MIME_TYPE
import com.yezdiconnect.app.rides.OldRide
import com.yezdiconnect.app.rides.Ride
import com.yezdiconnect.app.rides.writeGpx
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun RidesScreen(app: YezdiApp, onOpen: (Long) -> Unit) {
    val dao = app.database.rides()
    val rides by remember { dao.finishedRides() }.collectAsStateWithLifecycle(initialValue = emptyList())

    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            ScreenHeader(
                stringResource(R.string.tab_rides),
                stringResource(R.string.rides_subtitle),
                Modifier.padding(bottom = 4.dp),
            )
        }
        if (rides.isEmpty()) {
            item { NoticeBox(stringResource(R.string.no_rides)) }
        } else {
            item {
                TileRow {
                    StatTile(rides.size.toString(), stringResource(R.string.stat_rides), Modifier.weight(1f))
                    StatTile(formatKm(rides.sumOf { it.distanceMeters }), stringResource(R.string.stat_total), Modifier.weight(1f))
                }
            }
            item { SectionLabel(stringResource(R.string.ride_history)) }
            items(rides, key = { it.id }) { ride ->
                SurfaceCard(Modifier.clip(MaterialTheme.shapes.medium).clickable { onOpen(ride.id) }) {
                    Text(formatDateTime(ride.startedAt), style = MaterialTheme.typography.titleMedium)
                    Text(rideSummary(ride), style = MaterialTheme.typography.bodySmall, color = YezdiColors.Muted)
                }
            }
        }
    }
}

private fun rideSummary(ride: Ride): String = buildList {
    add(formatKm(ride.distanceMeters))
    ride.durationMillis?.let { add(formatDuration(it)) }
    ride.avgSpeedKmh?.let { add("avg " + formatKmh(it)) }
    add("max " + formatKmh(ride.maxSpeedKmh))
}.joinToString(" · ")

@Composable
fun RideDetailScreen(app: YezdiApp, rideId: Long, onDeleted: () -> Unit, onFollow: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val dao = app.database.rides()
    val ride by remember(rideId) { dao.observeRide(rideId) }.collectAsStateWithLifecycle(initialValue = null)
    val points by remember(rideId) { dao.points(rideId) }.collectAsStateWithLifecycle(initialValue = emptyList())
    val path = remember(points) { points.map { it.lat to it.lng } }
    val hasKey = app.mapKey.value.collectAsStateWithLifecycle().value != null
    var confirmDelete by remember { mutableStateOf(false) }
    var sharing by remember { mutableStateOf(false) }
    var shareFailed by remember { mutableStateOf(false) }
    val shareTitle = stringResource(R.string.ride_share_title)

    val map = @Composable { modifier: Modifier ->
        MapArea(app, path, live = false, modifier.clip(MaterialTheme.shapes.medium))
    }
    val cards = @Composable {
        ride?.let { r ->
            ScreenHeader(stringResource(R.string.ride_title), formatDateTime(r.startedAt))
            TileRow {
                StatTile(formatKm(r.distanceMeters), stringResource(R.string.stat_distance), Modifier.weight(1f))
                StatTile(r.durationMillis?.let(::formatDuration) ?: "–", stringResource(R.string.stat_time), Modifier.weight(1f))
            }
            TileRow {
                StatTile(r.avgSpeedKmh?.let(::formatKmh) ?: "–", stringResource(R.string.stat_avg_speed), Modifier.weight(1f))
                StatTile(formatKmh(r.maxSpeedKmh), stringResource(R.string.stat_max_speed), Modifier.weight(1f))
            }
            if (path.isNotEmpty()) {
                if (hasKey) {
                    SecondaryButton(stringResource(R.string.follow_ride), onClick = {
                        app.followedRide.value = OldRide(r.startedAt, path)
                        onFollow()
                    })
                }
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    SecondaryButton(
                        stringResource(R.string.ride_share),
                        enabled = !sharing,
                        onClick = {
                            sharing = true
                            shareFailed = false
                            val snapshot = points
                            scope.launch {
                                try {
                                    val file = withContext(Dispatchers.IO) { writeGpx(context.cacheDir, r, snapshot) }
                                    DiagReport.shareFiles(context, listOf(file), shareTitle, type = GPX_MIME_TYPE)
                                } catch (_: IOException) {
                                    shareFailed = true
                                } finally {
                                    sharing = false
                                }
                            }
                        },
                    )
                    if (shareFailed) Text(stringResource(R.string.ride_share_failed), style = MaterialTheme.typography.bodySmall, color = YezdiColors.Error)
                    else Detail(stringResource(R.string.ride_share_note))
                }
            }
            TextButton(onClick = { confirmDelete = true }) {
                Text(stringResource(R.string.ride_delete), color = YezdiColors.Error)
            }
        }
    }
    if (isSideways()) {
        MapBesideCards(map) { cards() }
    } else {
        BoxWithConstraints {
            // Keep the map visible even with large letters; cards scroll if they outgrow their share.
            val atMost = maxHeight * 0.72f
            Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Column(
                    Modifier.heightIn(max = atMost).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) { cards() }
                map(Modifier.fillMaxWidth().weight(1f))
            }
        }
    }
    if (confirmDelete) {
        ConfirmDelete(stringResource(R.string.ride_delete_title), stringResource(R.string.ride_delete_body), onDismiss = { confirmDelete = false }) {
            // First off the map: once it is deleted, nothing tells any more which ride it was.
            if (app.followedRide.value?.startedAt == ride?.startedAt) app.followedRide.value = null
            app.appScope.launch { dao.delete(rideId) }
            onDeleted()
        }
    }
}
