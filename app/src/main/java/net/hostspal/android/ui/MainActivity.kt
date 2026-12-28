package net.hostspal.android.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.VpnService
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableIntState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch
import net.hostspal.android.BuildConfig
import net.hostspal.android.R
import net.hostspal.android.data.ConfigStore
import net.hostspal.android.update.AppUpdater
import net.hostspal.android.update.ListUpdater
import net.hostspal.android.vpn.Protection
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : ComponentActivity() {

    companion object {
        const val EXTRA_START_PROTECTION = "start_protection"
        const val EXTRA_OPEN_UPDATES = "open_updates"
    }

    private val vpnPermission = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        refreshSetup()
        if (Protection.isPrepared(this)) startAndAskForNotifications()
        else Toast.makeText(this, R.string.vpn_denied, Toast.LENGTH_LONG).show()
    }

    private val notificationPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { refreshSetup() }

    /** State of the setup dialog, refreshed when the user comes back from Android's settings. */
    private val setup = mutableStateOf(SetupState(vpn = true, notifications = true))
    private val showSetup = mutableStateOf(false)

    private val exportLauncher = registerForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri == null) return@registerForActivityResult
        runCatching {
            contentResolver.openOutputStream(uri, "wt")!!.use { it.write(ConfigStore.exportJson().toByteArray()) }
        }.onSuccess { toast(getString(R.string.exported)) }
            .onFailure { toast(getString(R.string.import_failed, it.message ?: "")) }
    }

    private val importLauncher = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@registerForActivityResult
        runCatching {
            val text = contentResolver.openInputStream(uri)!!.use { it.readBytes().toString(Charsets.UTF_8) }
            ConfigStore.importJson(text)
        }.onSuccess {
            toast(getString(R.string.imported))
            ListUpdater.runNow(this)
            // "Only on Wi-Fi" may differ in the imported settings
            ListUpdater.schedule(this, replace = true)
            if (BuildConfig.UPDATE_CHECK) AppUpdater.schedule(this, replace = true)
        }.onFailure { toast(getString(R.string.import_failed, it.message ?: "")) }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        ConfigStore.init(this)
        if (savedInstanceState == null && intent?.getBooleanExtra(EXTRA_OPEN_UPDATES, false) == true) openUpdates()

        // Show the setup dialog while a permission is missing
        refreshSetup()
        if (savedInstanceState == null) {
            if (intent?.getBooleanExtra(EXTRA_START_PROTECTION, false) == true) window.decorView.post { switchOn() }
            else {
                // "Install updates" is offered once; after that it is found under More
                val prefs = getSharedPreferences("app", MODE_PRIVATE)
                val offerInstall = setup.value.install == false && !prefs.getBoolean("install_offered", false)
                if (offerInstall) prefs.edit().putBoolean("install_offered", true).apply()
                if (!setup.value.complete || offerInstall) showSetup.value = true
            }
        }

        setContent {
            HostsPalTheme {
                AppScaffold(
                    openTab = openTab,
                    onSwitchOn = ::switchOn,
                    onExport = {
                        val stamp = SimpleDateFormat("yyyy-MM-dd", Locale.ROOT).format(Date())
                        exportLauncher.launch("hostspal-android-$stamp.json")
                    },
                    onImport = { importLauncher.launch(arrayOf("application/json", "text/plain", "*/*")) },
                )
                if (showSetup.value) SetupDialog(
                    state = setup.value,
                    onVpn = ::switchOn,
                    onNotifications = ::askForNotifications,
                    onInstall = { AppUpdater.openPermission(this) },
                    onDismiss = { showSetup.value = false },
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (intent.getBooleanExtra(EXTRA_START_PROTECTION, false)) switchOn()
        if (intent.getBooleanExtra(EXTRA_OPEN_UPDATES, false)) openUpdates()
    }

    /** The notification can be older than this process. */
    private fun openUpdates() {
        openTab.intValue = Tab.More.ordinal
        val status = AppUpdater.status.value
        if (BuildConfig.UPDATE_CHECK && (status is AppUpdater.Status.Idle || status is AppUpdater.Status.UpToDate))
            lifecycleScope.launch { AppUpdater.check(this@MainActivity) }
    }

    /** Tab to show; set when a notification opens the app. */
    private val openTab = mutableIntStateOf(-1)

    private fun switchOn() {
        val prepare = VpnService.prepare(this)
        if (prepare == null) {
            startAndAskForNotifications()
            return
        }
        try {
            vpnPermission.launch(prepare)
        } catch (e: Exception) {
            Toast.makeText(this, R.string.vpn_denied, Toast.LENGTH_LONG).show()
        }
    }

    override fun onResume() {
        super.onResume()
        refreshSetup()
    }

    private fun refreshSetup() {
        setup.value = SetupState(
            vpn = Protection.isPrepared(this),
            notifications = notificationsAllowed(),
            install = if (BuildConfig.UPDATE_CHECK && ConfigStore.config.value.settings.autoUpdate) AppUpdater.canInstall(this) else null,
        )
    }

    private fun notificationsAllowed() = Build.VERSION.SDK_INT < 33 ||
        ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    private fun startAndAskForNotifications() {
        Protection.start(this)
        // ask once, together with the first switch-on
        val prefs = getSharedPreferences("app", MODE_PRIVATE)
        if (!notificationsAllowed() && !prefs.getBoolean("notifications_asked", false)) askForNotifications()
    }

    private fun askForNotifications() {
        if (Build.VERSION.SDK_INT < 33 || notificationsAllowed()) return
        val prefs = getSharedPreferences("app", MODE_PRIVATE)
        val askedBefore = prefs.getBoolean("notifications_asked", false)
        if (askedBefore && !shouldShowRequestPermissionRationale(Manifest.permission.POST_NOTIFICATIONS)) {
            // Android no longer asks: open the notification settings
            runCatching {
                startActivity(Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, packageName))
            }
        } else {
            prefs.edit().putBoolean("notifications_asked", true).apply()
            notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    private fun toast(text: String) = Toast.makeText(this, text, Toast.LENGTH_SHORT).show()
}

internal enum class Tab(val label: Int) { Status(R.string.tab_status), Log(R.string.tab_log), Lists(R.string.tab_lists), Entries(R.string.tab_entries), More(R.string.tab_more) }

@Composable
private fun AppScaffold(openTab: MutableIntState, onSwitchOn: () -> Unit, onExport: () -> Unit, onImport: () -> Unit) {
    var tab by rememberSaveable { mutableIntStateOf(0) }
    LaunchedEffect(openTab.intValue) {
        if (openTab.intValue >= 0) { tab = openTab.intValue; openTab.intValue = -1 }
    }
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val showMessage: (String) -> Unit = { msg -> scope.launch { snackbar.showSnackbar(msg) } }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbar) },
        bottomBar = {
            NavigationBar {
                Tab.entries.forEachIndexed { i, t ->
                    NavigationBarItem(
                        selected = tab == i,
                        onClick = { tab = i },
                        icon = {
                            Icon(
                                when (t) {
                                    Tab.Status -> Icons.Filled.Home
                                    Tab.Log -> Icons.Filled.Lock
                                    Tab.Lists -> Icons.AutoMirrored.Filled.List
                                    Tab.Entries -> Icons.Filled.Edit
                                    Tab.More -> Icons.Filled.Settings
                                },
                                contentDescription = null,
                            )
                        },
                        label = { TabLabel(stringResource(t.label)) },
                    )
                }
            }
        },
    ) { padding ->
        Box(Modifier.padding(padding)) {
            when (Tab.entries[tab]) {
                Tab.Status -> StatusScreen(onSwitchOn)
                Tab.Log -> LogScreen(showMessage)
                Tab.Lists -> ListsScreen()
                Tab.Entries -> EntriesScreen()
                Tab.More -> MoreScreen(onExport, onImport)
            }
        }
    }
}

/** One line that shrinks until it fits, for long words and large system fonts. */
@Composable
private fun TabLabel(text: String) {
    val style = LocalTextStyle.current
    var scale by remember(text, style, LocalDensity.current) { mutableFloatStateOf(1f) }
    Text(
        text, maxLines = 1, softWrap = false,
        style = style.copy(fontSize = style.fontSize * scale, letterSpacing = style.letterSpacing * scale),
        onTextLayout = { if (it.didOverflowWidth && scale > 0.4f) scale *= 0.94f },
    )
}
