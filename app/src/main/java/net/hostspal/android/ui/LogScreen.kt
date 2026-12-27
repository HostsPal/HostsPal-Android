package net.hostspal.android.ui

import android.text.format.DateFormat
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import net.hostspal.android.R
import net.hostspal.android.data.ConfigStore
import net.hostspal.android.vpn.Protection

/** Recently blocked names; "Allow" puts a name on the whitelist. */
@Composable
fun LogScreen(showMessage: (String) -> Unit) {
    val context = LocalContext.current
    val items by Protection.blocked.collectAsState()
    val config by ConfigStore.config.collectAsState()
    val timeFormat = DateFormat.getTimeFormat(context)

    Column(Modifier.fillMaxSize()) {
        Row(
            Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp, top = 16.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(stringResource(R.string.tab_log), style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
            if (items.isNotEmpty()) TextButton(onClick = { Protection.clearLog() }) { Text(stringResource(R.string.log_clear)) }
        }
        val logOn = config.settings.logBlocked
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(stringResource(R.string.log_switch), style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f).padding(end = 12.dp))
            Switch(checked = logOn, onCheckedChange = { on ->
                ConfigStore.update { it.copy(settings = it.settings.copy(logBlocked = on)) }
                if (!on) Protection.clearLog()
            })
        }
        if (!logOn) {
            Text(
                stringResource(R.string.log_off),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(20.dp),
            )
            return@Column
        }
        if (items.isEmpty()) {
            Text(
                stringResource(R.string.log_empty),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(20.dp),
            )
            return@Column
        }
        var byCount by rememberSaveable { mutableStateOf(true) }
        val total = items.sumOf { it.count }
        val nf = remember { java.text.NumberFormat.getIntegerInstance() }
        Text(
            stringResource(R.string.log_summary, nf.format(items.size), nf.format(total)),
            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 8.dp),
        )
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp)) {
            listOf(R.string.log_sort_count to true, R.string.log_sort_recent to false).forEachIndexed { i, (label, value) ->
                SegmentedButton(selected = byCount == value, onClick = { byCount = value }, shape = SegmentedButtonDefaults.itemShape(i, 2)) {
                    Text(stringResource(label))
                }
            }
        }
        val shown = if (byCount) items.sortedWith(compareByDescending<Protection.BlockedItem> { it.count }.thenByDescending { it.lastTime }) else items
        LazyColumn(Modifier.fillMaxSize()) {
            items(shown, key = { it.name }) { item ->
                val allowed = config.whitelist.any { item.name == it || item.name.endsWith(".$it") }
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Box(
                        Modifier.widthIn(min = 48.dp).clip(RoundedCornerShape(10.dp))
                            .background(MaterialTheme.colorScheme.secondaryContainer).padding(horizontal = 8.dp, vertical = 6.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            nf.format(item.count), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                        )
                    }
                    Column(Modifier.weight(1f)) {
                        Text(
                            item.name, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium,
                            maxLines = 2, overflow = TextOverflow.Ellipsis,
                        )
                        val meta = buildString {
                            append(context.getString(R.string.log_last, timeFormat.format(item.lastTime)))
                            item.app?.let { append(" · ").append(it) }
                        }
                        Text(meta, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        val pkg = item.pkg
                        if (pkg != null) {
                            val appAllowed = pkg in config.allowedApps
                            Text(
                                if (appAllowed) stringResource(R.string.log_app_allowed, item.app ?: pkg)
                                else stringResource(R.string.log_allow_app, item.app ?: pkg),
                                style = MaterialTheme.typography.labelLarge,
                                color = if (appAllowed) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.primary,
                                modifier = Modifier
                                    .padding(top = 2.dp)
                                    .clickable(enabled = !appAllowed) {
                                        setAllowed(pkg, true)
                                        showMessage(context.getString(R.string.log_app_allowed_msg, item.app ?: pkg))
                                    }
                                    .padding(vertical = 6.dp),
                            )
                        }
                    }
                    FilledTonalButton(
                        enabled = !allowed,
                        onClick = {
                            ConfigStore.update { c -> if (item.name in c.whitelist) c else c.copy(whitelist = c.whitelist + item.name) }
                            showMessage(context.getString(R.string.log_allowed, item.name))
                        },
                    ) { Text(stringResource(R.string.log_allow)) }
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            }
        }
    }
}
