package com.yezdiconnect.app.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.yezdiconnect.app.R
import com.yezdiconnect.app.nav.ManeuverType
import com.yezdiconnect.app.nav.TurnPictures
import com.yezdiconnect.app.nav.bitmapOf

/** Medium blue behind the picture, so black, grey and white dots of a Google Maps icon are all visible. */
private val PLATE = Color(0xFF3B78C2)

/** Shown on the Map tab when Google Maps has sent turn pictures without words. */
@Composable
fun TurnPicturesCard(onOpen: () -> Unit) {
    SurfaceCard {
        Text(stringResource(R.string.turn_pictures_title), style = MaterialTheme.typography.titleMedium)
        Text(
            stringResource(R.string.turn_pictures_body),
            Modifier.padding(top = 6.dp),
            style = MaterialTheme.typography.bodyMedium,
            color = YezdiColors.Muted,
        )
        SecondaryButton(stringResource(R.string.turn_pictures_show), onClick = onOpen, Modifier.padding(top = 14.dp))
    }
}

/** Shows each unknown turn picture from Google Maps so the rider can name it once. Until the sheet closes, a wrong tap can be taken back. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TurnPictureSheet(pictures: TurnPictures, onDismiss: () -> Unit) {
    // As they were when the sheet opened: an answered one is no longer unknown, but Back still has to find it.
    val asked = rememberSaveable { ArrayList(pictures.unknown.value) }
    var step by rememberSaveable { mutableIntStateOf(0) }
    val scroll = rememberScrollState()
    LaunchedEffect(step) { scroll.scrollTo(0) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = YezdiColors.Background,
        contentColor = YezdiColors.Text,
    ) {
        Column(
            Modifier.verticalScroll(scroll).fillMaxWidth().padding(horizontal = 16.dp).padding(top = 8.dp, bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            val picture = asked.getOrNull(step)
            if (picture == null) {
                Text(stringResource(R.string.turn_pictures_thanks), style = MaterialTheme.typography.bodyLarge)
                PrimaryButton(stringResource(R.string.done), onDismiss)
            } else {
                TurnPictureQuestion(picture, step + 1, asked.size) {
                    pictures.teach(picture, it)
                    step++
                }
            }
            if (step > 0) QuietButton(stringResource(R.string.arrow_back), onClick = { step-- })
        }
    }
}

@Composable
private fun ColumnScope.TurnPictureQuestion(picture: String, step: Int, total: Int, onAnswer: (ManeuverType?) -> Unit) {
    val bitmap = remember(picture) { bitmapOf(picture).asImageBitmap() }
    Box(
        Modifier
            .align(Alignment.CenterHorizontally)
            .background(PLATE, MaterialTheme.shapes.small)
            .border(1.dp, Color.White.copy(alpha = 0.16f), MaterialTheme.shapes.small)
            .padding(16.dp),
    ) {
        Image(
            bitmap = bitmap,
            contentDescription = null,
            modifier = Modifier.size(96.dp).testTag("turn_picture"),
            contentScale = ContentScale.Fit,
            filterQuality = FilterQuality.None,
        )
    }
    Text(stringResource(R.string.turn_pictures_question), style = MaterialTheme.typography.titleLarge)
    Detail(stringResource(R.string.arrow_progress, step, total))
    ButtonGrid(TURN_NAMES.map { stringResource(it.first) }) { onAnswer(TURN_NAMES[it].second) }
    QuietButton(stringResource(R.string.turn_pictures_cant_tell), onClick = { onAnswer(null) })
}
