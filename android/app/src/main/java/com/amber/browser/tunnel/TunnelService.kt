package com.amber.browser.tunnel

import android.app.Service
import android.content.Intent
import android.net.ConnectivityManager
import android.os.IBinder
import android.os.RemoteException
import android.util.Log
import com.amber.browser.R
import com.amber.browser.appString
import com.amber.browser.browser.systemHttpProxy
import java.net.NetworkInterface
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicReference
import org.json.JSONArray
import org.json.JSONObject
import tunnel.StartRequest
import tunnel.StatusListener
import tunnel.Tunnel

// Bound engine worker in :tunnel. SessionService owns foreground priority and lifetime.
class TunnelService : Service() {
    // Stop runs on a Binder thread while an external login can occupy the
    // engine executor. Cancel that request before waiting for queued cleanup.
    private val active = AtomicReference<StartRequest?>()

    private val binder = object : ITunnelService.Stub() {
        override fun start(engine: String, configJson: String, callback: ITunnelCallback) {
            val request = Tunnel.newStartRequest(engine)
            if (!active.compareAndSet(null, request)) {
                request.cancel()
                throw IllegalStateException(appString(R.string.disconnect_first))
            }
            executor.execute {
                if (active.get() !== request) return@execute
                val listener = object : StatusListener {
                    override fun systemProxy(origin: String): String =
                        if (active.get() === request) systemHttpProxy(origin) else ""

                    override fun networkInfo(): String = runCatching { activeLink() }.getOrDefault("{}")

                    override fun onStatusChanged(state: String, detail: String) {
                        if (active.get() === request) notifyClient { callback.onStatusChanged(state, detail) }
                    }

                    override fun onOpenURL(url: String, userCode: String) {
                        if (active.get() === request) notifyClient { callback.onOpenLoginUrl(url, userCode) }
                    }
                }
                try {
                    val port = request.start(configJson, listener)
                    if (active.get() !== request) return@execute
                    callback.onStarted(port)
                } catch (error: Exception) {
                    if (!active.compareAndSet(request, null)) return@execute
                    runCatching { request.stop() }
                    notifyClient { callback.onStartError(error.message ?: appString(R.string.connection_start_failed)) }
                }
            }
        }

        override fun getAccessNodes(): String {
            try {
                return active.get()?.accessNodes() ?: error(appString(R.string.not_online))
            } catch (error: Exception) {
                throw IllegalStateException(error.message ?: appString(R.string.peers_failed), error)
            }
        }

        override fun stop() {
            val request = active.getAndSet(null) ?: return
            request.cancel()
            try {
                executor.submit { request.stop() }.get()
            } catch (error: Exception) {
                throw IllegalStateException(error.message ?: appString(R.string.connection_stop_failed), error)
            }
        }
    }

    override fun onBind(intent: Intent): IBinder = binder

    override fun onDestroy() {
        active.getAndSet(null)?.let { request ->
            request.cancel()
            executor.execute { runCatching { request.stop() } }
        }
        super.onDestroy()
    }

    private fun activeLink(): String {
        val manager = getSystemService(ConnectivityManager::class.java)
        val link = manager.getLinkProperties(manager.activeNetwork ?: return "{}") ?: return "{}"
        val name = link.interfaceName ?: return "{}"
        val device = runCatching { NetworkInterface.getByName(name) }.getOrNull()
        val addresses = link.linkAddresses.mapNotNull { address ->
            val host = address.address.hostAddress?.substringBefore('%') ?: return@mapNotNull null
            "$host/${address.prefixLength}"
        }
        return JSONObject()
            .put("name", name)
            .put("index", device?.index ?: 0)
            .put("mtu", runCatching { device?.mtu }.getOrNull() ?: 1500)
            .put("addresses", JSONArray(addresses))
            .toString()
    }

    private inline fun notifyClient(send: () -> Unit) {
        try {
            send()
        } catch (error: RemoteException) {
            Log.w("AmberTunnel", "Client disconnected", error)
        }
    }

    companion object {
        // The Go runtime is process-wide. Finish old service cleanup before a new start.
        private val executor = Executors.newSingleThreadExecutor()
    }
}
