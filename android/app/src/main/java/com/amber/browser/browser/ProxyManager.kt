package com.amber.browser.browser

import android.net.ConnectivityManager
import android.net.ProxyInfo
import androidx.webkit.ProxyConfig
import androidx.webkit.ProxyController
import androidx.webkit.WebViewFeature
import com.amber.browser.R
import com.amber.browser.appString
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.ProxySelector
import java.net.URI
import java.util.concurrent.Executor

// Android applies WebView overrides process-wide. Without an explicit HTTP
// proxy, leave every non-mesh socket to Android (including VPN routing).
internal class ProxyManager(private val executor: Executor, private val network: ConnectivityManager) {
    private var current: ProxyInfo? = null
    private var installed = false

    fun apply(port: Int, routes: NetworkRoutes, onComplete: () -> Unit) {
        check(WebViewFeature.isFeatureSupported(WebViewFeature.PROXY_OVERRIDE) &&
            WebViewFeature.isFeatureSupported(WebViewFeature.PROXY_OVERRIDE_REVERSE_BYPASS)) {
            appString(R.string.upgrade_webview)
        }
        val proxy = network.defaultProxy
        val builder = ProxyConfig.Builder()
            .addProxyRule("127.0.0.1:$port", ProxyConfig.MATCH_ALL_SCHEMES)
        if (proxy == null || proxy.port !in 1..65535 || "*" in proxy.exclusionList.orEmpty()) {
            builder.setReverseBypassEnabled(true)
            routes.rules.forEach(builder::addBypassRule)
        } else {
            // The relay sends only matched destinations into the mesh. All
            // others must use Android's actual next hop, never the mesh dialer.
            routes.systemBypass(proxy.exclusionList.orEmpty().toList()).forEach(builder::addBypassRule)
        }
        ProxyController.getInstance().setProxyOverride(builder.build(), executor, onComplete)
        current = proxy
        installed = true
    }

    fun refresh(port: Int, routes: () -> NetworkRoutes) {
        if (installed && current != network.defaultProxy) apply(port, routes()) {}
    }

    fun clear(onComplete: () -> Unit = {}) {
        installed = false
        current = null
        if (WebViewFeature.isFeatureSupported(WebViewFeature.PROXY_OVERRIDE)) {
            ProxyController.getInstance().clearProxyOverride(executor, onComplete)
        } else {
            onComplete()
        }
    }
}

// Invoked on a Go worker only for destinations outside all tunnel routes.
// Never resolve the destination here. Preserve its hostname for proxy rules.
internal fun systemHttpProxy(origin: String): String = runCatching {
    val selected = ProxySelector.getDefault()?.select(URI(origin))?.firstOrNull()
    if (selected?.type() != Proxy.Type.HTTP) return ""
    val endpoint = selected.address() as? InetSocketAddress ?: return ""
    val address = (endpoint.address ?: InetAddress.getByName(endpoint.hostString)).hostAddress ?: return ""
    val host = if (':' in address) "[$address]" else address
    "$host:${endpoint.port}"
}.getOrDefault("")
