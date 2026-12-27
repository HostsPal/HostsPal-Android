package net.hostspal.android.ui

import android.content.Intent
import android.content.pm.PackageManager
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import net.hostspal.android.R
import net.hostspal.android.data.Config
import net.hostspal.android.data.ConfigStore

private data class InstalledApp(val pkg: String, val label: String, val hint: Int? = null)

/** Google services, allowed by default, with the hint below the name. */
private val SYSTEM_SERVICES = Config.DEFAULT_ALLOWED_APPS.map { pkg ->
    pkg to when (pkg) {
        "com.google.android.projection.gearhead" -> R.string.apps_hint_android_auto
        "com.google.android.gms" -> R.string.apps_hint_play_services
        else -> R.string.apps_hint_google
    }
}

/** Apps with a launcher icon and the services above. */
private fun loadApps(pm: PackageManager, own: String): List<InstalledApp> {
    val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
    @Suppress("DEPRECATION")
    val launchable = pm.queryIntentActivities(intent, 0)
        .map { it.activityInfo.applicationInfo }
        .distinctBy { it.packageName }
        .filter { it.packageName != own }
        .associate { it.packageName to InstalledApp(it.packageName, pm.getApplicationLabel(it).toString()) }
    val services = SYSTEM_SERVICES.mapNotNull { (pkg, hint) ->
        @Suppress("DEPRECATION")
        val info = runCatching { pm.getApplicationInfo(pkg, 0) }.getOrNull() ?: return@mapNotNull null
        InstalledApp(pkg, pm.getApplicationLabel(info).toString(), hint)
    }
    return (launchable + services.associateBy { it.pkg }).values.toList()
}

/** All apps with a switch each. An allowed app is excluded from the VPN. */
@Composable
fun AppsPage() {
    val context = LocalContext.current
    val config by ConfigStore.config.collectAsState()
    var query by rememberSaveable { mutableStateOf("") }
    val apps by produceState<List<InstalledApp>?>(null) {
        value = withContext(Dispatchers.IO) { loadApps(context.packageManager, context.packageName) }
    }
    val allowed = config.allowedApps.toSet()

    Column(Modifier.fillMaxSize()) {
        Text(
            stringResource(R.string.apps_intro), style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp),
        )
        OutlinedTextField(
            query, { query = it },
            placeholder = { Text(stringResource(R.string.apps_search)) },
            leadingIcon = { Icon(Icons.Filled.Search, null) },
            trailingIcon = { if (query.isNotEmpty()) IconButton(onClick = { query = "" }) { Icon(Icons.Filled.Clear, null) } },
            singleLine = true,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp),
        )
        val list = apps
        if (list == null) {
            Box(Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            return@Column
        }
        // Allowed apps first; the order stays while switching
        val order = remember(list) { mutableStateOf(allowed) }
        val q = query.trim()
        val shown = list
            .filter { q.isEmpty() || it.label.contains(q, ignoreCase = true) || it.pkg.contains(q, ignoreCase = true) }
            .sortedWith(
                compareBy<InstalledApp> { it.pkg !in order.value }   // allowed first
                    .thenBy { it.hint == null }                       // then the system services
                    .thenBy { it.label.lowercase() }
            )
        LaunchedEffect(q) { order.value = ConfigStore.config.value.allowedApps.toSet() }

        if (allowed.isNotEmpty()) Text(
            stringResource(R.string.apps_allowed_count, allowed.size), style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(start = 20.dp, top = 4.dp, bottom = 4.dp),
        )
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
            items(shown, key = { it.pkg }) { app ->
                val on = app.pkg in allowed
                Row(
                    Modifier.fillMaxWidth().clickable { setAllowed(app.pkg, !on) }
                        .padding(start = 20.dp, end = 12.dp, top = 8.dp, bottom = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    AppIcon(app.pkg)
                    Spacer(Modifier.size(14.dp))
                    Column(Modifier.weight(1f)) {
                        Text(app.label, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(
                            if (on) stringResource(R.string.apps_bypass) else app.pkg,
                            style = MaterialTheme.typography.bodySmall,
                            color = if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1, overflow = TextOverflow.Ellipsis,
                        )
                        app.hint?.let {
                            Text(
                                stringResource(it), style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    Switch(checked = on, onCheckedChange = { setAllowed(app.pkg, it) })
                }
            }
        }
    }
}

fun setAllowed(pkg: String, on: Boolean) = ConfigStore.update { c ->
    when {
        on && pkg !in c.allowedApps -> c.copy(allowedApps = c.allowedApps + pkg)
        !on -> c.copy(allowedApps = c.allowedApps - pkg)
        else -> c
    }
}

@Composable
private fun AppIcon(pkg: String) {
    val context = LocalContext.current
    val icon by produceState<ImageBitmap?>(null, pkg) {
        value = withContext(Dispatchers.IO) {
            runCatching { context.packageManager.getApplicationIcon(pkg).toBitmap(96, 96).asImageBitmap() }.getOrNull()
        }
    }
    Box(Modifier.size(40.dp)) {
        icon?.let { Image(it, null, Modifier.size(40.dp)) }
    }
}
