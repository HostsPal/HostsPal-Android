package net.hostspal.android.update

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.BatteryManager
import android.os.SystemClock
import android.util.Log
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import net.hostspal.android.BuildConfig
import net.hostspal.android.data.ConfigStore
import net.hostspal.android.data.Source
import net.hostspal.android.filter.ListParser
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.TimeUnit

/** Downloads the blocklists. A list is only replaced by a download that contains names. */
object ListUpdater {
    private const val TAG = "HostsPal"
    private const val PERIODIC = "update-lists"
    private const val NOW = "update-lists-now"
    private const val MAX_BYTES = 40L * 1024 * 1024

    /** Older than this, a list is overdue and [catchUp] fetches it. */
    const val MAX_AGE = 24L * 60 * 60 * 1000
    /** Pause between two attempts of [catchUp], e.g. if a server is down. */
    private const val RETRY_AFTER = 60L * 60 * 1000

    private val _running = MutableStateFlow(false)
    val running: StateFlow<Boolean> get() = _running

    /** About every 24 hours, not on low battery. */
    fun schedule(context: Context, replace: Boolean = false) {
        ConfigStore.init(context)
        val wifiOnly = ConfigStore.config.value.settings.updateOnWifiOnly
        val constraints = Constraints.Builder()
            .setRequiredNetworkType(if (wifiOnly) NetworkType.UNMETERED else NetworkType.CONNECTED)
            .setRequiresBatteryNotLow(true)
            .build()
        val req = PeriodicWorkRequestBuilder<UpdateWorker>(24, TimeUnit.HOURS, 2, TimeUnit.HOURS)
            .setConstraints(constraints)
            .build()
        WorkManager.getInstance(context).enqueueUniquePeriodicWork(
            PERIODIC, if (replace) ExistingPeriodicWorkPolicy.UPDATE else ExistingPeriodicWorkPolicy.KEEP, req
        )
    }

    /** Update now, on any network. */
    fun runNow(context: Context) {
        val req = OneTimeWorkRequestBuilder<UpdateWorker>()
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork(NOW, ExistingWorkPolicy.REPLACE, req)
    }

    /** A date in the future (clock changed) counts as overdue. */
    fun isOverdue(last: Long, now: Long = System.currentTimeMillis()): Boolean = now - last !in 0 until MAX_AGE

    /** The settings allow downloads on the current network. */
    fun networkAllowed(context: Context): Boolean {
        val cm = context.getSystemService(ConnectivityManager::class.java)
        val caps = cm.getNetworkCapabilities(cm.activeNetwork ?: return false) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) &&
            (!ConfigStore.config.value.settings.updateOnWifiOnly || caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED))
    }

    internal fun batteryOk(context: Context): Boolean {
        val bm = context.getSystemService(BatteryManager::class.java)
        return bm.isCharging || bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY) !in 0..15
    }

    @Volatile private var lastAttempt = 0L

    /** Fetches overdue lists, because Android may put off the scheduled run for days. Blocks. */
    fun catchUp(context: Context) {
        ConfigStore.init(context)
        if (ConfigStore.config.value.sources.none { it.enabled && isOverdue(it.lastUpdated) }) return
        if (!networkAllowed(context) || !batteryOk(context)) return
        synchronized(this) {
            val now = SystemClock.elapsedRealtime()
            if (lastAttempt != 0L && now - lastAttempt < RETRY_AFTER) return
            lastAttempt = now
        }
        updateAll(context, onlyOverdue = true)
    }

    private val updating = Any()

    /** Downloads all enabled sources; true if every download worked. */
    fun updateAll(context: Context, onlyOverdue: Boolean = false): Boolean = synchronized(updating) {
        ConfigStore.init(context)
        _running.value = true
        try {
            var allOk = true
            for (source in ConfigStore.config.value.sources.filter { it.enabled && (!onlyOverdue || isOverdue(it.lastUpdated)) }) {
                val result = download(source)
                ConfigStore.update { c ->
                    c.copy(sources = c.sources.map { s ->
                        if (s.id != source.id) s
                        else if (result.error == null) s.copy(lastUpdated = System.currentTimeMillis(), entryCount = result.count, lastError = null)
                        else s.copy(lastError = result.error)
                    })
                }
                if (result.error != null) allOk = false
            }
            ConfigStore.cleanUpLists()
            allOk
        } finally {
            _running.value = false
        }
    }

    private class Result(val count: Int, val error: String?)

    private fun download(source: Source): Result {
        val target = ConfigStore.listFile(source.id)
        val tmp = File(target.parentFile, "${source.id}.download")
        return try {
            val conn = URL(source.url).openConnection() as HttpURLConnection
            conn.connectTimeout = 20_000
            conn.readTimeout = 30_000
            conn.setRequestProperty("User-Agent", "HostsPal-Android/${BuildConfig.VERSION_NAME}")
            try {
                val code = conn.responseCode
                if (code != 200) return Result(0, "HTTP $code")
                conn.inputStream.use { input ->
                    tmp.outputStream().use { out ->
                        val buf = ByteArray(64 * 1024)
                        var total = 0L
                        while (true) {
                            val n = input.read(buf)
                            if (n < 0) break
                            total += n
                            if (total > MAX_BYTES) return Result(0, "List larger than 40 MB")
                            out.write(buf, 0, n)
                        }
                    }
                }
            } finally {
                conn.disconnect()
            }
            val count = tmp.bufferedReader().use { ListParser.parse(it).size }
            if (count == 0) return Result(0, "No entries found")
            if (!tmp.renameTo(target)) {
                target.delete()
                if (!tmp.renameTo(target)) return Result(0, "Could not save the list")
            }
            Result(count, null)
        } catch (e: Exception) {
            Log.w(TAG, "download ${source.url} failed", e)
            Result(0, e.message ?: e.javaClass.simpleName)
        } finally {
            tmp.delete()
        }
    }
}

class UpdateWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result =
        if (ListUpdater.updateAll(applicationContext)) Result.success()
        else if (runAttemptCount < 2) Result.retry()
        else Result.success()   // keep the last working lists; the status shows the error
}
