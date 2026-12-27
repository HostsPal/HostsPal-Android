package net.hostspal.android.ui

import android.os.Build
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import net.hostspal.android.R

/** [install] is null if HostsPal does not update itself. */
data class SetupState(val vpn: Boolean, val notifications: Boolean, val install: Boolean? = null) {
    /** Automatic updates are optional. */
    val complete get() = vpn && notifications
    val allDone get() = complete && install != false
}

/** Shown at start while a permission is missing. */
@Composable
fun SetupDialog(
    state: SetupState,
    onVpn: () -> Unit,
    onNotifications: () -> Unit,
    onInstall: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.setup_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Text(stringResource(R.string.setup_text), style = MaterialTheme.typography.bodyMedium)
                SetupRow(stringResource(R.string.setup_vpn), state.vpn, onVpn)
                if (Build.VERSION.SDK_INT >= 33) SetupRow(stringResource(R.string.setup_notifications), state.notifications, onNotifications)
                if (state.install != null) SetupRow(stringResource(R.string.setup_install), state.install, onInstall)
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(if (state.allDone) R.string.setup_close else R.string.setup_later))
            }
        },
    )
}

@Composable
private fun SetupRow(text: String, done: Boolean, onAllow: () -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(text, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f).padding(end = 12.dp))
        if (done) {
            Icon(
                Icons.Filled.CheckCircle, stringResource(R.string.setup_done),
                tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(28.dp),
            )
        } else {
            FilledTonalButton(onClick = onAllow) { Text(stringResource(R.string.setup_allow)) }
        }
    }
}
