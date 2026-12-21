package com.amber.browser.browser

import com.amber.browser.data.InternalService
import java.net.IDN
import java.net.URI
import java.util.Locale

// The address field only looks through local bookmarks. In particular a
// mistyped private address is never submitted to an external search engine.
internal fun List<InternalService>.matchingServices(query: String): List<InternalService> =
    if (query.isEmpty()) this else filter {
        it.name.contains(query, ignoreCase = true) || it.url.contains(query, ignoreCase = true)
    }

private val localSuffixes = listOf(".local", ".lan", ".home", ".internal", ".home.arpa", ".localhost")
private val numericHost = Regex("[0-9.]+")
private val schemePrefix = Regex("^[a-zA-Z][a-zA-Z0-9+.-]*://")

internal fun ipv4(address: String): Long? {
    val parts = address.split('.')
    if (parts.size != 4) return null
    var value = 0L
    for (part in parts) {
        val n = part.toIntOrNull() ?: return null
        if (n !in 0..255 || n.toString() != part) return null
        value = (value shl 8) or n.toLong()
    }
    return value
}

// Keep query, case, non-ASCII paths and existing %-escapes intact. Parse
// before passing a URL to WebView so "nas:5000" cannot become a custom scheme.
internal fun webAddress(input: String): String? {
    val text = input.trim()
    if (text.isEmpty() || text.any { it.isISOControl() || it == '\\' }) return null
    val prefix = schemePrefix.find(text)?.value.orEmpty()
    val explicit = prefix.substringBefore(':').lowercase(Locale.ROOT)
    if (explicit.isNotEmpty() && explicit != "http" && explicit != "https") return null
    val rest = text.removePrefix(prefix)
    val authority = rest.takeWhile { it !in "/?#" }
    if (authority.isEmpty() || authority.any { it.isWhitespace() || it == '@' || it == '%' }) return null
    val rawHost = if (authority.startsWith('[')) authority.take(authority.indexOf(']') + 1)
        else authority.substringBefore(':')
    if (rawHost.isEmpty()) return null
    val port = authority.removePrefix(rawHost).let {
        if (it.isEmpty()) null else {
            if (!it.startsWith(':') || it.length !in 2..6 || !it.drop(1).all { ch -> ch in '0'..'9' }) return null
            it.drop(1).toInt().takeIf { n -> n in 1..65535 } ?: return null
        }
    }
    val host = runCatching {
        if (rawHost.startsWith('[')) rawHost else IDN.toASCII(rawHost, IDN.USE_STD3_ASCII_RULES)
    }.getOrNull()?.lowercase(Locale.ROOT) ?: return null
    val bare = host.removeSuffix(".")
    val ip = ipv4(bare)
    if (bare.isEmpty() || numericHost.matches(bare) && ip == null) return null
    val local = ip != null || host.startsWith('[') || '.' !in bare || localSuffixes.any { bare.endsWith(it) }
    val scheme = explicit.ifEmpty { if (local) "http" else "https" }
    val endpoint = if (port == null || scheme == "http" && port == 80 || scheme == "https" && port == 443)
        host else "$host:$port"
    val path = rest.drop(authority.length).replace(" ", "%20")
    val result = "$scheme://$endpoint$path"
    val uri = runCatching { URI(result) }.getOrNull() ?: return null
    if (uri.host.isNullOrEmpty() || uri.rawUserInfo != null) return null
    return result
}

internal fun siteKey(input: String): String {
    val url = webAddress(input) ?: return input
    // WebView adds the root slash even before ?query and #fragment. Only
    // remove that slash, never a trailing slash in a route or query value.
    val path = url.indexOfAny(charArrayOf('/', '?', '#'), url.indexOf("://") + 3)
    return if (path >= 0 && url[path] == '/' &&
        (path == url.lastIndex || url[path + 1] == '?' || url[path + 1] == '#')
    ) url.removeRange(path, path + 1) else url
}

internal fun List<InternalService>.homeSites() = distinctBy { it.key }

// Keep credentials, query strings and fragments out of the tab list.
internal fun String.tabHost(): String = substringAfter("://")
    .substringBefore('/').substringBefore('?').substringBefore('#').substringAfterLast('@')

// Different services often share an IP and port. Show the route, but
// exclude query parameters, credentials and fragment tokens from Home.
internal fun locationLabel(title: String, url: String): String {
    val host = url.tabHost()
    val path = runCatching { URI(url).path }.getOrNull().orEmpty().takeUnless { it == "/" }.orEmpty()
    val scheme = if (host == title && url.startsWith("http")) url.substringBefore(':') + "://" else ""
    return scheme + host + path
}

internal fun List<InternalService>.resolveSite(input: String): InternalService? {
    val query = input.trim()
    if (query.isEmpty() || query.any { it in ":/.?#" }) return null
    return firstOrNull { it.name.equals(query, ignoreCase = true) }
        ?: matchingServices(query).singleOrNull()
}
