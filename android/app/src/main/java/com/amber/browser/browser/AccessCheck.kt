package com.amber.browser.browser

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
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
    val origin = checkOrigin(input) ?: return "请输入 HTTPS 域名，例如 server.example.com"
    val url = URI("$origin/")
    val network = context.getSystemService(ConnectivityManager::class.java)
    val capabilities = network.getNetworkCapabilities(network.activeNetwork)
    val vpn = when {
        capabilities == null -> "默认网络未知"
        capabilities.hasTransport(NetworkCapabilities.TRANSPORT_VPN) -> "默认网络为 VPN"
        else -> "默认网络未显示 VPN"
    }
    // A VPN may route traffic independently of the Java HTTP proxy selector.
    val proxy = when (runCatching { ProxySelector.getDefault()?.select(url)?.firstOrNull()?.type() }.getOrNull()) {
        Proxy.Type.HTTP -> "HTTP 代理"
        Proxy.Type.SOCKS -> "SOCKS 代理"
        Proxy.Type.DIRECT -> "无显式代理"
        else -> "代理设置未知"
    }
    val result = try {
        val http = accessConnection(url)
        val status = try { http.responseCode } finally { http.disconnect() }
        when (status) {
            200 -> "HTTPS 连接正常（HTTP 200），可以继续配对。"
            in 300..399 -> "HTTP $status，网站要求跳转，已停止。请确认登录域名。"
            else -> "HTTPS 收到 HTTP $status，请确认登录入口。"
        }
    } catch (e: IOException) {
        accessFailure(AccessTransport(url.host, e))
    }
    return "$vpn · $proxy\n$result"
}
