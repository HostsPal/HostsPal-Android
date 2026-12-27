package net.hostspal.android.dns

import net.hostspal.android.data.Settings
import net.hostspal.android.filter.IpAddress
import java.net.InetAddress

/** Public servers with DNS over TLS and the name in their certificate. */
object DotServers {
    private val HOSTS: Map<InetAddress, String> = mapOf(
        "one.one.one.one" to "1.1.1.1 1.0.0.1 2606:4700:4700::1111 2606:4700:4700::1001",
        "security.cloudflare-dns.com" to "1.1.1.2 1.0.0.2 2606:4700:4700::1112 2606:4700:4700::1002",
        "family.cloudflare-dns.com" to "1.1.1.3 1.0.0.3 2606:4700:4700::1113 2606:4700:4700::1003",
        "dns.quad9.net" to "9.9.9.9 149.112.112.112 2620:fe::fe 2620:fe::9",
        "dns.google" to "8.8.8.8 8.8.4.4 2001:4860:4860::8888 2001:4860:4860::8844",
        "dns.adguard-dns.com" to "94.140.14.14 94.140.15.15 2a10:50c0::ad1:ff 2a10:50c0::ad2:ff",
    ).flatMap { (host, ips) -> addresses(ips).map { it to host } }.toMap()

    class Target(val host: String, val addresses: List<InetAddress>)

    /** Addresses in a setting such as "1.1.1.2,1.0.0.2". */
    fun addresses(setting: String): List<InetAddress> = setting.split(',', ' ', ';').mapNotNull { t ->
        (IpAddress.parseV4(t) ?: IpAddress.parseV6(t))?.let { InetAddress.getByAddress(it) }
    }

    /** Null if the first server is not known: the order is the user's choice. */
    fun target(servers: List<InetAddress>): Target? {
        val host = servers.firstOrNull()?.let { HOSTS[it] } ?: return null
        return Target(host, servers.filter { HOSTS[it] == host })
    }

    fun target(upstreamDns: String): Target? =
        if (upstreamDns == Settings.NETWORK_DNS) null else target(addresses(upstreamDns))
}
