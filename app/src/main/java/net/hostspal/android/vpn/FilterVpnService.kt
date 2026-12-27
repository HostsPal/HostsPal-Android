package net.hostspal.android.vpn

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.Network
import android.net.VpnService
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.service.quicksettings.TileService
import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import android.system.StructPollfd
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import net.hostspal.android.R
import net.hostspal.android.data.ConfigStore
import net.hostspal.android.data.Settings
import net.hostspal.android.dns.DnsMessage
import net.hostspal.android.dns.DotClient
import net.hostspal.android.dns.DotServers
import net.hostspal.android.dns.PlainDns
import net.hostspal.android.dns.UdpPacket
import net.hostspal.android.filter.Decision
import net.hostspal.android.filter.LocalNames
import net.hostspal.android.ui.MainActivity
import net.hostspal.android.update.AppUpdater
import net.hostspal.android.update.ListUpdater
import java.io.FileDescriptor
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.net.InetAddress
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

/**
 * Local DNS-only VPN: only its virtual DNS server is routed into the tunnel, all other traffic
 * stays outside. Blocked names are answered here, everything else goes to the upstream server.
 */
class FilterVpnService : VpnService() {

    companion object {
        const val ACTION_START = "net.hostspal.android.START"
        const val ACTION_STOP = "net.hostspal.android.STOP"
        const val ACTION_PAUSE = "net.hostspal.android.PAUSE"
        const val ACTION_RESUME = "net.hostspal.android.RESUME"
        const val EXTRA_MINUTES = "minutes"

        const val CHANNEL_ID = "protection"
        private const val NOTIFICATION_ID = 1
        private const val TAG = "HostsPal"

        private const val VPN_ADDRESS = "10.111.222.1"
        private const val VPN_DNS = "10.111.222.2"
        private const val UPSTREAM_TIMEOUT_MS = 2500

        fun createChannel(context: Context) {
            val nm = context.getSystemService(NotificationManager::class.java)
            val ch = NotificationChannel(CHANNEL_ID, context.getString(R.string.channel_protection), NotificationManager.IMPORTANCE_LOW)
            ch.setShowBadge(false)
            nm.createNotificationChannel(ch)
        }
    }

    private var tun: ParcelFileDescriptor? = null
    private var establishedAt = 0L
    private var worker: Thread? = null
    private var wakePipe: Array<FileDescriptor>? = null
    private var forwarders: ThreadPoolExecutor? = null
    private val main = Handler(Looper.getMainLooper())
    private var scope: CoroutineScope? = null
    private val resumeTask = Runnable { resumeFiltering() }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val action = intent?.action
        if (tun == null && (action == ACTION_PAUSE || action == ACTION_RESUME)) {
            stopSelf()      // nothing to pause: switched off meanwhile
            return START_NOT_STICKY
        }
        when (action) {
            ACTION_STOP -> { shutDown(); return START_NOT_STICKY }
            ACTION_PAUSE -> { pauseFiltering(intent.getIntExtra(EXTRA_MINUTES, 5)); return START_STICKY }
            ACTION_RESUME -> { resumeFiltering(); return START_STICKY }
        }
        // ACTION_START, a restart by the system (null intent) or "always-on VPN"
        try { startForegroundCompat() } catch (e: Exception) {
            // Android refuses this from the background, e.g. without the VPN permission
            Log.w(TAG, "foreground start refused", e)
            shutDown()
            return START_NOT_STICKY
        }
        Protection.setAlwaysOn(if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) isAlwaysOn else null)
        if (tun == null && !establish()) {
            shutDown()
            return START_NOT_STICKY
        }
        applyNotificationSetting()
        return START_STICKY
    }

    override fun onRevoke() {
        // Another VPN took over. Called on a different thread.
        main.post { shutDown() }
    }

    override fun onDestroy() {
        stopTunnel()
        super.onDestroy()
    }

    // --- tunnel ---

    /** Builds the tunnel again, e.g. after the allowed apps changed. A running pause stays. */
    private fun reconnect() {
        if (tun == null) return
        val pausedUntil = Protection.state.value.pausedUntil
        stopTunnel()
        if (!establish(reconnect = true)) {
            shutDown()
            return
        }
        val left = pausedUntil - System.currentTimeMillis()
        if (left > 0) {
            Protection.setPausedUntil(pausedUntil)
            main.postDelayed(resumeTask, left)
        }
        applyNotificationSetting()
    }

    /** The filter loop ended by itself: build a new tunnel, or give up if that does not last. */
    private fun tunnelLost(fd: ParcelFileDescriptor) {
        if (tun !== fd) return
        Log.w(TAG, "tunnel lost")
        if (SystemClock.elapsedRealtime() - establishedAt < 10_000) shutDown() else reconnect()
    }

    @OptIn(FlowPreview::class)
    private fun establish(reconnect: Boolean = false): Boolean {
        ConfigStore.init(this)
        Protection.loadStats(this)
        val builder = Builder()
            .setSession(getString(R.string.app_name))
            .setMtu(1500)
            .addAddress(VPN_ADDRESS, 24)
            .addDnsServer(VPN_DNS)
            .addRoute(VPN_DNS, 32)
            // Without an IPv6 address Android would block all IPv6 traffic
            .allowFamily(OsConstants.AF_INET6)
            .setBlocking(false)
            .setConfigureIntent(openAppIntent())
        // Our own traffic must not loop through the VPN
        try { builder.addDisallowedApplication(packageName) } catch (_: Exception) { }
        // Allowed apps bypass the filter
        for (pkg in ConfigStore.config.value.allowedApps) {
            if (pkg == packageName) continue
            try { builder.addDisallowedApplication(pkg) } catch (_: Exception) { /* not installed */ }
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) builder.setMetered(false)

        val fd = try { builder.establish() } catch (e: Exception) {
            Log.e(TAG, "VPN could not be established", e); null
        } ?: return false
        tun = fd
        establishedAt = SystemClock.elapsedRealtime()

        Protection.setRunning(true)
        if (!reconnect) Protection.setPausedUntil(0)
        requestTileUpdate()

        // Up to 16 queries at once, no threads while idle
        forwarders = ThreadPoolExecutor(16, 16, 30, TimeUnit.SECONDS, ArrayBlockingQueue(512), ThreadPoolExecutor.DiscardOldestPolicy())
            .apply { allowCoreThreadTimeOut(true) }
        watchNetwork(true)
        val pipe = Os.pipe()
        wakePipe = pipe
        worker = Thread({ runLoop(fd, pipe[0]) }, "dns-filter").apply { start() }

        // Rebuild the filter when lists, own entries or the whitelist change
        val s = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        scope = s
        s.launch {
            // Until the filter is ready, queries are simply forwarded
            Protection.rebuildRules()
            main.post { updateNotification() }
            // Save the day statistics once a minute (and when protection stops)
            launch {
                while (true) {
                    kotlinx.coroutines.delay(60_000)
                    Protection.saveStats(this@FilterVpnService)
                }
            }
            // Overdue lists and app updates
            launch(Dispatchers.IO) {
                while (true) {
                    kotlinx.coroutines.delay(5 * 60_000)
                    try {
                        ListUpdater.catchUp(this@FilterVpnService)
                        AppUpdater.catchUp(this@FilterVpnService)
                    } catch (e: kotlinx.coroutines.CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        Log.w(TAG, "catching up failed", e)     // uncaught, this would end the whole app
                    }
                }
            }
            // Allowed apps changed: set the tunnel up again
            launch {
                ConfigStore.config.map { it.allowedApps.toSet() }.distinctUntilChanged().drop(1).debounce(800)
                    .collect { main.post { reconnect() } }
            }
            // Notification switched on or off in the settings
            launch {
                ConfigStore.config.map { it.settings.showNotification }.distinctUntilChanged().drop(1)
                    .collect { main.post { applyNotificationSetting() } }
            }
            ConfigStore.config
                .map { c -> Triple(c.sources.map { Triple(it.id, it.enabled, it.lastUpdated) }, c.entries, c.whitelist) }
                .distinctUntilChanged()
                .drop(1)
                .debounce(400)
                .collect {
                    Protection.rebuildRules()
                    main.post { updateNotification() }
                }
        }
        // Lists not downloaded yet (first start, new source): fetch them now
        if (ConfigStore.config.value.sources.any { it.enabled && !ConfigStore.listFile(it.id).exists() })
            ListUpdater.runNow(this)
        return true
    }

    private fun runLoop(fd: ParcelFileDescriptor, wake: FileDescriptor) {
        val input = FileInputStream(fd.fileDescriptor)
        val output = FileOutputStream(fd.fileDescriptor)
        val buf = ByteArray(32767)
        val tunPoll = StructPollfd().apply { this.fd = fd.fileDescriptor; events = OsConstants.POLLIN.toShort() }
        val wakePoll = StructPollfd().apply { this.fd = wake; events = OsConstants.POLLIN.toShort() }
        var stopped = false
        try {
            while (true) {
                tunPoll.revents = 0; wakePoll.revents = 0
                try { Os.poll(arrayOf(tunPoll, wakePoll), -1) } catch (e: ErrnoException) {
                    if (e.errno == OsConstants.EINTR) continue else throw e
                }
                if (wakePoll.revents.toInt() != 0) { stopped = true; break }      // stop requested
                val events = tunPoll.revents.toInt()
                // The interface is gone, poll would return at once forever
                if (events and (OsConstants.POLLERR or OsConstants.POLLHUP or OsConstants.POLLNVAL) != 0) break
                if (events and OsConstants.POLLIN == 0) continue
                val n = input.read(buf)
                if (n <= 0) continue
                val packet = UdpPacket.parse(buf, n) ?: continue
                if (packet.dstPort != 53) continue
                // One odd query must not end filtering for the whole phone
                try { handle(packet, output) } catch (e: Exception) { Log.w(TAG, "query not handled", e) }
            }
        } catch (e: Exception) {
            Log.w(TAG, "filter loop ended", e)
        }
        if (!stopped) main.post { tunnelLost(fd) }
    }

    private fun handle(packet: UdpPacket, output: FileOutputStream) {
        val query = packet.payload
        val q = DnsMessage.parseQuery(query)
        if (q != null && !Protection.state.value.paused) {
            when (val d = Protection.rules.decide(q.name)) {
                Decision.Block -> {
                    Protection.countQuery(blocked = true)
                    if (ConfigStore.config.value.settings.logBlocked) Protection.logBlocked(q.name, appFor(packet))
                    write(output, packet.reply(DnsMessage.blockedResponse(query, q)))
                    return
                }
                is Decision.Redirect -> {
                    Protection.countQuery(blocked = false)
                    write(output, packet.reply(DnsMessage.redirectResponse(query, q, d.address, d.ipv6)))
                    return
                }
                Decision.Allow -> Unit
            }
        }
        Protection.countQuery(blocked = false)
        forwarders?.execute { forward(packet, output, q) }
    }

    private val appNames = java.util.concurrent.ConcurrentHashMap<Int, Protection.AppRef>()

    /** The app that asked (Android 10+), or null. */
    private fun appFor(packet: UdpPacket): Protection.AppRef? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return null
        return try {
            val cm = getSystemService(android.net.ConnectivityManager::class.java)
            val uid = cm.getConnectionOwnerUid(
                OsConstants.IPPROTO_UDP,
                java.net.InetSocketAddress(InetAddress.getByAddress(packet.srcAddr), packet.srcPort),
                java.net.InetSocketAddress(InetAddress.getByAddress(packet.dstAddr), packet.dstPort),
            )
            if (uid < android.os.Process.FIRST_APPLICATION_UID) null else appNames.getOrPut(uid) {
                val pm = packageManager
                // Google packages share a UID: name the one that can be allowed
                val pkgs = pm.getPackagesForUid(uid) ?: return null
                val pkg = pkgs.firstOrNull { it == "com.google.android.gms" } ?: pkgs.firstOrNull() ?: return null
                val label = try { pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString() } catch (_: Exception) { pkg }
                Protection.AppRef(label, pkg)
            }
        } catch (_: Exception) {
            null
        }
    }

    private val dot = DotClient { address, host -> DotClient.tlsConnect(address, host) { protect(it) } }

    /** Home network names go to the network's DNS server, all others to the configured one, encrypted if possible. */
    private fun forward(packet: UdpPacket, output: FileOutputStream, q: DnsMessage.Query?) {
        val answer = try { resolve(packet.payload, q?.name) } catch (e: Exception) {
            Log.w(TAG, "query failed", e); null     // uncaught, this would end the whole app
        }
        if (answer != null && answer.size <= UdpPacket.MAX_PAYLOAD) write(output, packet.reply(answer))
        else if (q != null) write(output, packet.reply(DnsMessage.servFail(packet.payload, q)))
    }

    private fun resolve(query: ByteArray, name: String?): ByteArray? {
        if (name != null && LocalNames.isLocal(name)) askPlain(query, networkDns())?.let { return it }
        val servers = upstreamServers()
        val settings = ConfigStore.config.value.settings
        val target = if (settings.encryptDns) DotServers.target(settings.upstreamDns) else null
        if (target == null) {
            Protection.setEncryption(Protection.Encryption.NONE)
            return askPlain(query, servers)
        }
        return when (val r = dot.query(target.host, target.addresses, query)) {
            is DotClient.Result.Answer -> r.data.also { Protection.setEncryption(Protection.Encryption.ON) }
            DotClient.Result.NoAnswer -> null
            is DotClient.Result.Unavailable -> askPlain(query, servers)?.also {
                dot.plainWorked(r)
                Protection.setEncryption(Protection.Encryption.BLOCKED)
            }
        }
    }

    private fun askPlain(query: ByteArray, servers: List<InetAddress>): ByteArray? {
        for (server in servers) PlainDns.ask(query, server, UPSTREAM_TIMEOUT_MS) { protect(it) }?.let { return it }
        return null
    }

    /** The configured servers; Cloudflare 1.1.1.2 is the fallback for the network's DNS. */
    private fun upstreamServers(): List<InetAddress> {
        val setting = ConfigStore.config.value.settings.upstreamDns
        val fallback = DotServers.addresses(Settings.DEFAULT_UPSTREAM)
        return if (setting == Settings.NETWORK_DNS) networkDns() + fallback
        else DotServers.addresses(setting).ifEmpty { fallback }
    }

    /** The old connection is dead, and the new network may allow DNS over TLS. */
    private val networkCallback = object : ConnectivityManager.NetworkCallback() {
        private var last: Network? = null
        override fun onAvailable(network: Network) {
            if (network == last) return
            last = network
            networkDnsCache = null
            dot.reset()
        }
    }
    private var networkCallbackRegistered = false

    private fun watchNetwork(on: Boolean) {
        if (on == networkCallbackRegistered) return
        val cm = getSystemService(ConnectivityManager::class.java)
        try {
            if (on) cm.registerDefaultNetworkCallback(networkCallback) else cm.unregisterNetworkCallback(networkCallback)
            networkCallbackRegistered = on
        } catch (e: Exception) {
            Log.w(TAG, "network callback", e)
        }
    }

    @Volatile private var networkDnsCache: Pair<Long, List<InetAddress>>? = null

    /** DNS servers of the current Wi-Fi or mobile network. */
    private fun networkDns(): List<InetAddress> {
        val now = android.os.SystemClock.elapsedRealtime()
        networkDnsCache?.let { (time, list) -> if (now - time < 5_000) return list }
        val list = try {
            val cm = getSystemService(android.net.ConnectivityManager::class.java)
            val candidates = listOfNotNull(cm.activeNetwork) + cm.allNetworks.toList()
            val net = candidates.firstOrNull { n ->
                val caps = cm.getNetworkCapabilities(n)
                caps != null && !caps.hasTransport(android.net.NetworkCapabilities.TRANSPORT_VPN) &&
                    caps.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET)
            }
            net?.let { cm.getLinkProperties(it)?.dnsServers }.orEmpty()
                .filter { !it.isLoopbackAddress && it.hostAddress != VPN_DNS }
        } catch (_: Exception) {
            emptyList()
        }
        networkDnsCache = now to list
        return list
    }

    private fun write(output: FileOutputStream, bytes: ByteArray) {
        try {
            synchronized(output) { output.write(bytes) }
        } catch (_: IOException) {
            // tunnel closed meanwhile
        }
    }

    private fun stopTunnel() {
        if (tun != null) Protection.saveStats(this)
        scope?.cancel(); scope = null
        main.removeCallbacks(resumeTask)
        wakePipe?.let { p ->
            try { Os.write(p[1], byteArrayOf(1), 0, 1) } catch (_: Exception) { }
        }
        worker?.join(1000)
        worker = null
        wakePipe?.forEach { try { Os.close(it) } catch (_: Exception) { } }
        wakePipe = null
        forwarders?.shutdownNow(); forwarders = null
        watchNetwork(false)
        dot.reset()
        try { tun?.close() } catch (_: IOException) { }
        tun = null
    }

    private fun shutDown() {
        stopTunnel()
        Protection.setRunning(false)
        requestTileUpdate()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    // --- pause ---

    private fun pauseFiltering(minutes: Int) {
        if (tun == null) return
        val until = System.currentTimeMillis() + minutes * 60_000L
        Protection.setPausedUntil(until)
        main.removeCallbacks(resumeTask)
        main.postDelayed(resumeTask, minutes * 60_000L)
        updateNotification()
        requestTileUpdate()
    }

    private fun resumeFiltering() {
        main.removeCallbacks(resumeTask)
        Protection.setPausedUntil(0)
        updateNotification()
        requestTileUpdate()
    }

    // --- notification & tile ---

    private fun startForegroundCompat() {
        val n = buildNotification()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
            startForeground(NOTIFICATION_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        else startForeground(NOTIFICATION_ID, n)
    }

    private fun notificationWanted() = ConfigStore.config.value.settings.showNotification

    /** Android only requires the notification while the service starts. */
    private fun applyNotificationSetting() {
        if (tun == null) return
        if (notificationWanted()) {
            startForegroundCompat()
        } else {
            stopForeground(STOP_FOREGROUND_REMOVE)
        }
    }

    private fun updateNotification() {
        if (tun == null || !notificationWanted()) return
        getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, buildNotification())
    }

    private fun buildNotification(): Notification {
        val st = Protection.state.value
        val title: String
        val text: String
        if (st.paused) {
            title = getString(R.string.notif_paused_title)
            text = getString(R.string.notif_paused_text, android.text.format.DateFormat.getTimeFormat(this).format(st.pausedUntil))
        } else {
            title = getString(R.string.notif_on_title)
            text = getString(R.string.notif_on_text)
        }
        val b = Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_shield)
            .setContentTitle(title)
            .setContentText(text)
            .setOngoing(true)
            .setShowWhen(false)
            .setContentIntent(openAppIntent())
        if (st.paused) {
            b.addAction(action(R.string.action_resume, ACTION_RESUME, 0))
        } else {
            b.addAction(action(R.string.action_pause5, ACTION_PAUSE, 5))
            b.addAction(action(R.string.action_pause60, ACTION_PAUSE, 60))
        }
        b.addAction(action(R.string.action_off, ACTION_STOP, 0))
        return b.build()
    }

    private fun action(label: Int, act: String, minutes: Int): Notification.Action {
        val i = Intent(this, FilterVpnService::class.java).setAction(act).putExtra(EXTRA_MINUTES, minutes)
        val pi = PendingIntent.getService(this, act.hashCode() + minutes, i, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        return Notification.Action.Builder(null, getString(label), pi).build()
    }

    private fun openAppIntent(): PendingIntent =
        PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)

    private fun requestTileUpdate() {
        try {
            TileService.requestListeningState(this, android.content.ComponentName(this, ProtectionTileService::class.java))
        } catch (_: Exception) { }
    }
}
