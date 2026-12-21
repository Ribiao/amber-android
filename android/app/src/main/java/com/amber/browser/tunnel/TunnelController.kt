package com.amber.browser.tunnel

import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.ServiceConnection
import android.net.ConnectivityManager
import android.net.Network
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import androidx.core.content.ContextCompat
import androidx.core.net.toUri
import com.amber.browser.R
import com.amber.browser.SessionService
import com.amber.browser.appString
import com.amber.browser.browser.ProxyManager
import com.amber.browser.browser.routes
import com.amber.browser.data.ConnectionProfile
import com.amber.browser.data.SettingsRepository
import com.amber.browser.data.TunnelSettings
import java.util.concurrent.Executors
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject

enum class TunnelStatus { STOPPED, WAITING_NETWORK, CONNECTING, CONNECTED, STOPPING, ERROR }

data class AccessNode(
    val name: String,
    val ip: String,
    val ipv6: String,
    val connected: Boolean,
    val routes: List<String>,
    val relayed: Boolean? = null,
    val latencyMs: Long = 0,
) {
    val pathLabel: String get() = when (relayed) {
        null -> appString(R.string.online)
        true -> appString(R.string.relay)
        false -> if (latencyMs > 0) appString(R.string.direct_latency, latencyMs) else appString(R.string.direct)
    }
}

data class TunnelUiState(
    val status: TunnelStatus = TunnelStatus.STOPPED,
    val detail: String = "",
    val accessNodes: List<AccessNode> = emptyList(),
    val accessNodesLoading: Boolean = false,
    val accessNodesError: String = "",
    val proxyPort: Int = 0,
) {
    val onlineAccessNodes: List<AccessNode> = accessNodes.filter(AccessNode::connected)

    val ready get() = status == TunnelStatus.CONNECTED && proxyPort in 1..65535

    val isActive: Boolean
        get() = status == TunnelStatus.CONNECTING || status == TunnelStatus.CONNECTED
}

class TunnelController(
    private val context: Context,
    private val settingsRepository: SettingsRepository,
) {
    private val engine get() = settingsRepository.load().connection.label
    private val executor = Executors.newSingleThreadExecutor()
    private val mainExecutor = ContextCompat.getMainExecutor(context)
    private val connectivity = context.getSystemService(ConnectivityManager::class.java)
    private val proxyManager = ProxyManager(mainExecutor, connectivity)
    private val mutableState = MutableStateFlow(TunnelUiState())
    val state: StateFlow<TunnelUiState> = mutableState.asStateFlow()

    private var service: ITunnelService? = null
    private var bound = false
    private var attached = false
    private var starting = false
    // A profile switch can outlive its Activity. Only the session may
    // restart, and only after the old proxy and binding have been cleared.
    private var startAfterStop = false
    private val login = LoginPrompt()
    private var pendingSettings: TunnelSettings? = null

    private var sampling = false
    private val retryHandler = Handler(Looper.getMainLooper())
    private var generation = 0L
    private val nodeRetryToken = Any()

    private val mutableNetworkAvailable = MutableStateFlow(false)
    val networkAvailable = mutableNetworkAvailable.asStateFlow()
    private var disposed = false

    private val proxyChanges = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = refreshProxy()
    }

    private fun refreshProxy() {
        val active = mutableState.value
        if (disposed || !active.ready) return
        runCatching { proxyManager.refresh(active.proxyPort) { settingsRepository.routes() } }
            .onFailure { stopTunnel(finalError = appString(R.string.proxy_update)) }
    }

    private var defaultNetwork: Network? = null
    private val networkCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) = updateNetwork(network)
        override fun onLost(network: Network) {
            // A late loss for the old link must not clear its replacement.
            if (network == defaultNetwork) updateNetwork(null)
        }
    }

    init {
        ContextCompat.registerReceiver(context, proxyChanges, IntentFilter(android.net.Proxy.PROXY_CHANGE_ACTION),
            ContextCompat.RECEIVER_NOT_EXPORTED)
        runCatching { connectivity.registerDefaultNetworkCallback(networkCallback, retryHandler) }
            .onFailure { Log.w(TAG, "Unable to monitor network changes", it) }
        updateNetwork(connectivity.activeNetwork)
    }

    private fun updateNetwork(network: Network?) {
        if (disposed) return
        defaultNetwork = network
        val available = network != null
        mutableNetworkAvailable.value = available
        if (available) refreshProxy()
        if (!available || !attached) return
        when (mutableState.value.status) {
            TunnelStatus.CONNECTED -> refreshAccessNodes(retryOnEmpty = true)
            TunnelStatus.WAITING_NETWORK -> connectWhenReady()
            else -> Unit
        }
    }

    private fun invalidateSession() {
        sampling = false
        generation++
        retryHandler.removeCallbacksAndMessages(nodeRetryToken)
        login.clear()
        starting = false
    }

    private fun callback(session: Long) = object : ITunnelCallback.Stub() {
        override fun onStatusChanged(state: String, detail: String) {
            mainExecutor.execute {
                if (session != generation || !starting) return@execute
                if (state == "connecting" && !login.waiting) {
                    val message = when (detail) {
                        "checking_login" -> appString(R.string.checking_login)
                        "starting_tunnel" -> appString(R.string.starting_network)
                        "tailscale_connecting" -> appString(R.string.engine_connecting, "Tailscale")
                        else -> detail
                    }
                    mutableState.value = TunnelUiState(TunnelStatus.CONNECTING, message)
                }
                // Terminal results arrive through onStarted/onStartError.
            }
        }

        override fun onOpenLoginUrl(url: String, userCode: String) {
            mainExecutor.execute {
                if (session != generation || !starting) return@execute
                if (!login.request(url)) return@execute
                val detail = if (userCode.isBlank()) {
                    appString(R.string.login_browser)
                } else {
                    appString(R.string.login_code, userCode)
                }
                mutableState.value = TunnelUiState(TunnelStatus.CONNECTING, detail)
                openPendingLogin()
            }
        }

        override fun onStarted(port: Int) {
            mainExecutor.execute { if (session == generation && starting) onTunnelStarted(port, session) }
        }

        override fun onStartError(message: String) {
            Log.e(TAG, "$engine start failed")
            mainExecutor.execute { if (session == generation) handleStartFailure(
                if (message == "tailscale_login_timeout") appString(R.string.tailscale_timeout) else message
            ) }
        }
    }

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName, binder: IBinder) {
            service = ITunnelService.Stub.asInterface(binder)
            pendingSettings?.let(::startOnExecutor)
        }

        override fun onServiceDisconnected(name: ComponentName) {
            service = null
            if (mutableState.value.status == TunnelStatus.CONNECTED) {
                invalidateSession()
                unbind()
                pendingSettings = settingsRepository.load()
                runCatching { proxyManager.clear() }
                connectWhenReady()
            } else if (mutableState.value.isActive) {
                showStartError(appString(R.string.process_lost, engine))
                runCatching { proxyManager.clear() }
            }
        }
    }

    private fun openPendingLogin() {
        val url = login.takeUrl(attached) ?: return
        val intent = Intent(Intent.ACTION_VIEW, url.toUri()).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { context.startActivity(intent) }.onFailure {
            Log.e(TAG, "Cannot open $engine login page")
            stopTunnel(finalError = appString(R.string.login_page_error))
        }
    }

    fun attach() {
        if (disposed) return
        attached = true
        refreshProxy()
        openPendingLogin()
        when (mutableState.value.status) {
            TunnelStatus.WAITING_NETWORK -> connectWhenReady()
            TunnelStatus.CONNECTED -> {
                Log.d(TAG, "Reused tunnel session $generation")
                refreshAccessNodes(retryOnEmpty = true)
            }
            else -> Unit
        }
    }

    // Backgrounding only pauses UI work. The session owns the tunnel until
    // an explicit disconnect or the final disposal of its owner.
    fun detach() {
        attached = false
    }

    fun dispose() {
        disposed = true
        context.unregisterReceiver(proxyChanges)
        runCatching { connectivity.unregisterNetworkCallback(networkCallback) }
        attached = false
        if (mutableState.value.isActive || mutableState.value.status == TunnelStatus.WAITING_NETWORK) stopTunnel()
        executor.shutdown()
    }

    fun start() {
        if (disposed) return
        when (state.value.status) {
            TunnelStatus.STOPPING -> { startAfterStop = true; return }
            TunnelStatus.STOPPED, TunnelStatus.ERROR -> Unit
            else -> return
        }
        val settings = settingsRepository.load()
        // Also cover startup before the first default-network callback.
        defaultNetwork = connectivity.activeNetwork
        mutableNetworkAvailable.value = defaultNetwork != null
        pendingSettings = settings
        connectWhenReady()
    }

    fun disconnect() {
        if (disposed) return
        startAfterStop = false
        if (mutableState.value.status in setOf(TunnelStatus.WAITING_NETWORK, TunnelStatus.ERROR)) {
            invalidateSession()
            pendingSettings = null
            mutableState.value = TunnelUiState()
        } else if (mutableState.value.isActive) {
            stopTunnel()
        }
    }

    internal fun switchProfile() {
        disconnect()
        if (settingsRepository.autoConnect) start()
    }

    fun refreshAccessNodes() {
        refreshAccessNodes(retryOnEmpty = false)
    }

    fun samplePaths() {
        if (attached) refreshAccessNodes(retryOnEmpty = false, quiet = true)
    }

    private fun refreshAccessNodes(retryOnEmpty: Boolean, quiet: Boolean = false) {
        val remote = service ?: return
        val currentState = mutableState.value
        if (!networkAvailable.value || currentState.status != TunnelStatus.CONNECTED || sampling) return
        sampling = true
        if (!quiet) {
            mutableState.value = currentState.copy(accessNodesLoading = true, accessNodesError = "")
        }
        requestNodes(remote, generation, if (retryOnEmpty) INITIAL_NODE_ATTEMPTS else 1)
    }

    private fun requestNodes(remote: ITunnelService, session: Long, remaining: Int) {
        executor.execute {
            val result = runCatching { parseAccessNodes(remote.getAccessNodes()) }
            mainExecutor.execute publish@{
                if (session != generation || service !== remote) return@publish
                val nodes = result.getOrNull()
                if (nodes != null && remaining > 1 && nodes.none(AccessNode::connected)) {
                    retryHandler.postAtTime({
                        if (session == generation) requestNodes(remote, session, remaining - 1)
                    }, nodeRetryToken, SystemClock.uptimeMillis() + NODE_RETRY_DELAY_MS)
                } else {
                    sampling = false
                    mutableState.value = mutableState.value.copy(
                        accessNodes = nodes ?: mutableState.value.accessNodes,
                        accessNodesLoading = false,
                        accessNodesError = result.exceptionOrNull()?.let { it.message ?: appString(R.string.peers_failed) }.orEmpty(),
                    )
                }
            }
        }
    }

    private fun bind() {
        if (bound) return
        val intent = Intent(context, TunnelService::class.java)
        bound = runCatching { context.bindService(intent, connection, Context.BIND_AUTO_CREATE) }.getOrDefault(false)
        if (!bound) {
            showStartError(appString(R.string.service_error, engine))
        }
    }

    private fun startOnExecutor(settings: TunnelSettings) {
        if (starting) return
        val remote = service ?: return
        val session = ++generation
        Log.d(TAG, "Starting tunnel session $session")
        starting = true
        mutableState.value = TunnelUiState(TunnelStatus.CONNECTING)
        executor.execute {
            try {
                remote.start(settings.connection.engine, configJson(settings), callback(session))
            } catch (error: Throwable) {
                Log.e(TAG, "Cannot request $engine start")
                mainExecutor.execute {
                    if (generation == session) handleStartFailure(error.message ?: appString(R.string.start_error, engine))
                }
            }
        }
    }

    private fun onTunnelStarted(port: Int, session: Long) {
        val settings = pendingSettings ?: return
        login.clear()
        try {
            proxyManager.apply(
                port = port,
                routes = settingsRepository.routes(settings),
            ) {
                if (generation != session) return@apply
                starting = false
                pendingSettings = null
                mutableState.value = TunnelUiState(
                    TunnelStatus.CONNECTED,
                    appString(R.string.local_proxy, port),
                    proxyPort = port,
                )
                refreshProxy()
                if (attached) refreshAccessNodes(retryOnEmpty = true)
            }
        } catch (error: Throwable) {
            val message = error.message ?: appString(R.string.proxy_error)
            Log.e(TAG, "Unable to apply WebView proxy settings")
            stopTunnel(finalError = message)
        }
    }

    private fun handleStartFailure(message: String) {
        if (!networkAvailable.value && pendingSettings != null && !login.waiting) {
            invalidateSession()
            unbind()
            mutableState.value = TunnelUiState(TunnelStatus.WAITING_NETWORK)
        } else {
            showStartError(message)
        }
    }

    private fun showStartError(message: String) {
        invalidateSession()
        pendingSettings = null
        unbind()
        mutableState.value = TunnelUiState(TunnelStatus.ERROR, message)
    }

    private fun stopTunnel(finalError: String? = null) {
        if (mutableState.value.status == TunnelStatus.STOPPING) return
        invalidateSession()
        pendingSettings = null
        val remote = service
        if (remote == null) {
            runCatching { proxyManager.clear() }
            mutableState.value = finalError?.let { TunnelUiState(TunnelStatus.ERROR, it) }
                ?: TunnelUiState()
            unbind()
            return
        }
        mutableState.value = TunnelUiState(TunnelStatus.STOPPING)
        executor.execute {
            val error = runCatching { remote.stop() }.exceptionOrNull()
            mainExecutor.execute {
                fun finish(failure: Throwable?) {
                    val message = finalError ?: failure?.let { it.message ?: appString(R.string.stop_error) }
                    val restart = startAfterStop && failure == null
                    startAfterStop = false
                    unbind()
                    mutableState.value = if (message == null) TunnelUiState()
                        else TunnelUiState(TunnelStatus.ERROR, message)
                    if (restart) start()
                }
                runCatching { proxyManager.clear { finish(error) } }.onFailure { finish(it) }
            }
        }
    }

    private fun connectWhenReady() {
        if (pendingSettings == null || disposed) return
        if (!attached || !networkAvailable.value) {
            mutableState.value = TunnelUiState(TunnelStatus.WAITING_NETWORK)
            return
        }
        mutableState.value = TunnelUiState(TunnelStatus.CONNECTING)
        // Always start from a visible Activity. The engine remains isolated in
        // :tunnel, but the service that owns its binding runs in the browser process.
        try {
            ContextCompat.startForegroundService(context, Intent(context, SessionService::class.java))
            bind()
        } catch (error: RuntimeException) {
            Log.e(TAG, "Unable to start foreground session", error)
            showStartError(appString(R.string.service_denied))
        }
    }

    private fun unbind() {
        if (!bound) return
        runCatching { context.unbindService(connection) }
        bound = false
        service = null
    }

    private fun configJson(settings: TunnelSettings): String {
        val identity = settingsRepository.identityFile(settings)
        identity.parentFile?.mkdirs()
        val hosts = JSONObject()
        settingsRepository.hosts(settings).forEach(hosts::put)
        return JSONObject()
            .put("managementUrl", (settings.connection as? ConnectionProfile.NetBird)?.server)
            .put("deviceName", settings.deviceName.trim())
            .put("configPath", identity.absolutePath)
            // NetBird Android embed does not forward a state file to its mobile
            // engine. Use its in-memory runtime state and persist identity in config.json.
            .put("hosts", hosts)
            .put("networks", JSONArray(settingsRepository.networks(settings)))
            .put("lazyConnections", settings.lazyConnections)
            .toString()
    }

    private fun parseAccessNodes(json: String): List<AccessNode> {
        val array = JSONArray(json)
        return List(array.length()) { index ->
            val item = array.getJSONObject(index)
            val routesJson = item.optJSONArray("routes")
            val routes = if (routesJson == null) {
                emptyList()
            } else {
                List(routesJson.length()) { routesJson.getString(it) }.sorted()
            }
            AccessNode(
                name = item.optString("name"),
                ip = item.optString("ip"),
                ipv6 = item.optString("ipv6"),
                connected = item.optBoolean("connected"),
                routes = routes,
                relayed = if (item.isNull("relayed")) null else item.optBoolean("relayed"),
                latencyMs = item.optLong("latencyMs", 0L),
            )
        }.sortedWith(compareBy({ it.name.ifBlank { it.ip }.lowercase() }, { it.ip }))
    }

    companion object {
        private const val TAG = "AmberTunnel"
        private const val INITIAL_NODE_ATTEMPTS = 5
        private const val NODE_RETRY_DELAY_MS = 1000L
    }
}
