package com.yezdiconnect.app.ui

import android.Manifest
import android.annotation.SuppressLint
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.yezdiconnect.app.R
import com.yezdiconnect.app.YezdiApp
import com.yezdiconnect.app.diag.CrashReporter
import com.yezdiconnect.app.diag.DiagReport
import com.yezdiconnect.app.map.MapKey

@Composable
fun SetupScreen(app: YezdiApp) {
    val context = LocalContext.current
    // Bumped on resume and after dialogs, so statuses refresh after returning from system settings.
    var refresh by remember { mutableIntStateOf(0) }
    LifecycleResumeEffect(Unit) { refresh++; onPauseOrDispose { } }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { refresh++ }

    val hasLocation = remember(refresh) { Permissions.hasLocation(context) }
    val hasBluetooth = remember(refresh) { Permissions.hasBluetooth(context) }
    val hasPostNotifications = remember(refresh) { Permissions.hasPostNotifications(context) }
    val hasNotificationAccess = remember(refresh) { Permissions.hasNotificationAccess(context) }
    val canComeBack = remember(refresh) { Permissions.canComeBack(context) }
    val ignoresBatteryLimits = remember(refresh) { Permissions.ignoresBatteryOptimizations(context) }
    val lastCrash = remember(refresh) { CrashReporter.lastCrash(app.filesDir) }
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        ScreenHeader(stringResource(R.string.tab_setup), stringResource(R.string.setup_subtitle))
        if (lastCrash != null) {
            CrashCard(
                onShare = { DiagReport.share(context, app) },
                onDismiss = {
                    CrashReporter.clear(app.filesDir)
                    refresh++
                },
            )
        }
        SectionLabel(stringResource(R.string.section_permissions))
        PermissionItem(
            title = stringResource(R.string.perm_location),
            why = stringResource(R.string.perm_location_why),
            granted = hasLocation,
        ) { launcher.launch(Permissions.location) }

        if (Build.VERSION.SDK_INT >= 31) {
            PermissionItem(
                title = stringResource(R.string.perm_bluetooth),
                why = stringResource(R.string.perm_bluetooth_why),
                granted = hasBluetooth,
            ) { launcher.launch(Permissions.bluetooth) }
        }

        if (Build.VERSION.SDK_INT >= 33) {
            PermissionItem(
                title = stringResource(R.string.perm_notifications),
                why = stringResource(R.string.perm_notifications_why),
                granted = hasPostNotifications,
            ) { launcher.launch(arrayOf(Manifest.permission.POST_NOTIFICATIONS)) }
        }

        PermissionItem(
            title = stringResource(R.string.perm_notification_access),
            why = stringResource(R.string.perm_notification_access_why),
            granted = hasNotificationAccess,
        ) { context.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) }

        PermissionItem(
            title = stringResource(R.string.perm_come_back),
            why = stringResource(R.string.perm_come_back_why),
            granted = canComeBack,
        ) { context.startActivity(Permissions.comeBackSettings(context)) }

        PermissionItem(
            title = stringResource(R.string.perm_battery),
            why = stringResource(R.string.perm_battery_why),
            granted = ignoresBatteryLimits,
        ) {
            @SuppressLint("BatteryLife") // a ride/navigation companion must keep running with the screen off
            val intent = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:${context.packageName}"))
            context.startActivity(intent)
        }

        // One UI also has its own sleep lists on top of Android's battery optimization.
        if (Build.MANUFACTURER.equals("samsung", ignoreCase = true)) {
            SectionLabel(stringResource(R.string.samsung_battery_title))
            SurfaceCard {
                NumberedStep(1, stringResource(R.string.samsung_step_unrestricted))
                NumberedStep(2, stringResource(R.string.samsung_step_never_sleeping), Modifier.padding(top = 10.dp))
                PrimaryButton(
                    stringResource(R.string.open_app_settings),
                    onClick = {
                        context.startActivity(
                            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}")),
                        )
                    },
                    modifier = Modifier.padding(top = 14.dp),
                )
            }
        }

        SectionLabel(stringResource(R.string.map_guide_title))
        MapKeyItem(app.mapKey)

        SectionLabel(stringResource(R.string.offline_title))
        SurfaceCard {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Detail(stringResource(R.string.offline_intro))
                NumberedStep(1, stringResource(R.string.offline_step_1))
                NumberedStep(2, stringResource(R.string.offline_step_2))
                NumberedStep(3, stringResource(R.string.offline_step_3))
                NumberedStep(4, stringResource(R.string.offline_step_4))
                SecondaryButton(
                    stringResource(R.string.offline_open),
                    onClick = { context.openGoogleMaps(Uri.parse("https://www.google.com/maps/@?api=1&map_action=map")) },
                )
            }
        }

        SectionLabel(stringResource(R.string.update_title))
        UpdateCard(app.appUpdate)

        SectionLabel(stringResource(R.string.section_help))
        SurfaceCard {
            Text(stringResource(R.string.diag_intro), style = MaterialTheme.typography.bodySmall, color = YezdiColors.Muted)
            PrimaryButton(
                stringResource(R.string.diag_share),
                onClick = { DiagReport.share(context, app) },
                modifier = Modifier.padding(top = 14.dp),
            )
        }
    }
}

@Composable
private fun MapKeyItem(mapKey: MapKey) {
    val key by mapKey.value.collectAsStateWithLifecycle()
    var showGuide by rememberSaveable { mutableStateOf(false) }
    SurfaceCard {
        Text(
            stringResource(if (key == null) R.string.map_missing else R.string.map_key_added),
            style = MaterialTheme.typography.bodySmall, color = YezdiColors.Muted,
        )
        SecondaryButton(
            stringResource(if (key == null) R.string.map_set_up else R.string.map_key_change),
            onClick = { showGuide = true },
            Modifier.padding(top = 14.dp),
        )
    }
    if (showGuide) MapKeySheet(mapKey, onDismiss = { showGuide = false })
}

/** Shown at the top of Setup after the app crashed, so the crash details can be sent. */
@Composable
private fun CrashCard(onShare: () -> Unit, onDismiss: () -> Unit) {
    SurfaceCard {
        Text(stringResource(R.string.crash_title), style = MaterialTheme.typography.titleMedium, color = YezdiColors.Error)
        Text(stringResource(R.string.crash_body), style = MaterialTheme.typography.bodySmall, color = YezdiColors.Muted)
        PrimaryButton(stringResource(R.string.diag_share), onClick = onShare, modifier = Modifier.padding(top = 12.dp))
        TextButton(onClick = onDismiss, modifier = Modifier.padding(top = 4.dp)) {
            Text(stringResource(R.string.crash_dismiss), color = YezdiColors.Muted)
        }
    }
}

@Composable
private fun PermissionItem(title: String, why: String, granted: Boolean, onGrant: () -> Unit) {
    SurfaceCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleMedium)
                Text(why, style = MaterialTheme.typography.bodySmall, color = YezdiColors.Muted)
            }
            if (granted) {
                Text(
                    stringResource(R.string.granted),
                    color = YezdiColors.Ok,
                    style = MaterialTheme.typography.labelLarge,
                    modifier = Modifier.padding(start = 12.dp),
                )
            } else {
                Button(
                    onClick = onGrant,
                    modifier = Modifier.padding(start = 12.dp),
                    shape = MaterialTheme.shapes.small,
                    colors = ButtonDefaults.buttonColors(containerColor = YezdiColors.Accent, contentColor = YezdiColors.OnAccent),
                ) { Text(stringResource(R.string.grant), style = MaterialTheme.typography.labelLarge) }
            }
        }
    }
}
