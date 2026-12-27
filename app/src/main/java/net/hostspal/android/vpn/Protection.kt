package net.hostspal.android.vpn

import android.content.Context
import android.content.Intent
import android.net.VpnService
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import net.hostspal.android.data.Config
import net.hostspal.android.data.ConfigStore
import net.hostspal.android.data.DnsStats
import java.time.LocalDate
import net.hostspal.android.filter.FilterRules
import net.hostspal.android.filter.ListParser
import java.util.concurrent.atomic.AtomicLong

/** State shared by the VPN service, the UI, the tile and the notification. */
object Protection {
    private const val TAG = "HostsPal"
    private const val LOG_SIZE = 300

    data class State(
        val running: Boolean = false,
        /** Epoch millis until which filtering is paused; 0 = not paused. */
        val pausedUntil: Long = 0,
        val blockedNames: Int = 0,
        /** Set as Android's always-on VPN; null = unknown (below Android 10). */
        val alwaysOn: Boolean? = null,
        /** When protection was switched on (epoch millis); 0 = off. */
        val onSince: Long = 0,
    ) {
        val paused get() = running && pausedUntil > System.currentTimeMillis()
        val active get() = running && !paused
    }

    /** App that sent a query. */
    data class AppRef(val label: String, val pkg: String)

    /** One blocked name in the log; repeated queries raise [count]. */
    data class BlockedItem(val name: String, val lastTime: Long, val count: Int, val app: String? = null, val pkg: String? = null)

    /** How the last query reached the DNS server. */
    enum class Encryption {
        /** Not asked yet, or the server or the setting has no encryption. */
        NONE,
        ON,
        /** This network does not let DNS over TLS through: asked unencrypted. */
        BLOCKED,
    }

    private val _encryption = MutableStateFlow(Encryption.NONE)
    val encryption: StateFlow<Encryption> get() = _encryption

    internal fun setEncryption(e: Encryption) { if (_state.value.running) _encryption.value = e }

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> get() = _state

    private val _blocked = MutableStateFlow<List<BlockedItem>>(emptyList())
    val blocked: StateFlow<List<BlockedItem>> get() = _blocked

    /** Counters since protection was switched on. */
    val queriesSinceOn = AtomicLong()
    val blockedSinceOn = AtomicLong()

    /** Numbers per day, kept across restarts. */
    @Volatile
    var stats = DnsStats()
        private set

    @Synchronized
    fun loadStats(context: Context) {
        if (statsLoaded) return
        stats = DnsStats.fromJson(context.getSharedPreferences("stats", Context.MODE_PRIVATE).getString("days", null))
        statsLoaded = true
    }

    private var statsLoaded = false

    fun saveStats(context: Context) {
        if (!statsLoaded) return
        stats.prune(LocalDate.now().minusDays(DnsStats.KEEP_DAYS.toLong()).toString())
        context.getSharedPreferences("stats", Context.MODE_PRIVATE).edit().putString("days", stats.toJson()).apply()
    }

    /** Called for every DNS query the filter sees. */
    internal fun countQuery(blocked: Boolean) {
        queriesSinceOn.incrementAndGet()
        if (blocked) blockedSinceOn.incrementAndGet()
        stats.record(LocalDate.now().toString(), blocked)
    }

    @Volatile
    var rules: FilterRules = FilterRules.EMPTY
        private set

    internal fun setRunning(running: Boolean) {
        if (!running) _encryption.value = Encryption.NONE
        _state.update {
            when {
                running && !it.running -> {
                    queriesSinceOn.set(0); blockedSinceOn.set(0)
                    it.copy(running = true, onSince = System.currentTimeMillis())
                }
                running -> it
                else -> State(blockedNames = it.blockedNames)
            }
        }
    }

    internal fun setAlwaysOn(on: Boolean?) = _state.update { it.copy(alwaysOn = on) }

    internal fun setPausedUntil(until: Long) = _state.update { it.copy(pausedUntil = until) }

    /** Rebuilds the filter. */
    fun rebuildRules(config: Config = ConfigStore.config.value) {
        val started = System.currentTimeMillis()
        val lists = config.sources.filter { it.enabled }.mapNotNull { s ->
            val f = ConfigStore.listFile(s.id)
            if (!f.exists()) null else try {
                f.bufferedReader().use { ListParser.parse(it) }
            } catch (e: Exception) {
                Log.w(TAG, "list ${s.name} unreadable", e); null
            }
        }
        val own = config.entries.filter { it.enabled }.map { FilterRules.Companion.OwnEntry(it.host, it.address) }
        val built = FilterRules.build(lists, own, config.whitelist)
        rules = built
        _state.update { it.copy(blockedNames = built.blockedCount) }
        Log.i(TAG, "filter built: ${built.blockedCount} names in ${System.currentTimeMillis() - started} ms")
    }

    internal fun logBlocked(name: String, app: AppRef?) {
        val now = System.currentTimeMillis()
        _blocked.update { list ->
            val old = list.firstOrNull { it.name == name }
            val item = BlockedItem(name, now, (old?.count ?: 0) + 1, app?.label ?: old?.app, app?.pkg ?: old?.pkg)
            (listOf(item) + list.filter { it.name != name }).take(LOG_SIZE)
        }
    }

    fun clearLog() = _blocked.update { emptyList() }

    // --- commands ---

    /** HostsPal may set up a VPN; otherwise the activity must ask. */
    fun isPrepared(context: Context) = VpnService.prepare(context) == null

    fun start(context: Context) {
        val i = Intent(context, FilterVpnService::class.java).setAction(FilterVpnService.ACTION_START)
        context.startForegroundService(i)
    }

    fun stop(context: Context) = send(context, FilterVpnService.ACTION_STOP)

    fun pause(context: Context, minutes: Int) =
        send(context, FilterVpnService.ACTION_PAUSE) { putExtra(FilterVpnService.EXTRA_MINUTES, minutes) }

    fun resume(context: Context) = send(context, FilterVpnService.ACTION_RESUME)

    private fun send(context: Context, action: String, extras: Intent.() -> Unit = {}) {
        if (!_state.value.running) return
        context.startService(Intent(context, FilterVpnService::class.java).setAction(action).apply(extras))
    }
}
