package com.yezdiconnect.app.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.yezdiconnect.app.R
import com.yezdiconnect.app.ble.DeviceScanner
import com.yezdiconnect.app.ble.FoundDevice

/**
 * Dialog listing nearby/paired Bluetooth devices from [newScanner]; tapping one calls [onPick].
 * Asks for the Bluetooth permissions first when needed.
 */
@Composable
fun DevicePicker(
    title: String,
    scanningHint: String,
    idleHint: String,
    newScanner: (android.content.Context) -> DeviceScanner,
    onPick: (FoundDevice) -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val scanner = remember { newScanner(context) }
    var permitted by remember { mutableStateOf(Permissions.hasBluetooth(context)) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        permitted = Permissions.hasBluetooth(context)
    }
    val found by scanner.found.collectAsStateWithLifecycle()
    val scanning by scanner.scanning.collectAsStateWithLifecycle()

    DisposableEffect(permitted) {
        if (!permitted) launcher.launch(Permissions.bluetooth) else scanner.start()
        onDispose { scanner.stop() }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = YezdiColors.Surface,
        title = { Text(title) },
        text = {
            Column {
                when {
                    !scanner.bluetoothAvailable -> Text(stringResource(R.string.obd_no_bluetooth))
                    !permitted -> Text(stringResource(R.string.obd_need_permission))
                    !scanner.bluetoothOn -> Text(stringResource(R.string.obd_bluetooth_off))
                    else -> {
                        Text(
                            if (scanning) scanningHint else idleHint,
                            style = MaterialTheme.typography.bodySmall, color = YezdiColors.Muted,
                        )
                        LazyColumn(Modifier.heightIn(max = 360.dp).padding(top = 8.dp)) {
                            items(found, key = { it.device.address + it.ble }) { item ->
                                Column(
                                    Modifier.fillMaxWidth().clickable {
                                        scanner.stop()
                                        onPick(item)
                                        onDismiss()
                                    }.padding(vertical = 10.dp),
                                ) {
                                    Text(
                                        item.name,
                                        style = MaterialTheme.typography.titleMedium,
                                        color = if (item.likely) YezdiColors.Accent else YezdiColors.Text,
                                    )
                                    Text(
                                        listOfNotNull(
                                            if (item.ble) "Bluetooth LE" else "Bluetooth",
                                            if (item.paired) "paired" else null,
                                            item.device.address,
                                        ).joinToString(" · "),
                                        style = MaterialTheme.typography.bodySmall, color = YezdiColors.Muted,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.close), color = YezdiColors.Muted) } },
    )
}
