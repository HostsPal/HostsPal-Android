package net.hostspal.android.ui

import android.content.Context
import android.content.Intent
import android.provider.Settings
import android.text.format.DateFormat
import android.text.format.DateUtils
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import net.hostspal.android.R
import net.hostspal.android.data.ConfigStore
import net.hostspal.android.update.ListUpdater
import net.hostspal.android.vpn.Protection
import java.text.NumberFormat
import java.time.LocalDate
import androidx.compose.runtime.saveable.rememberSaveable
import net.hostspal.android.data.DnsStats

@Composable
fun StatusScreen(onSwitchOn: () -> Unit) {
    val context = LocalContext.current
    val state by Protection.state.collectAsState()
    val config by ConfigStore.config.collectAsState()
    val updating by ListUpdater.running.collectAsState()
    var today by remember { mutableStateOf(DnsStats.Counts.ZERO) }
    var total by remember { mutableStateOf(DnsStats.Counts.ZERO) }
    var day by remember { mutableStateOf("") }
    var since by remember { mutableStateOf("") }
    var strictPrivateDns by remember { mutableStateOf(false) }
    var waitsForWifi by remember { mutableStateOf(false) }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }

    // Opened with overdue lists: fetch them right away
    LaunchedEffect(Unit) {
        withContext(Dispatchers.IO) { runCatching { ListUpdater.catchUp(context.applicationContext) } }
    }
    LaunchedEffect(Unit) {
        while (true) {
            day = LocalDate.now().toString()
            today = Protection.stats.day(day)
            total = Protection.stats.total()
            since = Protection.stats.since
            strictPrivateDns = isStrictPrivateDns(context)
            waitsForWifi = ConfigStore.config.value.settings.updateOnWifiOnly && !ListUpdater.networkAllowed(context)
            now = System.currentTimeMillis()
            delay(2000)
        }
    }

    val nf = remember { NumberFormat.getIntegerInstance() }
    val lastUpdate = config.sources.filter { it.enabled }.maxOfOrNull { it.lastUpdated } ?: 0L

    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        // --- switch ---
        val accent by animateColorAsState(
            when {
                state.paused -> Brand.Warn
                state.running -> Brand.Teal
                else -> Brand.Off
            }, label = "accent"
        )
        Card(
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
            shape = RoundedCornerShape(24.dp),
        ) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .clickable { if (state.running) Protection.stop(context) else onSwitchOn() }
                    .padding(20.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Image(
                    painterResource(R.drawable.hostspal_mark), null,
                    Modifier
                        .size(56.dp)
                        .alpha(if (state.running) 1f else 0.45f)
                )
                Column(Modifier.weight(1f).padding(horizontal = 16.dp)) {
                    Text(
                        when {
                            state.paused -> stringResource(R.string.status_paused, DateFormat.getTimeFormat(context).format(state.pausedUntil))
                            state.running -> stringResource(R.string.status_on)
                            else -> stringResource(R.string.status_off)
                        },
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(8.dp).clip(CircleShape).background(accent))
                        Spacer(Modifier.size(8.dp))
                        Text(
                            stringResource(
                                when {
                                    state.paused -> R.string.status_paused_text
                                    state.running -> R.string.status_protected
                                    else -> R.string.status_unprotected
                                }
                            ),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                Switch(checked = state.running, onCheckedChange = { if (it) onSwitchOn() else Protection.stop(context) })
            }
        }

        if (state.running) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                if (state.paused) {
                    Button(onClick = { Protection.resume(context) }, Modifier.weight(1f)) { Text(stringResource(R.string.resume)) }
                } else {
                    OutlinedButton(onClick = { Protection.pause(context, 5) }, Modifier.weight(1f)) { Text(stringResource(R.string.pause_5)) }
                    OutlinedButton(onClick = { Protection.pause(context, 60) }, Modifier.weight(1f)) { Text(stringResource(R.string.pause_60)) }
                }
            }
        }

        // --- statistics ---
        Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            val tile = Modifier.weight(1f).fillMaxHeight()
            StatTile(stringResource(R.string.stats_today), shortDate(context, day), today, nf, tile)
            StatTile(
                stringResource(R.string.stats_total),
                shortDate(context, since)?.let { stringResource(R.string.stats_since, it) }, total, nf, tile,
            )
        }
        var explain by rememberSaveable { mutableStateOf(false) }
        Text(
            stringResource(if (explain) R.string.stats_explain else R.string.stats_what),
            style = MaterialTheme.typography.bodySmall,
            color = if (explain) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.primary,
            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).clickable { explain = !explain }
                .padding(horizontal = 4.dp, vertical = 2.dp),
        )

        // --- private DNS warning ---
        if (strictPrivateDns) {
            Notice(
                text = stringResource(R.string.private_dns_warning),
                action = stringResource(R.string.open_settings),
                warn = true,
            ) { openSettings(context, Settings.ACTION_WIRELESS_SETTINGS) }
        }

        // --- lists ---
        Spacer(Modifier.height(8.dp))
        Section {
            Text(
                if (lastUpdate > 0) stringResource(R.string.lists_updated, relativeTime(lastUpdate, now))
                else stringResource(R.string.lists_never),
                style = MaterialTheme.typography.bodyLarge,
            )
            // Why the lists are old: an error, or no Wi-Fi so far
            val error = config.sources.firstOrNull { it.enabled && it.lastError != null }?.lastError
            if (error != null) Text(
                stringResource(R.string.list_status_error, error),
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error,
            ) else if (waitsForWifi && lastUpdate > 0 && ListUpdater.isOverdue(lastUpdate, now)) Text(
                stringResource(R.string.lists_wait_wifi),
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            val enabledLists = config.sources.count { it.enabled }
            if (state.blockedNames > 0) Text(
                pluralStringResource(R.plurals.lists_hosts, enabledLists, enabledLists, nf.format(state.blockedNames)),
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (state.blockedNames == 0 && lastUpdate == 0L) {
                Spacer(Modifier.height(4.dp))
                Text(stringResource(R.string.status_no_lists), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Spacer(Modifier.height(4.dp))
            LinkRow(stringResource(if (updating) R.string.updating else R.string.update_now), enabled = !updating) {
                ListUpdater.runNow(context)
            }
        }

        // --- always-on tip (Android 10+ tells whether it is set up) ---
        val prefs = remember { context.getSharedPreferences("app", Context.MODE_PRIVATE) }
        var tipDismissed by remember { mutableStateOf(prefs.getBoolean("always_on_tip_done", false)) }
        if (state.running && state.alwaysOn != true && !tipDismissed) {
            Notice(
                text = stringResource(R.string.always_on_hint),
                action = stringResource(R.string.vpn_settings),
                warn = false,
                secondAction = stringResource(R.string.hint_done),
                onSecondAction = { prefs.edit().putBoolean("always_on_tip_done", true).apply(); tipDismissed = true },
            ) { openSettings(context, Settings.ACTION_VPN_SETTINGS) }
        }
    }
}

@Composable
fun Section(content: @Composable () -> Unit) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        shape = RoundedCornerShape(20.dp),
    ) {
        Column(Modifier.fillMaxWidth().padding(16.dp)) { content() }
    }
}

@Composable
private fun Notice(
    text: String, action: String, warn: Boolean,
    secondAction: String? = null, onSecondAction: () -> Unit = {},
    onAction: () -> Unit,
) {
    Card(
        colors = CardDefaults.cardColors(
            containerColor = if (warn) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.secondaryContainer,
            contentColor = if (warn) MaterialTheme.colorScheme.onErrorContainer else MaterialTheme.colorScheme.onSecondaryContainer,
        ),
        shape = RoundedCornerShape(20.dp),
    ) {
        Column(Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 14.dp, bottom = 4.dp)) {
            Text(text, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(end = 8.dp))
            Row(Modifier.align(Alignment.End)) {
                if (secondAction != null) TextButton(onClick = onSecondAction) { Text(secondAction) }
                TextButton(onClick = onAction) { Text(action) }
            }
        }
    }
}

/** Private DNS with a provider name bypasses the VPN's DNS server. */
private fun isStrictPrivateDns(context: Context): Boolean = try {
    Settings.Global.getString(context.contentResolver, "private_dns_mode") == "hostname"
} catch (_: Exception) {
    false
}

private fun openSettings(context: Context, action: String) {
    try {
        context.startActivity(Intent(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    } catch (_: Exception) {
        context.startActivity(Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}

/** ISO day in the date format of the phone, null if there is none yet. */
private fun shortDate(context: Context, day: String): String? = runCatching {
    val start = LocalDate.parse(day).atStartOfDay(java.time.ZoneId.systemDefault()).toInstant()
    DateFormat.getDateFormat(context).format(java.util.Date.from(start))
}.getOrNull()

@Composable
private fun StatTile(label: String, date: String?, c: DnsStats.Counts, nf: NumberFormat, modifier: Modifier) {
    Card(
        modifier,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        shape = RoundedCornerShape(20.dp),
    ) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 14.dp)) {
            Text(label, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(date.orEmpty(), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(
                nf.format(c.blocked), style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.SemiBold,
                maxLines = 1, modifier = Modifier.padding(top = 4.dp),
            )
            Text(stringResource(R.string.stats_blocked_share, c.percent), style = MaterialTheme.typography.bodyMedium)
            Text(
                stringResource(R.string.stats_of_queries, nf.format(c.queries)), style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
