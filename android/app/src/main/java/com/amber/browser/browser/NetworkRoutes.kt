package com.amber.browser.browser

import com.amber.browser.R
import com.amber.browser.appString
import com.amber.browser.data.SettingsRepository
import com.amber.browser.data.TunnelSettings
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.URI

// WebView, the address bar, links inside documents and background transfers
// share exactly the same route set. Outside these routes Android chooses the network.
internal fun SettingsRepository.routes(settings: TunnelSettings = load()) =
    NetworkRoutes(hosts(settings).keys, networks(settings))

internal class NetworkRoutes(hostNames: Set<String>, networks: List<String>) {
    private class Subnet(cidr: String) {
        private val address = requireNotNull(ipv4(cidr.substringBefore('/'))) { appString(R.string.invalid_cidr) }
        private val bits = requireNotNull(cidr.substringAfter('/', "").toIntOrNull()?.takeIf { it in 8..32 }) {
            appString(R.string.invalid_prefix)
        }
        private val mask = (0xffffffffL shl (32 - bits)) and 0xffffffffL
        private val prefix = address and mask
        val rule = listOf(24, 16, 8, 0).joinToString(".") { ((prefix shr it) and 255).toString() } + "/$bits"
        fun overlaps(other: Subnet) = includes(other.prefix) || other.includes(prefix)
        fun includes(ip: Long) = (ip and mask) == prefix
    }

    private val hosts = hostNames.map { it.lowercase().removeSuffix(".") }.toSet()
    private val ranges = (networks + SettingsRepository.DEFAULT_NETWORK).distinct().map(::Subnet).distinctBy { it.rule }
    init {
        require(hosts.all { Regex("^[a-z0-9.-]+$").matches(it) }) { appString(R.string.invalid_host) }
    }
    val rules = hosts.toList() + ranges.map { it.rule }

    fun contains(host: String): Boolean {
        val address = host.lowercase().removeSuffix(".")
        if (address in hosts) return true
        val ip = ipv4(address) ?: return false
        return ranges.any { it.includes(ip) }
    }

    // A system exception (often 100.64.0.0/10 or *.local) must never
    // bypass a mesh route. Accept host globs and ordinary IPv4 exclusions.
    fun systemBypass(exclusions: List<String>): List<String> = exclusions.map {
        it.trim().lowercase().removeSuffix(".")
    }.filter { rule ->
        when {
            '/' in rule -> outsideMesh(rule)
            !rule.matches(Regex("[a-z0-9.*-]+")) -> false
            '*' !in rule -> !contains(rule)
            rule.all { it in "0123456789.*" } -> {
                val octets = rule.removeSuffix(".*").split('.')
                if (!rule.endsWith(".*") || octets.size !in 1..3) return@filter false
                val base = (octets + List(4 - octets.size) { "0" }).joinToString(".")
                outsideMesh("$base/${8 * octets.size}")
            }
            else -> {
                val pattern = Regex(rule.split('*').joinToString(".*") { Regex.escape(it) })
                hosts.none(pattern::matches)
            }
        }
    }.distinct()

    private fun outsideMesh(cidr: String): Boolean {
        val subnet = runCatching { Subnet(cidr) }.getOrNull() ?: return false
        return ranges.none(subnet::overlaps) && hosts.mapNotNull(::ipv4).none(subnet::includes)
    }

    fun needsTunnel(url: String): Boolean {
        val host = runCatching { URI(url).host }.getOrNull() ?: return false
        return contains(host)
    }

    fun downloadProxy(host: String, port: Int): Proxy? {
        if (!contains(host)) return null
        check(port in 1..65535) { appString(R.string.reconnect_download) }
        return Proxy(Proxy.Type.HTTP, InetSocketAddress("127.0.0.1", port))
    }
}
