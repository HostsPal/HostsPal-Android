package net.hostspal.android.ui

import android.text.format.DateUtils
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.Box
import net.hostspal.android.R
import net.hostspal.android.data.ConfigStore
import net.hostspal.android.data.SUGGESTED_LISTS
import net.hostspal.android.data.Source
import net.hostspal.android.data.SuggestedList
import net.hostspal.android.data.withList
import net.hostspal.android.update.ListUpdater
import java.text.NumberFormat

@Composable
fun ListsScreen() {
    val context = LocalContext.current
    val config by ConfigStore.config.collectAsState()
    var adding by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf<Source?>(null) }
    val nf = remember { NumberFormat.getIntegerInstance() }

    Box(Modifier.fillMaxSize()) {
        LazyColumn(Modifier.fillMaxSize(), contentPadding = androidx.compose.foundation.layout.PaddingValues(bottom = 96.dp)) {
            item {
                Column(Modifier.padding(start = 20.dp, end = 20.dp, top = 16.dp, bottom = 8.dp)) {
                    Text(stringResource(R.string.tab_lists), style = MaterialTheme.typography.titleLarge)
                    Spacer(Modifier.height(4.dp))
                    Text(stringResource(R.string.lists_intro), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            items(config.sources, key = { it.id }) { s ->
                Row(
                    Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp, top = 10.dp, bottom = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(s.name, style = MaterialTheme.typography.bodyLarge)
                        Text(s.url, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        val status = when {
                            s.lastError != null -> stringResource(R.string.list_status_error, s.lastError)
                            s.lastUpdated > 0 -> stringResource(
                                R.string.list_status_ok, nf.format(s.entryCount),
                                relativeTime(s.lastUpdated)
                            )
                            else -> stringResource(R.string.list_status_new)
                        }
                        Text(
                            status, style = MaterialTheme.typography.bodySmall,
                            color = if (s.lastError != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Switch(checked = s.enabled, onCheckedChange = { on ->
                        ConfigStore.update { c -> c.copy(sources = c.sources.map { if (it.id == s.id) it.copy(enabled = on) else it }) }
                        if (on && !ConfigStore.listFile(s.id).exists()) ListUpdater.runNow(context)
                    })
                    IconButton(onClick = { deleting = s }) { Icon(Icons.Filled.Delete, stringResource(R.string.list_delete)) }
                }
            }
        }
        ExtendedFloatingActionButton(
            onClick = { adding = true },
            icon = { Icon(Icons.Filled.Add, null) },
            text = { Text(stringResource(R.string.list_add)) },
            modifier = Modifier.align(Alignment.BottomEnd).padding(16.dp),
        )
    }

    if (adding) AddListDialog(
        sources = config.sources,
        onDismiss = { adding = false },
        onSuggested = { list ->
            ConfigStore.update { it.withList(list) }
            ListUpdater.runNow(context)
        },
    ) { name, url ->
        ConfigStore.update { c -> c.copy(sources = c.sources + Source(name = name, url = url)) }
        ListUpdater.runNow(context)
        adding = false
    }

    deleting?.let { s ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            text = { Text(stringResource(R.string.list_delete_confirm, s.name)) },
            confirmButton = {
                TextButton(onClick = {
                    ConfigStore.update { c -> c.copy(sources = c.sources.filter { it.id != s.id }) }
                    ConfigStore.cleanUpLists()
                    deleting = null
                }) { Text(stringResource(R.string.delete)) }
            },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}

/** Suggested lists, and fields for any other address. */
@Composable
private fun AddListDialog(
    sources: List<Source>,
    onDismiss: () -> Unit,
    onSuggested: (SuggestedList) -> Unit,
    onAdd: (String, String) -> Unit,
) {
    var own by rememberSaveable { mutableStateOf(false) }
    var name by rememberSaveable { mutableStateOf("") }
    var url by rememberSaveable { mutableStateOf("https://") }
    // Unencrypted downloads could be changed on the way
    val valid = url.startsWith("https://") && url.length > 12
    val notHttps = url.isNotEmpty() && !url.startsWith("https://") && !"https://".startsWith(url)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.list_add)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (own) {
                    OutlinedTextField(name, { name = it }, label = { Text(stringResource(R.string.list_name)) }, singleLine = true)
                    OutlinedTextField(url, { url = it.trim() }, label = { Text(stringResource(R.string.list_url)) }, singleLine = true,
                        isError = notHttps, supportingText = if (notHttps) {{ Text(stringResource(R.string.list_url_https)) }} else null)
                } else {
                    for (list in SUGGESTED_LISTS) SuggestedRow(list, active = sources.any { it.url == list.url && it.enabled }) { onSuggested(list) }
                    LinkRow(stringResource(R.string.list_own)) { own = true }
                }
            }
        },
        confirmButton = {
            if (own) TextButton(enabled = valid, onClick = {
                val n = name.trim().ifEmpty { android.net.Uri.parse(url).host ?: url }
                onAdd(n, url)
            }) { Text(stringResource(R.string.add)) }
            else TextButton(onClick = onDismiss) { Text(stringResource(R.string.done)) }
        },
        dismissButton = if (own) {{ TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } }} else null,
    )
}

@Composable
private fun SuggestedRow(list: SuggestedList, active: Boolean, onAdd: () -> Unit) {
    val nf = remember { NumberFormat.getIntegerInstance() }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        Column(Modifier.weight(1f)) {
            Text(list.name, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurface)
            Text(stringResource(R.string.list_size, nf.format(list.names)), style = MaterialTheme.typography.bodySmall)
            Text(stringResource(list.text), style = MaterialTheme.typography.bodySmall)
        }
        if (active) Icon(
            Icons.Filled.Check, stringResource(R.string.list_active, list.name),
            Modifier.padding(12.dp), tint = MaterialTheme.colorScheme.primary,
        ) else IconButton(onClick = onAdd) {
            Icon(Icons.Filled.Add, stringResource(R.string.list_add_named, list.name), tint = MaterialTheme.colorScheme.primary)
        }
    }
}
