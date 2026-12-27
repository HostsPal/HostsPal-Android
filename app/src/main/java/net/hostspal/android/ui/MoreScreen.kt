package net.hostspal.android.ui

import android.content.Intent
import android.net.Uri
import android.os.Build
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.launch
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleResumeEffect
import net.hostspal.android.BuildConfig
import net.hostspal.android.R
import net.hostspal.android.data.ConfigStore
import net.hostspal.android.data.Settings
import net.hostspal.android.dns.DotServers
import net.hostspal.android.filter.IpAddress
import net.hostspal.android.update.AppUpdater
import net.hostspal.android.update.ListUpdater
import net.hostspal.android.vpn.Protection

private val presets = listOf(
    R.string.upstream_cf_security to Settings.DEFAULT_UPSTREAM,
    R.string.upstream_cf to "1.1.1.1,1.0.0.1",
    R.string.upstream_quad9 to "9.9.9.9,149.112.112.112",
    R.string.upstream_network to Settings.NETWORK_DNS,
)

@Composable
fun MoreScreen(onExport: () -> Unit, onImport: () -> Unit) {
    val context = LocalContext.current
    val config by ConfigStore.config.collectAsState()
    val settings = config.settings
    var showLicenses by remember { mutableStateOf(false) }

    fun setSettings(change: (Settings) -> Settings) = ConfigStore.update { it.copy(settings = change(it.settings)) }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        // --- settings ---
        Text(stringResource(R.string.settings), style = MaterialTheme.typography.titleLarge)
        Section {
            Text(stringResource(R.string.upstream_title), style = MaterialTheme.typography.titleSmall)
            val presetMatch = presets.firstOrNull { same(it.second, settings.upstreamDns) }
            var custom by remember { mutableStateOf(presetMatch == null) }
            var customText by remember { mutableStateOf(if (presetMatch == null) settings.upstreamDns else "") }
            presets.forEach { (label, value) ->
                RadioRow(stringResource(label), selected = !custom && presetMatch?.second == value) {
                    custom = false
                    setSettings { it.copy(upstreamDns = value) }
                }
            }
            RadioRow(stringResource(R.string.upstream_custom), selected = custom) { custom = true }
            if (custom) {
                val parts = customText.split(',', ' ', ';').filter { it.isNotBlank() }
                val valid = parts.isNotEmpty() && parts.all { IpAddress.isValid(it) }
                OutlinedTextField(
                    customText,
                    { text ->
                        customText = text
                        val p = text.split(',', ' ', ';').filter { it.isNotBlank() }
                        if (p.isNotEmpty() && p.all { IpAddress.isValid(it) }) setSettings { it.copy(upstreamDns = p.joinToString(",")) }
                    },
                    label = { Text(stringResource(R.string.upstream_custom_hint)) },
                    isError = customText.isNotBlank() && !valid,
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                )
            }
            val dot = remember(settings.upstreamDns) { DotServers.target(settings.upstreamDns) }
            val encryption by Protection.encryption.collectAsState()
            Spacer(Modifier.size(8.dp))
            SwitchRow(stringResource(R.string.encrypt_dns), settings.encryptDns && dot != null, enabled = dot != null) { on ->
                setSettings { it.copy(encryptDns = on) }
            }
            val blocked = dot != null && settings.encryptDns && encryption == Protection.Encryption.BLOCKED
            Text(
                when {
                    dot == null && settings.upstreamDns == Settings.NETWORK_DNS -> stringResource(R.string.encrypt_dns_network)
                    dot == null -> stringResource(R.string.encrypt_dns_unknown)
                    !settings.encryptDns -> stringResource(R.string.encrypt_dns_off)
                    blocked -> stringResource(R.string.encrypt_dns_blocked)
                    encryption == Protection.Encryption.ON -> stringResource(R.string.encrypt_dns_active, dot.host)
                    else -> stringResource(R.string.encrypt_dns_on)
                },
                style = MaterialTheme.typography.bodySmall,
                color = if (blocked) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                stringResource(R.string.upstream_local_hint), style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 8.dp),
            )
        }
        Section {
            SwitchRow(stringResource(R.string.start_on_boot), settings.startOnBoot) { on -> setSettings { it.copy(startOnBoot = on) } }
            SwitchRow(stringResource(R.string.show_notification), settings.showNotification) { on -> setSettings { it.copy(showNotification = on) } }
            if (!settings.showNotification) Text(
                stringResource(R.string.show_notification_off), style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(bottom = 6.dp),
            )
            SwitchRow(stringResource(R.string.wifi_only), settings.updateOnWifiOnly) { on ->
                setSettings { it.copy(updateOnWifiOnly = on) }
                ListUpdater.schedule(context, replace = true)
                if (BuildConfig.UPDATE_CHECK) AppUpdater.schedule(context, replace = true)
            }
        }

        // Per-app languages need Android 13
        if (Build.VERSION.SDK_INT >= 33) Section {
            LinkRow(stringResource(R.string.language)) {
                runCatching {
                    context.startActivity(Intent(android.provider.Settings.ACTION_APP_LOCALE_SETTINGS, Uri.fromParts("package", context.packageName, null)))
                }
            }
        }

        // --- app updates ---
        Text(stringResource(R.string.updates), style = MaterialTheme.typography.titleLarge)
        if (BuildConfig.UPDATE_CHECK) UpdatesSection(settings.autoUpdate) { on -> setSettings { it.copy(autoUpdate = on) } }
        else Section {
            Text(stringResource(R.string.version, BuildConfig.VERSION_NAME), style = MaterialTheme.typography.bodyLarge)
            Text(
                stringResource(R.string.update_fdroid), style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp),
            )
        }

        // --- data ---
        Text(stringResource(R.string.data), style = MaterialTheme.typography.titleLarge)
        Section {
            LinkRow(stringResource(R.string.export), onClick = onExport)
            LinkRow(stringResource(R.string.import_), onClick = onImport)
        }

        // --- about ---
        Text(stringResource(R.string.about), style = MaterialTheme.typography.titleLarge)
        Section {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Image(painterResource(R.drawable.hostspal_mark), null, Modifier.size(48.dp))
                Column(Modifier.padding(start = 14.dp)) {
                    Text("HostsPal", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Text(stringResource(R.string.version, BuildConfig.VERSION_NAME), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            Spacer(Modifier.size(12.dp))
            Text(stringResource(R.string.about_text), style = MaterialTheme.typography.bodyMedium)
            Text("© 2026 HostsPal · MIT License", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 8.dp))
            Spacer(Modifier.size(4.dp))
            LinkRow(stringResource(R.string.website)) {
                runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://hostspal.net"))) }
            }
            LinkRow(stringResource(R.string.licenses)) { showLicenses = true }
        }
        Section {
            Text(stringResource(R.string.warranty_title), style = MaterialTheme.typography.titleSmall)
            Spacer(Modifier.size(4.dp))
            Text(stringResource(R.string.warranty_text), style = MaterialTheme.typography.bodyMedium)
        }
        Section {
            Text(stringResource(R.string.limits_title), style = MaterialTheme.typography.titleSmall)
            Spacer(Modifier.size(4.dp))
            Text(stringResource(R.string.limits_text), style = MaterialTheme.typography.bodyMedium)
        }
    }

    if (showLicenses) LicensesDialog { showLicenses = false }
}

private fun same(a: String, b: String) =
    a.split(',').map { it.trim() }.filter { it.isNotEmpty() } == b.split(',').map { it.trim() }.filter { it.isNotEmpty() } ||
        a.substringBefore(',').trim() == b.trim()

@Composable
private fun RadioRow(label: String, selected: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().selectable(selected, onClick = onClick, role = Role.RadioButton).padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = selected, onClick = null)
        Text(label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(start = 12.dp))
    }
}

@Composable
private fun SwitchRow(label: String, checked: Boolean, enabled: Boolean = true, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(enabled = enabled) { onChange(!checked) }.padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f).padding(end = 12.dp))
        Switch(checked = checked, onCheckedChange = onChange, enabled = enabled)
    }
}


@Composable
private fun LicensesDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val text = remember {
        listOf("legal/LICENSE", "legal/THIRD-PARTY-NOTICES.md", "legal/Apache-2.0.txt").joinToString("\n\n────────────\n\n") { path ->
            runCatching { context.assets.open(path).bufferedReader().use { it.readText() } }.getOrDefault("")
        }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.licenses)) },
        text = {
            Column(Modifier.heightIn(max = 480.dp).verticalScroll(rememberScrollState())) {
                Text(
                    text, fontFamily = FontFamily.Monospace, fontSize = 11.sp, lineHeight = 15.sp,
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                )
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.close)) } },
    )
}

@Composable
private fun UpdatesSection(autoUpdate: Boolean, onAutoUpdate: (Boolean) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val status by AppUpdater.status.collectAsState()

    // Look again when the user comes back from Android's settings
    var canInstall by remember { mutableStateOf(AppUpdater.canInstall(context)) }
    LifecycleResumeEffect(Unit) {
        canInstall = AppUpdater.canInstall(context)
        onPauseOrDispose { }
    }

    Section {
        val st = status
        val found = when (st) {
            is AppUpdater.Status.Available -> st.manifest
            is AppUpdater.Status.Failed -> st.manifest
            else -> null
        }
        val busy = st is AppUpdater.Status.Checking || st is AppUpdater.Status.Downloading || st is AppUpdater.Status.Installing
        Text(
            when (st) {
                AppUpdater.Status.Idle -> stringResource(R.string.version, BuildConfig.VERSION_NAME)
                AppUpdater.Status.Checking -> stringResource(R.string.update_checking)
                AppUpdater.Status.UpToDate -> stringResource(R.string.update_current)
                is AppUpdater.Status.Available -> stringResource(R.string.update_available, st.manifest.version)
                is AppUpdater.Status.Downloading -> stringResource(R.string.update_downloading, st.manifest.version)
                is AppUpdater.Status.Installing -> stringResource(R.string.update_installing, st.manifest.version)
                is AppUpdater.Status.Failed -> stringResource(R.string.update_failed, st.message)
            },
            style = MaterialTheme.typography.bodyLarge,
            color = if (st is AppUpdater.Status.Failed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
        )
        found?.notes?.takeIf { it.isNotBlank() }?.let {
            Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp))
        }
        Spacer(Modifier.size(4.dp))
        if (found != null) {
            if (canInstall) LinkRow(stringResource(R.string.update_install, found.version)) {
                // The download goes on when the user switches tabs
                AppUpdater.installNow(context, found)
            }
            LinkRow(stringResource(R.string.update_browser)) { AppUpdater.openInBrowser(context, found) }
        } else {
            LinkRow(stringResource(R.string.update_check), enabled = !busy) { scope.launch { AppUpdater.check(context) } }
        }
        SwitchRow(stringResource(R.string.update_auto), autoUpdate, onChange = onAutoUpdate)
        if (!canInstall && (autoUpdate || found != null)) {
            Text(
                stringResource(R.string.update_permission), style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(top = 4.dp),
            )
            LinkRow(stringResource(R.string.update_allow)) { AppUpdater.openPermission(context) }
        }
        Text(
            stringResource(R.string.update_info), style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp),
        )
    }
}
