package com.amber.browser.data

import com.amber.browser.browser.ipv4
import com.amber.browser.browser.siteKey
import java.net.URI

// Only migration code knows the ports of retired Amber endpoints. Browser
// navigation, bookmarks and network settings always use a complete URL.
internal fun oldComputer(saved: List<String?>, bookmarks: List<InternalService>): String? {
    saved.filterNotNull().firstOrNull { ipv4(it) != null }?.let { return it }
    return bookmarks.mapNotNull { site ->
        val uri = runCatching { URI(site.url) }.getOrNull() ?: return@mapNotNull null
        val host = uri.host ?: return@mapNotNull null
        if (uri.scheme != "http" || uri.port !in listOf(1469, 7823) || ipv4(host) == null ||
            uri.rawUserInfo != null || uri.rawPath !in listOf("", "/") || uri.rawFragment != null ||
            (uri.rawQuery != null && uri.rawQuery != "files")) null else host
    }.distinct().singleOrNull()
}

internal data class ImportedSites(val start: String?, val sites: List<InternalService>)

internal fun importComputers(
    bookmarks: List<InternalService>,
    selected: String?,
    defaultPort: Int = 1469,
    computers: Map<String, Int> = emptyMap(),
): ImportedSites {
    val sites = bookmarks.distinctBy { it.key }.toMutableList()
    val known = sites.mapTo(mutableSetOf()) { it.key }
    var start: String? = null
    for (ip in (listOfNotNull(selected) + computers.keys).distinct()) {
        if (ipv4(ip) == null) continue
        val port = computers[ip] ?: defaultPort
        if (port !in 1..65535) continue
        val url = if (port == 80) "http://$ip/" else "http://$ip:$port/"
        if (ip == selected) start = url
        if (known.add(siteKey(url))) {
            val name = if (ip == selected) "Amber Web" else "Amber Web · $ip"
            sites.add(InternalService(name, url))
        }
    }
    return ImportedSites(start, sites)
}
