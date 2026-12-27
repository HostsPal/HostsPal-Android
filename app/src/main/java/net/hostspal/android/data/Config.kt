package net.hostspal.android.data

import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/** A blocklist from a URL. Status fields are filled by the updater. */
data class Source(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val url: String,
    val enabled: Boolean = true,
    val lastUpdated: Long = 0,
    val entryCount: Int = 0,
    val lastError: String? = null,
)

/** Own entry. An empty address blocks the name. */
data class Entry(
    val id: String = UUID.randomUUID().toString(),
    val host: String,
    val address: String = "",
    val group: String = "",
    val comment: String = "",
    val enabled: Boolean = true,
) {
    val isBlock: Boolean get() = address.isBlank() || address == "0.0.0.0" || address == "::"
}

data class Settings(
    /** Upstream DNS server for names that are not blocked. */
    val upstreamDns: String = DEFAULT_UPSTREAM,
    /** DNS over TLS if the server offers it (see DotServers). */
    val encryptDns: Boolean = true,
    /** Switch protection on after a restart of the phone. */
    val startOnBoot: Boolean = true,
    /** Update blocklists only on Wi-Fi / unmetered networks. */
    val updateOnWifiOnly: Boolean = true,
    /** Record recently blocked names. */
    val logBlocked: Boolean = false,
    /** Check hostspal.net for a new version once a day. */
    val autoUpdate: Boolean = true,
    /** Off: HostsPal leaves the foreground state once the VPN is up; Android keeps it running. */
    val showNotification: Boolean = true,
) {
    companion object {
        const val DEFAULT_UPSTREAM = "1.1.1.2,1.0.0.2"
        /** Use the DNS servers of the current network. */
        const val NETWORK_DNS = "network"
    }
}

data class Config(
    val sources: List<Source> = DEFAULT_SOURCES,
    val entries: List<Entry> = emptyList(),
    val groups: List<String> = emptyList(),
    val whitelist: List<String> = emptyList(),
    /** Apps excluded from the VPN. */
    val allowedApps: List<String> = DEFAULT_ALLOWED_APPS,
    val settings: Settings = Settings(),
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("version", VERSION)
        put("sources", JSONArray().apply {
            sources.forEach { s ->
                put(JSONObject().apply {
                    put("id", s.id); put("name", s.name); put("url", s.url); put("enabled", s.enabled)
                    put("lastUpdated", s.lastUpdated); put("entryCount", s.entryCount)
                    s.lastError?.let { put("lastError", it) }
                })
            }
        })
        put("entries", JSONArray().apply {
            entries.forEach { e ->
                put(JSONObject().apply {
                    put("id", e.id); put("host", e.host); put("address", e.address)
                    put("group", e.group); put("comment", e.comment); put("enabled", e.enabled)
                })
            }
        })
        put("groups", JSONArray(groups))
        put("whitelist", JSONArray(whitelist))
        put("allowedApps", JSONArray(allowedApps))
        put("settings", JSONObject().apply {
            put("upstreamDns", settings.upstreamDns)
            put("encryptDns", settings.encryptDns)
            put("startOnBoot", settings.startOnBoot)
            put("updateOnWifiOnly", settings.updateOnWifiOnly)
            put("logBlocked", settings.logBlocked)
            put("autoUpdate", settings.autoUpdate)
            put("showNotification", settings.showNotification)
        })
    }

    companion object {
        /** 2: Google services are allowed by default. */
        const val VERSION = 2

        /** Bypass the filter unless switched off: Android Auto refuses to connect through a VPN. */
        val DEFAULT_ALLOWED_APPS = listOf(
            "com.google.android.projection.gearhead",   // Android Auto
            "com.google.android.gms",                   // Play services (shares its UID with the Services Framework)
            "com.google.android.gsf",                   // Google Services Framework
            "com.android.vending",                      // Play Store
            "com.google.android.googlequicksearchbox",  // Google app / Assistant
            "com.google.android.apps.maps",             // Maps
            "com.google.android.tts",                   // speech output
        )

        val DEFAULT_SOURCES = listOf(
            Source(id = "adaway", name = "AdAway", url = "https://adaway.org/hosts.txt"),
            Source(
                id = "peterlowe", name = "Peter Lowe's ad and tracking server list",
                url = "https://pgl.yoyo.org/adservers/serverlist.php?hostformat=hosts&showintro=0&mimetype=plaintext",
            ),
            Source(
                id = "hagezi-light", name = "HaGeZi Light", enabled = false,
                url = "https://raw.githubusercontent.com/hagezi/dns-blocklists/main/adblock/light.txt",
            ),
        )

        private val ID = Regex("[A-Za-z0-9_-]{1,64}")

        /** A source ID becomes a file name and must be unique; anything else gets a new ID. */
        private fun ids(): (String) -> String {
            val seen = HashSet<String>()
            return { raw -> if (ID.matches(raw) && seen.add(raw)) raw else UUID.randomUUID().toString() }
        }

        fun fromJson(o: JSONObject): Config {
            val sourceId = ids()
            val entryId = ids()
            val sources = o.optJSONArray("sources")?.let { a ->
                (0 until a.length()).map { i ->
                    val s = a.getJSONObject(i)
                    Source(
                        id = sourceId(s.optString("id")),
                        name = s.optString("name"), url = s.optString("url"),
                        enabled = s.optBoolean("enabled", true),
                        lastUpdated = s.optLong("lastUpdated"), entryCount = s.optInt("entryCount"),
                        lastError = if (s.has("lastError")) s.optString("lastError") else null,
                    )
                }.filter { it.url.isNotBlank() }
            } ?: DEFAULT_SOURCES
            val entries = o.optJSONArray("entries")?.let { a ->
                (0 until a.length()).map { i ->
                    val e = a.getJSONObject(i)
                    Entry(
                        id = entryId(e.optString("id")),
                        host = e.optString("host"), address = e.optString("address"),
                        group = e.optString("group"), comment = e.optString("comment"),
                        enabled = e.optBoolean("enabled", true),
                    )
                }.filter { it.host.isNotBlank() }
            } ?: emptyList()
            val s = o.optJSONObject("settings")
            val defaults = Settings()
            return Config(
                sources = sources,
                entries = entries,
                groups = o.optJSONArray("groups").strings(),
                whitelist = o.optJSONArray("whitelist").strings(),
                allowedApps = o.optJSONArray("allowedApps").strings().let { stored ->
                    if (o.optInt("version", 1) < 2) (stored + DEFAULT_ALLOWED_APPS).distinct() else stored
                },
                settings = Settings(
                    upstreamDns = s?.optString("upstreamDns")?.ifBlank { null } ?: defaults.upstreamDns,
                    encryptDns = s?.optBoolean("encryptDns", defaults.encryptDns) ?: defaults.encryptDns,
                    startOnBoot = s?.optBoolean("startOnBoot", defaults.startOnBoot) ?: defaults.startOnBoot,
                    updateOnWifiOnly = s?.optBoolean("updateOnWifiOnly", defaults.updateOnWifiOnly) ?: defaults.updateOnWifiOnly,
                    logBlocked = s?.optBoolean("logBlocked", defaults.logBlocked) ?: defaults.logBlocked,
                    autoUpdate = s?.optBoolean("autoUpdate", defaults.autoUpdate) ?: defaults.autoUpdate,
                    showNotification = s?.optBoolean("showNotification", defaults.showNotification) ?: defaults.showNotification,
                ),
            )
        }

        private fun JSONArray?.strings(): List<String> =
            if (this == null) emptyList() else (0 until length()).map { getString(it) }.filter { it.isNotBlank() }.distinct()
    }
}
