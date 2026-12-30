package com.yezdiconnect.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.keepScreenOn
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.yezdiconnect.app.R
import com.yezdiconnect.app.YezdiApp
import com.yezdiconnect.app.bike.BikeRecorder
import com.yezdiconnect.app.bike.CharacteristicStat
import com.yezdiconnect.app.bike.RecorderState
import com.yezdiconnect.app.ble.DeviceScanner
import com.yezdiconnect.app.diag.DiagReport
import kotlinx.coroutines.delay
import java.io.File

/** Steps of the test at the bike, in the order the rider does them. */
private val MARKERS = listOf(
    R.string.mark_rain, R.string.mark_offroad,
    R.string.mark_road, R.string.mark_tc_off,
    R.string.mark_tc_on, R.string.mark_buttons,
    R.string.mark_engine_start, R.string.mark_revving,
    R.string.mark_riding, R.string.mark_stopped,
    R.string.mark_trip_reset, R.string.mark_ignition_off,
)

private const val WAIT_SECONDS = 110L

/** "Record bike data": records what the bike sends over Bluetooth, with rider markers. */
@Composable
fun RecorderScreen(app: YezdiApp) {
    val rec = app.bikeRecorder
    val context = LocalContext.current
    val state by rec.state.collectAsStateWithLifecycle()
    val stats by rec.stats.collectAsStateWithLifecycle()
    val needsPairing by rec.needsPairing.collectAsStateWithLifecycle()
    val lastMarker by rec.lastMarker.collectAsStateWithLifecycle()
    val waitingSince by rec.waitingSince.collectAsStateWithLifecycle()
    var picking by remember { mutableStateOf(false) }
    val share = { files: List<File> -> DiagReport.shareFiles(context, files, "Yezdi bike recording") }

    val busy = state is RecorderState.Recording || state is RecorderState.Connecting
    val awake = if (busy) Modifier.keepScreenOn() else Modifier

    Column(
        Modifier.fillMaxSize().then(awake).verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        ScreenHeader(stringResource(R.string.rec_title), stringResource(R.string.rec_subtitle))

        when (val s = state) {
            RecorderState.Idle -> {
                StepsCard()
                NoticeBox(stringResource(R.string.rec_read_only))
                PrimaryButton(stringResource(R.string.rec_find_bike), onClick = { picking = true })
            }
            is RecorderState.Connecting -> SurfaceCard {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.size(22.dp), color = YezdiColors.Accent, strokeWidth = 2.dp)
                    Spacer(Modifier.width(14.dp))
                    Column(Modifier.weight(1f)) {
                        Text(s.bikeName, style = MaterialTheme.typography.titleMedium)
                        Text(s.step, style = MaterialTheme.typography.bodySmall, color = YezdiColors.Muted)
                    }
                    TextButton(onClick = { rec.stop("Cancelled") }) { Text(stringResource(R.string.cancel), color = YezdiColors.Muted) }
                }
            }
            is RecorderState.Recording -> {
                RecordingStatus(s, stats, lastMarker, waitingSince)
                MarkerGrid(onMark = rec::mark)
                PrimaryButton(stringResource(R.string.rec_stop_share), onClick = {
                    rec.stop()
                    share(listOf(s.file))
                })
            }
            is RecorderState.Finished -> {
                SurfaceCard {
                    Text(stringResource(R.string.rec_saved), style = MaterialTheme.typography.titleMedium, color = YezdiColors.Ok)
                    Text(
                        stringResource(R.string.rec_saved_detail, s.notifications, s.reason),
                        style = MaterialTheme.typography.bodySmall, color = YezdiColors.Muted,
                    )
                    PrimaryButton(stringResource(R.string.rec_share), onClick = { share(listOf(s.file)) }, modifier = Modifier.padding(top = 14.dp))
                    TextButton(onClick = { picking = true }, modifier = Modifier.padding(top = 4.dp)) {
                        Text(stringResource(R.string.rec_again), color = YezdiColors.Accent)
                    }
                }
            }
            is RecorderState.Failed -> {
                SurfaceCard {
                    Text(s.bikeName, style = MaterialTheme.typography.titleMedium)
                    Text(s.message, style = MaterialTheme.typography.bodyMedium, color = YezdiColors.Error, modifier = Modifier.padding(top = 4.dp))
                    PrimaryButton(stringResource(R.string.obd_try_again), onClick = { picking = true }, modifier = Modifier.padding(top = 14.dp))
                    s.file?.let { f ->
                        TextButton(onClick = { share(listOf(f)) }, modifier = Modifier.padding(top = 4.dp)) {
                            Text(stringResource(R.string.rec_share), color = YezdiColors.Accent)
                        }
                    }
                }
                StepsCard()
            }
        }

        // Earlier recordings stay reachable, also after "Record again" or once Android has closed the app.
        if (state !is RecorderState.Recording && state !is RecorderState.Connecting) {
            val saved = remember(state) { rec.recordings() }
            val current = when (val s = state) {
                is RecorderState.Finished -> s.file
                is RecorderState.Failed -> s.file
                else -> null
            }
            if (saved.any { it != current }) SecondaryButton(stringResource(R.string.rec_share_all), onClick = { share(saved) })
        }

        if (needsPairing) NoticeBox(stringResource(R.string.rec_needs_pairing))

        if (stats.isNotEmpty()) {
            SectionLabel(stringResource(R.string.rec_what_bike_sends))
            StatsCard(stats)
        }
    }

    if (picking) {
        DevicePicker(
            title = stringResource(R.string.rec_pick_title),
            scanningHint = stringResource(R.string.rec_pick_scanning),
            idleHint = stringResource(R.string.rec_pick_hint),
            newScanner = { ctx -> DeviceScanner(ctx, pairedClassic = false, pairedLe = true, likely = BikeRecorder::looksLikeBike) },
            onPick = { rec.start(it.device) },
            onDismiss = { picking = false },
        )
    }
}

@Composable
private fun StepsCard() {
    SurfaceCard {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            NumberedStep(1, stringResource(R.string.rec_step_1))
            NumberedStep(2, stringResource(R.string.rec_step_2))
            NumberedStep(3, stringResource(R.string.rec_step_3))
            NumberedStep(4, stringResource(R.string.rec_step_4))
            NumberedStep(5, stringResource(R.string.rec_step_5))
        }
    }
}

@Composable
private fun RecordingStatus(
    s: RecorderState.Recording,
    stats: List<CharacteristicStat>,
    lastMarker: String?,
    waitingSince: Long?,
) {
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(s.startedAt, waitingSince) {
        while (true) {
            now = System.currentTimeMillis()
            delay(1_000)
        }
    }
    val secs = ((now - s.startedAt) / 1000).coerceAtLeast(0)
    val left = waitingSince?.let { (WAIT_SECONDS - ((now - it) / 1000).coerceAtLeast(0)).coerceAtLeast(0) } ?: 0L
    SurfaceCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(10.dp).background(YezdiColors.Error, CircleShape))
            Spacer(Modifier.width(10.dp))
            Text(
                stringResource(R.string.rec_recording, "%d:%02d".format(secs / 60, secs % 60)),
                style = MaterialTheme.typography.titleMedium,
            )
        }
        Text(
            stringResource(R.string.rec_counts, s.bikeName, stats.sumOf { it.notifications }),
            style = MaterialTheme.typography.bodySmall, color = YezdiColors.Muted, modifier = Modifier.padding(top = 4.dp),
        )
        lastMarker?.let {
            Text(stringResource(R.string.rec_last_marker, it), style = MaterialTheme.typography.bodySmall, color = YezdiColors.Accent, modifier = Modifier.padding(top = 4.dp))
        }
        if (left > 0L) {
            Text(
                stringResource(R.string.rec_wait, "%d:%02d".format(left / 60, left % 60)),
                style = MaterialTheme.typography.titleMedium,
                color = YezdiColors.Warn,
                modifier = Modifier.padding(top = 8.dp),
            )
        } else {
            Text(
                stringResource(R.string.rec_ready),
                style = MaterialTheme.typography.titleMedium,
                color = YezdiColors.Ok,
                modifier = Modifier.padding(top = 8.dp),
            )
        }
    }
}

/** Big buttons (usable with gloves) that add a marker to the recording. */
@Composable
private fun MarkerGrid(onMark: (label: String, buttons: Boolean) -> Unit) {
    SectionLabel(stringResource(R.string.rec_markers))
    val labels = MARKERS.map { stringResource(it) }
    ButtonGrid(labels) { onMark(labels[it], MARKERS[it] == R.string.mark_buttons) }
}

@Composable
private fun StatsCard(stats: List<CharacteristicStat>) {
    SurfaceCard {
        stats.forEachIndexed { i, st ->
            if (i > 0) HorizontalDivider(Modifier.padding(vertical = 8.dp), color = YezdiColors.OutlineVariant)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.width(96.dp)) {
                    Text(st.id, style = MaterialTheme.typography.titleMedium, fontFamily = FontFamily.Monospace, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(st.name ?: st.properties.lowercase(), style = MaterialTheme.typography.labelSmall, color = YezdiColors.Muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Column(Modifier.weight(1f)) {
                    Text(
                        st.lastValue ?: (st.problem ?: "–"),
                        style = MaterialTheme.typography.bodySmall,
                        fontFamily = FontFamily.Monospace,
                        color = if (st.lastValue == null && st.problem != null) YezdiColors.Warn else YezdiColors.Text,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (st.notifications > 0) {
                        Text(stringResource(R.string.rec_messages, st.notifications), style = MaterialTheme.typography.labelSmall, color = YezdiColors.Muted)
                    }
                }
            }
        }
    }
}
