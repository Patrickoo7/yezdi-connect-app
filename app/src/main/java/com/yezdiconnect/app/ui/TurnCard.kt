package com.yezdiconnect.app.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.yezdiconnect.app.R
import com.yezdiconnect.app.nav.Maneuver
import com.yezdiconnect.app.nav.ManeuverType

/** What Google Maps says while it navigates, in its own words: the next [turn] and what is left of the trip, or [words] without a turn. */
@Composable
fun TurnCard(turn: Maneuver?, words: String, onEnd: () -> Unit) {
    SurfaceCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (turn == null) {
                Text(words, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
            } else {
                Icon(painterResource(turn.type.symbol), contentDescription = null, Modifier.size(56.dp))
                Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                    turn.distance?.let { Text(it.display(), style = MaterialTheme.typography.headlineMedium, color = YezdiColors.Accent) }
                    Text(turn.instruction, style = MaterialTheme.typography.titleMedium)
                }
            }
            OutlinedButton(
                onEnd,
                shape = MaterialTheme.shapes.small,
                border = BorderStroke(1.dp, YezdiColors.Accent),
                colors = ButtonDefaults.outlinedButtonColors(contentColor = YezdiColors.Accent),
            ) { Text(stringResource(R.string.turn_end)) }
        }
        turn?.trip?.let { Text(it, Modifier.padding(top = 8.dp), style = MaterialTheme.typography.bodyLarge) }
    }
}

/** In India, traffic keeps left: roundabouts go clockwise, and a U-turn is made to the right. */
internal val ManeuverType.symbol: Int
    get() = when (this) {
        ManeuverType.STRAIGHT -> R.drawable.ic_straight
        ManeuverType.TURN_LEFT -> R.drawable.ic_turn_left
        ManeuverType.TURN_RIGHT -> R.drawable.ic_turn_right
        ManeuverType.SLIGHT_LEFT -> R.drawable.ic_turn_slight_left
        ManeuverType.SLIGHT_RIGHT -> R.drawable.ic_turn_slight_right
        ManeuverType.SHARP_LEFT -> R.drawable.ic_turn_sharp_left
        ManeuverType.SHARP_RIGHT -> R.drawable.ic_turn_sharp_right
        ManeuverType.KEEP_LEFT -> R.drawable.ic_fork_left
        ManeuverType.KEEP_RIGHT -> R.drawable.ic_fork_right
        ManeuverType.U_TURN -> R.drawable.ic_u_turn_right
        ManeuverType.ROUNDABOUT -> R.drawable.ic_roundabout_right
        ManeuverType.MERGE -> R.drawable.ic_merge
        ManeuverType.DESTINATION -> R.drawable.ic_flag
        ManeuverType.UNKNOWN -> R.drawable.ic_navigation
    }
