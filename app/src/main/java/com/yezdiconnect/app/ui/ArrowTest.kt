package com.yezdiconnect.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.keepScreenOn
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.yezdiconnect.app.R
import com.yezdiconnect.app.YezdiApp
import com.yezdiconnect.app.dash.DashState
import com.yezdiconnect.app.diag.DiagReport
import com.yezdiconnect.app.nav.ManeuverType
import com.yezdiconnect.app.nav.NavigationState

/** A straight arrow on every dash: shows that the connection works before the questions begin. */
private const val STRAIGHT = 1

/** The numbers the rider is asked about: the range the official app uses, without those known from photos. */
private val ASKED = (2..40).filter { it != 5 && it != 13 } + 100

/** The kinds of turn the rider can name, left and right as on the screen. */
internal val TURN_NAMES: List<Pair<Int, ManeuverType>> = listOf(
    R.string.arrow_left to ManeuverType.TURN_LEFT, R.string.arrow_right to ManeuverType.TURN_RIGHT,
    R.string.arrow_slight_left to ManeuverType.SLIGHT_LEFT, R.string.arrow_slight_right to ManeuverType.SLIGHT_RIGHT,
    R.string.arrow_sharp_left to ManeuverType.SHARP_LEFT, R.string.arrow_sharp_right to ManeuverType.SHARP_RIGHT,
    R.string.arrow_keep_left to ManeuverType.KEEP_LEFT, R.string.arrow_keep_right to ManeuverType.KEEP_RIGHT,
    R.string.arrow_u_turn to ManeuverType.U_TURN, R.string.arrow_roundabout to ManeuverType.ROUNDABOUT,
    R.string.arrow_merge to ManeuverType.MERGE, R.string.arrow_destination to ManeuverType.DESTINATION,
    R.string.arrow_straight to ManeuverType.STRAIGHT,
)

/** What the rider can see on the dash, left and right as on the screen. Null is an arrow the app has no use for. */
private val SEEN: List<Pair<Int, ManeuverType?>> = TURN_NAMES + listOf(
    R.string.arrow_none to ManeuverType.UNKNOWN,
    R.string.arrow_other to null,
)

/** The rider tells the app which arrow the dash shows for each number. Needed once, because no public list fits this dash. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ArrowTestSheet(app: YezdiApp, onDismiss: () -> Unit) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = YezdiColors.Background,
        contentColor = YezdiColors.Text,
    ) {
        ArrowTest(app, onDismiss, Modifier.keepScreenOn().verticalScroll(rememberScrollState()))
    }
}

@Composable
private fun ArrowTest(app: YezdiApp, onDone: () -> Unit, modifier: Modifier) {
    val context = LocalContext.current
    val dash by app.dash.state.collectAsStateWithLifecycle()
    val navigating = NavigationState.maneuver.collectAsStateWithLifecycle().value != null
    // The answers so far, for the numbers in ASKED; null until the rider has seen the straight arrow.
    var answers by rememberSaveable { mutableStateOf<List<String>?>(null) }
    val given = answers
    val number = if (given == null) STRAIGHT else ASKED.getOrNull(given.size)

    LaunchedEffect(number, navigating) { if (number != null && !navigating) app.dash.test(number) }
    DisposableEffect(Unit) {
        onDispose {
            // Also when the sheet is swiped away: the answers given so far are right.
            answers?.takeIf { it.isNotEmpty() }?.let { app.keep(it) }
            if (NavigationState.maneuver.value == null) app.dash.clear()
        }
    }

    Column(
        modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(top = 8.dp, bottom = 32.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        ScreenHeader(stringResource(R.string.arrow_title), stringResource(R.string.arrow_subtitle))
        when {
            navigating -> NoticeBox(stringResource(R.string.arrow_navigating))
            number == null -> {
                Text(stringResource(R.string.arrow_thanks), style = MaterialTheme.typography.bodyLarge)
                PrimaryButton(stringResource(R.string.done), onDone)
            }
            dash != DashState.Connected -> NoticeBox(stringResource(R.string.arrow_searching))
            given == null -> {
                Text(stringResource(R.string.arrow_first), style = MaterialTheme.typography.bodyLarge)
                PrimaryButton(stringResource(R.string.arrow_start), onClick = { answers = emptyList() })
                QuietButton(stringResource(R.string.arrow_not_there), onClick = { DiagReport.share(context, app) })
            }
            else -> {
                Text(stringResource(R.string.arrow_question, number), style = MaterialTheme.typography.titleLarge)
                Detail(stringResource(R.string.arrow_progress, given.size + 1, ASKED.size))
                ButtonGrid(SEEN.map { stringResource(it.first) }) { answers = given + SEEN[it].second?.name.orEmpty() }
                QuietButton(stringResource(R.string.arrow_back), onClick = { answers = if (given.isEmpty()) null else given.dropLast(1) })
                QuietButton(stringResource(R.string.done), onDone)
            }
        }
    }
}

/** Keeps the [answers] for the dash and notes them for the diagnostics, so that later versions can know them from the start. */
private fun YezdiApp.keep(answers: List<String>) {
    val seen = ASKED.zip(answers)
    diag.log("DASH", "Arrow test: " + seen.joinToString { (number, name) -> "$number ${name.ifEmpty { "other" }}" })
    dash.arrows.save(seen.filter { it.second.isNotEmpty() }.associate { (number, name) -> number to ManeuverType.valueOf(name) })
}
