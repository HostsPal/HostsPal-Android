package net.hostspal.android.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import net.hostspal.android.R
import net.hostspal.android.data.ConfigStore
import net.hostspal.android.data.Entry
import net.hostspal.android.filter.IpAddress
import net.hostspal.android.filter.ListParser

@Composable
fun EntriesScreen() {
    var page by rememberSaveable { mutableIntStateOf(0) }
    Column(Modifier.fillMaxSize()) {
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp)) {
            listOf(R.string.entries_apps, R.string.entries_own, R.string.entries_whitelist).forEachIndexed { i, label ->
                SegmentedButton(
                    selected = page == i, onClick = { page = i },
                    shape = SegmentedButtonDefaults.itemShape(i, 3),
                    icon = {},   // the check mark would take the room the longer labels need
                ) { Text(stringResource(label), maxLines = 1) }
            }
        }
        when (page) {
            0 -> AppsPage()
            1 -> OwnEntries()
            else -> Whitelist()
        }
    }
}

@Composable
private fun OwnEntries() {
    val config by ConfigStore.config.collectAsState()
    var editing by remember { mutableStateOf<Entry?>(null) }
    var creating by remember { mutableStateOf(false) }
    val groups = config.entries.groupBy { it.group }.toSortedMap(compareBy<String> { it.isEmpty() }.thenBy { it.lowercase() })

    Box(Modifier.fillMaxSize()) {
        if (config.entries.isEmpty()) {
            Text(
                stringResource(R.string.entries_empty), style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(20.dp),
            )
        }
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 96.dp)) {
            groups.forEach { (group, entries) ->
                item(key = "g:$group") {
                    Text(
                        group.ifEmpty { stringResource(R.string.no_group) },
                        style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(start = 20.dp, top = 16.dp, bottom = 4.dp),
                    )
                }
                items(entries.sortedBy { it.host }, key = { it.id }) { e ->
                    Row(
                        Modifier.fillMaxWidth().clickable { editing = e }.padding(start = 20.dp, end = 12.dp, top = 8.dp, bottom = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(e.host, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                            val detail = buildString {
                                append(if (e.isBlock) stringResource(R.string.entry_blocked) else "→ ${e.address}")
                                if (e.comment.isNotBlank()) append(" · ").append(e.comment)
                            }
                            Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Switch(checked = e.enabled, onCheckedChange = { on ->
                            ConfigStore.update { c -> c.copy(entries = c.entries.map { if (it.id == e.id) it.copy(enabled = on) else it }) }
                        })
                    }
                }
            }
        }
        ExtendedFloatingActionButton(
            onClick = { creating = true },
            icon = { Icon(Icons.Filled.Add, null) },
            text = { Text(stringResource(R.string.entry_add)) },
            modifier = Modifier.align(Alignment.BottomEnd).padding(16.dp),
        )
    }

    if (creating || editing != null) {
        EntryDialog(
            entry = editing,
            onDismiss = { creating = false; editing = null },
            onDelete = editing?.let { e -> { ConfigStore.update { c -> c.copy(entries = c.entries.filter { it.id != e.id }) }; editing = null } },
            onSave = { saved ->
                ConfigStore.update { c ->
                    val entries = if (c.entries.any { it.id == saved.id }) c.entries.map { if (it.id == saved.id) saved else it } else c.entries + saved
                    val groups = if (saved.group.isNotBlank() && saved.group !in c.groups) c.groups + saved.group else c.groups
                    c.copy(entries = entries, groups = groups)
                }
                creating = false; editing = null
            },
        )
    }
}

@Composable
private fun EntryDialog(entry: Entry?, onDismiss: () -> Unit, onDelete: (() -> Unit)?, onSave: (Entry) -> Unit) {
    var host by remember { mutableStateOf(entry?.host ?: "") }
    var address by remember { mutableStateOf(entry?.address ?: "") }
    var group by remember { mutableStateOf(entry?.group ?: "") }
    var comment by remember { mutableStateOf(entry?.comment ?: "") }
    val normalized = ListParser.normalize(host)
    val hostError = host.isNotBlank() && normalized == null
    val addressError = address.isNotBlank() && !IpAddress.isValid(address)

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(if (entry == null) R.string.entry_add else R.string.entry_edit)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    host, { host = it.trim() }, label = { Text(stringResource(R.string.entry_host)) }, singleLine = true,
                    isError = hostError, supportingText = if (hostError) {{ Text(stringResource(R.string.entry_invalid_host)) }} else null,
                )
                OutlinedTextField(
                    address, { address = it.trim() }, label = { Text(stringResource(R.string.entry_address)) }, singleLine = true,
                    isError = addressError, supportingText = if (addressError) {{ Text(stringResource(R.string.entry_invalid_address)) }} else null,
                )
                OutlinedTextField(group, { group = it }, label = { Text(stringResource(R.string.entry_group)) }, singleLine = true)
                OutlinedTextField(comment, { comment = it }, label = { Text(stringResource(R.string.entry_comment)) }, singleLine = true)
            }
        },
        confirmButton = {
            TextButton(enabled = normalized != null && !addressError, onClick = {
                val base = entry ?: Entry(host = normalized!!)
                onSave(base.copy(host = normalized!!, address = address, group = group.trim(), comment = comment.trim()))
            }) { Text(stringResource(R.string.save)) }
        },
        dismissButton = {
            Row {
                if (onDelete != null) TextButton(onClick = onDelete) { Text(stringResource(R.string.delete)) }
                TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) }
            }
        },
    )
}

@Composable
private fun Whitelist() {
    val config by ConfigStore.config.collectAsState()
    var adding by remember { mutableStateOf(false) }
    Box(Modifier.fillMaxSize()) {
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 96.dp)) {
            item {
                Text(
                    stringResource(if (config.whitelist.isEmpty()) R.string.whitelist_empty else R.string.whitelist_intro),
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
                )
                if (config.whitelist.isEmpty()) Text(
                    stringResource(R.string.whitelist_intro), style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 20.dp),
                )
            }
            items(config.whitelist.sorted(), key = { it }) { name ->
                Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(name, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                    IconButton(onClick = { ConfigStore.update { c -> c.copy(whitelist = c.whitelist - name) } }) {
                        Icon(Icons.Filled.Delete, stringResource(R.string.delete))
                    }
                }
            }
        }
        ExtendedFloatingActionButton(
            onClick = { adding = true },
            icon = { Icon(Icons.Filled.Add, null) },
            text = { Text(stringResource(R.string.whitelist_add)) },
            modifier = Modifier.align(Alignment.BottomEnd).padding(16.dp),
        )
    }
    if (adding) {
        var name by remember { mutableStateOf("") }
        val normalized = ListParser.normalize(name)
        AlertDialog(
            onDismissRequest = { adding = false },
            title = { Text(stringResource(R.string.whitelist_add)) },
            text = {
                OutlinedTextField(
                    name, { name = it.trim() }, label = { Text(stringResource(R.string.entry_host)) }, singleLine = true,
                    isError = name.isNotBlank() && normalized == null,
                )
            },
            confirmButton = {
                TextButton(enabled = normalized != null, onClick = {
                    ConfigStore.update { c -> if (normalized!! in c.whitelist) c else c.copy(whitelist = c.whitelist + normalized) }
                    adding = false
                }) { Text(stringResource(R.string.add)) }
            },
            dismissButton = { TextButton(onClick = { adding = false }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}
