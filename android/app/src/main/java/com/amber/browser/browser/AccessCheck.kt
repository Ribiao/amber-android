package com.amber.browser.browser

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import com.amber.browser.R
import com.amber.browser.appString
import java.io.IOException
import java.net.Proxy
import java.net.ProxySelector
import java.net.URI
import javax.net.ssl.HttpsURLConnection

// Reuse only the authority. Never replay paths, query strings or a QR payload.
internal fun checkOrigin(input: String): String? {
    val value = input.trim()
    if (value.isEmpty() || value.length > 4096 || value.contains('|')) return null
    val address = webAddress(if ("://" in value) value else "https://$value") ?: return null
    if (!address.startsWith("https://")) return null
    return "https://" + URI(address).rawAuthority
}

// Use the same default network and trust store for the test and all device actions.
internal fun accessConnection(url: URI): HttpsURLConnection =
    (url.toURL().openConnection() as HttpsURLConnection).apply {
        connectTimeout = 10000
        readTimeout = 10000
        instanceFollowRedirects = false
        useCaches = false
    }

internal fun checkAccess(context: Context, input: String): String {
    val origin = checkOrigin(input) ?: return appString(R.string.enter_domain)
    val url = URI("$origin/")
    val network = context.getSystemService(ConnectivityManager::class.java)
    val capabilities = network.getNetworkCapabilities(network.activeNetwork)
    val vpn = when {
        capabilities == null -> appString(R.string.default_unknown)
        capabilities.hasTransport(NetworkCapabilities.TRANSPORT_VPN) -> appString(R.string.vpn_active)
        else -> appString(R.string.vpn_inactive)
    }
    // A VPN may route traffic independently of the Java HTTP proxy selector.
    val proxy = when (runCatching { ProxySelector.getDefault()?.select(url)?.firstOrNull()?.type() }.getOrNull()) {
        Proxy.Type.HTTP -> appString(R.string.http_proxy)
        Proxy.Type.SOCKS -> appString(R.string.socks_proxy)
        Proxy.Type.DIRECT -> appString(R.string.direct_proxy)
        else -> appString(R.string.proxy_unknown)
    }
    val result = try {
        val http = accessConnection(url)
        val status = try { http.responseCode } finally { http.disconnect() }
        when (status) {
            200 -> appString(R.string.test_success)
            in 300..399 -> appString(R.string.test_redirect, status)
            else -> appString(R.string.test_status, status)
        }
    } catch (e: IOException) {
        accessFailure(AccessTransport(url.host, e))
    }
    return "$vpn · $proxy\n$result"
}
