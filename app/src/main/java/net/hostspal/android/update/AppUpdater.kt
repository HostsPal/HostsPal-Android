package net.hostspal.android.update

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.SystemClock
import android.util.Log
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import net.hostspal.android.BuildConfig
import net.hostspal.android.R
import net.hostspal.android.data.ConfigStore
import net.hostspal.android.ui.MainActivity
import net.hostspal.android.vpn.Protection
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.TimeUnit

/**
 * App updates from hostspal.net. Once a day the worker reads latest.json and installs a newer
 * version ([SelfInstaller]), or shows a notification if that is not allowed.
 */
object AppUpdater {
    private const val TAG = "HostsPal"
    private const val WORK = "app-update"
    private const val CHANNEL = "updates"
    private const val NOTIFICATION_ID = 2
    private const val MAX_FEED_BYTES = 256 * 1024
    const val PREF_RESTART = "restart_after_update"
    private const val PREF_NOTIFIED = "update_notified"
    private const val PREF_CHECKED = "lastUpdateCheck"

    sealed interface Status {
        data object Idle : Status
        data object Checking : Status
        data object UpToDate : Status
        data class Available(val manifest: UpdateManifest) : Status
        data class Downloading(val manifest: UpdateManifest) : Status
        data class Installing(val manifest: UpdateManifest) : Status
        /** [manifest]: found, but not installed. */
        data class Failed(val message: String, val manifest: UpdateManifest? = null) : Status
    }

    private val _status = MutableStateFlow<Status>(Status.Idle)
    val status: StateFlow<Status> get() = _status

    fun createChannel(context: Context) {
        val ch = NotificationChannel(CHANNEL, context.getString(R.string.channel_updates), NotificationManager.IMPORTANCE_DEFAULT)
        context.getSystemService(NotificationManager::class.java).createNotificationChannel(ch)
    }

    fun schedule(context: Context, replace: Boolean = false) {
        ConfigStore.init(context)
        val wifiOnly = ConfigStore.config.value.settings.updateOnWifiOnly
        val req = PeriodicWorkRequestBuilder<AppUpdateWorker>(24, TimeUnit.HOURS, 3, TimeUnit.HOURS)
            .setConstraints(
                Constraints.Builder()
                    .setRequiredNetworkType(if (wifiOnly) NetworkType.UNMETERED else NetworkType.CONNECTED)
                    .setRequiresBatteryNotLow(true)
                    .build()
            )
            .setInitialDelay(1, TimeUnit.HOURS)
            .build()
        WorkManager.getInstance(context).enqueueUniquePeriodicWork(
            WORK, if (replace) ExistingPeriodicWorkPolicy.UPDATE else ExistingPeriodicWorkPolicy.KEEP, req
        )
    }

    /** F-Droid build: F-Droid brings the updates. */
    fun cancel(context: Context) {
        WorkManager.getInstance(context).cancelUniqueWork(WORK)
    }

    fun canInstall(context: Context) = SelfInstaller.allowed(context)
    fun openPermission(context: Context) = SelfInstaller.openPermission(context)

    /** The manifest if it names a newer version. */
    suspend fun check(context: Context): UpdateManifest? = withContext(Dispatchers.IO) {
        _status.value = Status.Checking
        try {
            val m = UpdateManifest.parse(fetchText(UpdateManifest.FEED))
            context.getSharedPreferences("app", Context.MODE_PRIVATE).edit().putLong(PREF_CHECKED, System.currentTimeMillis()).apply()
            if (m.versionCode > BuildConfig.VERSION_CODE) {
                _status.value = Status.Available(m); m
            } else {
                _status.value = Status.UpToDate; null
            }
        } catch (e: Exception) {
            Log.w(TAG, "update check failed", e)
            _status.value = Status.Failed(e.message ?: e.javaClass.simpleName)
            null
        }
    }

    /** Opens the APK of [m] in the browser. */
    fun openInBrowser(context: Context, m: UpdateManifest) {
        // The VPN stops during the update; BootReceiver switches it on again
        SelfInstaller.setRestart(context, Protection.state.value.running)
        try {
            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(m.apkUrl)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (e: Exception) {
            _status.value = Status.Failed(e.message ?: e.javaClass.simpleName, m)
        }
    }

    private val installing = Mutex()

    /** Downloads, checks and installs [m]; false if that failed (see [status]). */
    suspend fun install(context: Context, m: UpdateManifest): Boolean {
        if (!installing.tryLock()) return true   // already on it
        try {
            return withContext(Dispatchers.IO) {
                val app = context.applicationContext
                try {
                    _status.value = Status.Downloading(m)
                    val apk = SelfInstaller.download(app, m)
                    try {
                        _status.value = Status.Installing(m)
                        SelfInstaller.install(app, apk)
                    } finally {
                        apk.delete()   // Android has its own copy
                    }
                    true
                } catch (e: CancellationException) {
                    _status.value = Status.Available(m)
                    throw e
                } catch (e: Exception) {
                    Log.w(TAG, "update to ${m.version} failed", e)
                    _status.value = Status.Failed(e.message ?: e.javaClass.simpleName, m)
                    false
                }
            }
        } finally {
            installing.unlock()
        }
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    /** The user tapped "Install". */
    fun installNow(context: Context, m: UpdateManifest) {
        val app = context.applicationContext
        scope.launch { install(app, m) }
    }

    /** Android asks for a confirmation. [confirm]: its dialog, if it is not on screen yet. */
    internal fun waitingForUser(context: Context, confirm: Intent?) {
        (_status.value as? Status.Installing)?.let { _status.value = Status.Available(it.manifest) }
        if (confirm != null) notify(
            context, context.getString(R.string.update_ready_title), context.getString(R.string.update_tap),
            PendingIntent.getActivity(context, 11, confirm, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT),
        )
    }

    /** [cancelled]: the user declined, which is not an error. */
    internal fun installFailed(message: String, cancelled: Boolean) {
        val m = when (val st = _status.value) {
            is Status.Installing -> st.manifest
            is Status.Available -> st.manifest
            else -> null
        }
        _status.value = if (cancelled && m != null) Status.Available(m) else Status.Failed(message, m)
    }

    private var lastAttempt = 0L

    /** Checks for a new version if Android put off the daily run. */
    internal suspend fun catchUp(context: Context) {
        if (!BuildConfig.UPDATE_CHECK) return
        val prefs = context.getSharedPreferences("app", Context.MODE_PRIVATE)
        if (!ListUpdater.isOverdue(prefs.getLong(PREF_CHECKED, 0))) return
        if (!ListUpdater.networkAllowed(context) || !ListUpdater.batteryOk(context)) return
        val now = SystemClock.elapsedRealtime()
        if (lastAttempt != 0L && now - lastAttempt < 60L * 60 * 1000) return
        lastAttempt = now
        runAutomatic(context)
    }

    /** The daily run: install a new version, or tell the user about it. */
    internal suspend fun runAutomatic(context: Context) {
        ConfigStore.init(context)
        val m = check(context) ?: return
        if (ConfigStore.config.value.settings.autoUpdate && SelfInstaller.allowed(context) && install(context, m)) return
        val prefs = context.getSharedPreferences("app", Context.MODE_PRIVATE)
        if (prefs.getInt(PREF_NOTIFIED, 0) == m.versionCode) return   // once per version
        prefs.edit().putInt(PREF_NOTIFIED, m.versionCode).apply()
        notifyAvailable(context, m)
    }

    // --- steps ---

    private fun fetchText(url: String): String {
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.connectTimeout = 15_000
        conn.readTimeout = 20_000
        conn.useCaches = false
        conn.setRequestProperty("User-Agent", "HostsPal-Android/${BuildConfig.VERSION_NAME}")
        try {
            if (conn.responseCode != 200) throw IllegalStateException("HTTP ${conn.responseCode}")
            return conn.inputStream.use { input ->
                val out = ByteArrayOutputStream()
                val buf = ByteArray(8192)
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    out.write(buf, 0, n)
                    if (out.size() > MAX_FEED_BYTES) throw IllegalStateException("latest.json too large")
                }
                out.toString("UTF-8")
            }
        } finally {
            conn.disconnect()
        }
    }

    // --- notifications ---

    internal fun notifyAvailable(context: Context, m: UpdateManifest) {
        val open = Intent(context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            .putExtra(MainActivity.EXTRA_OPEN_UPDATES, true)   // shows the notes and "Install"
        notify(context, context.getString(R.string.update_available_title, m.version), m.notes.ifBlank { context.getString(R.string.update_tap) },
            PendingIntent.getActivity(context, 10, open, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
    }

    internal fun notify(context: Context, title: String, text: String, tap: PendingIntent) {
        val n = Notification.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_shield)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(Notification.BigTextStyle().bigText(text))
            .setContentIntent(tap)
            .setAutoCancel(true)
            .build()
        try {
            context.getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, n)
        } catch (_: SecurityException) {
            // notifications not allowed
        }
    }
}

class AppUpdateWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        AppUpdater.runAutomatic(applicationContext)
        return Result.success()
    }
}
