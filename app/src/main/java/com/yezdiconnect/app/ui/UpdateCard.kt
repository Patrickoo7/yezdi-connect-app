package com.yezdiconnect.app.ui

import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.yezdiconnect.app.BuildConfig
import com.yezdiconnect.app.R
import com.yezdiconnect.app.update.AppUpdate
import com.yezdiconnect.app.update.UpdateState

/** The installed version, and a newer one when the rider looks for it. */
@Composable
fun UpdateCard(update: AppUpdate) {
    val state by update.state.collectAsStateWithLifecycle()
    SurfaceCard {
        Text(stringResource(R.string.update_version, BuildConfig.VERSION_NAME), style = MaterialTheme.typography.titleMedium)
        when (val s = state) {
            is UpdateState.Offer -> {
                Text(stringResource(R.string.update_offer, s.version), style = MaterialTheme.typography.bodyMedium)
                if (s.problem != null) {
                    Text(stringResource(s.problem), Modifier.padding(top = 8.dp), style = MaterialTheme.typography.bodyMedium, color = YezdiColors.Warn)
                }
                PrimaryButton(stringResource(R.string.update_install, s.version), onClick = update::install, Modifier.padding(vertical = 14.dp))
                Detail(stringResource(R.string.update_note))
            }
            is UpdateState.Loading -> Detail(stringResource(R.string.update_loading, s.offer.version, s.percent))
            is UpdateState.Installing -> Detail(stringResource(R.string.update_installing))
            UpdateState.Checking -> Detail(stringResource(R.string.update_checking))
            null, UpdateState.Newest, UpdateState.CheckFailed -> {
                if (s != null) Detail(stringResource(if (s == UpdateState.Newest) R.string.update_newest else R.string.update_check_failed))
                SecondaryButton(stringResource(R.string.update_check), onClick = update::check, Modifier.padding(top = 14.dp))
            }
        }
    }
}
