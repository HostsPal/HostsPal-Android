package net.hostspal.android.data

import androidx.annotation.StringRes
import net.hostspal.android.R

/** A suggested blocklist. [names]: size when last checked. */
data class SuggestedList(val name: String, val url: String, val names: Int, @StringRes val text: Int)

/** From small to large. The filter covers subdomains, so wildcard lists work here. */
val SUGGESTED_LISTS = listOf(
    SuggestedList("AdAway", "https://adaway.org/hosts.txt", 6_500, R.string.list_text_adaway),
    SuggestedList(
        "Peter Lowe", "https://pgl.yoyo.org/adservers/serverlist.php?hostformat=hosts&showintro=0&mimetype=plaintext",
        3_600, R.string.list_text_peterlowe,
    ),
    SuggestedList("OISD Small", "https://small.oisd.nl", 70_000, R.string.list_text_oisd),
    SuggestedList(
        "HaGeZi Light", "https://raw.githubusercontent.com/hagezi/dns-blocklists/main/adblock/light.txt",
        104_000, R.string.list_text_hagezi_light,
    ),
    SuggestedList(
        "HaGeZi Normal", "https://raw.githubusercontent.com/hagezi/dns-blocklists/main/adblock/multi.txt",
        199_000, R.string.list_text_hagezi_normal,
    ),
)

/** Adds the list, or switches it on if it is already there. */
fun Config.withList(list: SuggestedList): Config =
    if (sources.any { it.url == list.url }) copy(sources = sources.map { if (it.url == list.url) it.copy(enabled = true) else it })
    else copy(sources = sources + Source(name = list.name, url = list.url))
