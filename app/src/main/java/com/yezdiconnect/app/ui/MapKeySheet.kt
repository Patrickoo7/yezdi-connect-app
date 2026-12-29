package com.yezdiconnect.app.ui

import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.yezdiconnect.app.R
import com.yezdiconnect.app.map.MapKey

private const val DEMO_KEY_PAGE = "https://developers.google.com/maps/documentation/javascript/demo-key"
private const val CONSOLE_PAGE = "https://console.cloud.google.com/apis/library/maps-backend.googleapis.com"

/** How to get a key for Google's map, and the field to add, change or remove it. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MapKeySheet(mapKey: MapKey, onDismiss: () -> Unit) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = YezdiColors.Background,
        contentColor = YezdiColors.Text,
    ) {
        MapKeyGuide(mapKey, onDismiss, Modifier.imePadding().verticalScroll(rememberScrollState()))
    }
}

@Composable
fun MapKeyGuide(mapKey: MapKey, onSaved: () -> Unit, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val saved by mapKey.value.collectAsStateWithLifecycle()
    var text by rememberSaveable { mutableStateOf(saved.orEmpty()) }
    var wrong by rememberSaveable { mutableStateOf(false) }
    val save = { if (mapKey.save(text)) onSaved() else wrong = true }

    Column(
        modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(top = 8.dp, bottom = 32.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        ScreenHeader(stringResource(R.string.map_guide_title), stringResource(R.string.map_guide_subtitle))

        SectionLabel(stringResource(R.string.map_guide_test_label))
        SurfaceCard {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                NumberedStep(1, stringResource(R.string.map_guide_step_1))
                NumberedStep(2, stringResource(R.string.map_guide_step_2))
                NumberedStep(3, stringResource(R.string.map_guide_step_3))
                NumberedStep(4, stringResource(R.string.map_guide_step_4))
                SecondaryButton(stringResource(R.string.map_guide_open), onClick = { context.openPage(DEMO_KEY_PAGE) })
                Text(stringResource(R.string.map_guide_test_note), style = MaterialTheme.typography.bodySmall, color = YezdiColors.Muted)
            }
        }

        SurfaceCard {
            OutlinedTextField(
                value = text,
                onValueChange = {
                    text = it
                    wrong = false
                },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                label = { Text(stringResource(R.string.map_key_label)) },
                isError = wrong,
                supportingText = { Text(stringResource(if (wrong) R.string.map_key_wrong else R.string.map_key_stays)) },
                trailingIcon = {
                    TextButton(onClick = {
                        context.copiedText()?.let {
                            text = it
                            wrong = false
                        }
                    }) { Text(stringResource(R.string.map_key_paste), color = YezdiColors.Accent) }
                },
                keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { save() }),
            )
            PrimaryButton(stringResource(R.string.save), onClick = save, Modifier.padding(top = 12.dp))
            if (saved != null) {
                QuietButton(stringResource(R.string.map_key_remove), onClick = {
                    mapKey.remove()
                    text = ""
                })
            }
        }

        SectionLabel(stringResource(R.string.map_guide_full_label))
        SurfaceCard {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(stringResource(R.string.map_guide_full_text), style = MaterialTheme.typography.bodyMedium)
                NumberedStep(1, stringResource(R.string.map_guide_full_1))
                NumberedStep(2, stringResource(R.string.map_guide_full_2))
                NumberedStep(3, stringResource(R.string.map_guide_full_3))
                SecondaryButton(stringResource(R.string.map_guide_full_open), onClick = { context.openPage(CONSOLE_PAGE) })
            }
        }
    }
}

private fun Context.openPage(address: String) = runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(address))) }

private fun Context.copiedText(): String? =
    getSystemService(ClipboardManager::class.java).primaryClip?.getItemAt(0)?.coerceToText(this)?.toString()?.trim()
