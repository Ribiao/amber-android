package com.amber.browser.browser

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.amber.browser.AmberApp
import com.amber.browser.R
import com.amber.browser.appString
import com.amber.browser.data.InternalService
import com.amber.browser.data.SettingsRepository
import com.amber.browser.tunnel.*
import kotlinx.coroutines.delay

private sealed interface Panel {
    data object Tabs : Panel
    class Access(val source: PageScan? = null) : Panel
    data object Settings : Panel
    data object Connection : Panel
    data object Nodes : Panel
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun BrowserScreen(
    tunnelController: TunnelController,
    settingsRepository: SettingsRepository,
    onBackground: () -> Unit,
    onExit: () -> Unit,
) {
    val context = LocalContext.current
    val downloads = (context.applicationContext as AmberApp).downloads
    val profile by settingsRepository.profile.collectAsStateWithLifecycle()
    val network = profile.tunnel.connection
    val routes = remember(network) { settingsRepository.routes(profile.tunnel) }
    val tunnel by tunnelController.state.collectAsStateWithLifecycle()
    val online by tunnelController.networkAvailable.collectAsStateWithLifecycle()
    val ready = tunnel.ready
    val tabs = remember { BrowserTabs() }
    DisposableEffect(tabs) { onDispose { tabs.releaseAll() } }
    val tab = tabs.active
    val view = tab.view
    val focus = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    var panel by remember { mutableStateOf<Panel?>(null) }
    var editor by remember(network) { mutableStateOf<BookmarkEditor?>(null) }
    var timing by remember { mutableStateOf<String?>(null) }
    var fullscreen by remember(tab, tab.isHome) { mutableStateOf(false) }
    val currentKey = remember(tab.address) { siteKey(tab.address) }
    val bookmark = remember(currentKey, profile.sites) { profile.sites.find { it.key == currentKey } }
    val usesTunnel = remember(tab.address, network) { routes.needsTunnel(tab.address) }

    fun tell(message: String) = Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
    fun hideInput() {
        // Hand back a native address field, but never remove a WebView's
        // input connection just because a browser sheet is about to open.
        if (tab.isHome || tab.editingAddress) focus.clearFocus(force = true)
        keyboard?.hide()
    }
    fun switch(action: () -> Unit) {
        hideInput()
        panel = null
        action()
    }
    fun showHome() = switch(tabs::showHome)
    fun showTabs() { hideInput(); panel = Panel.Tabs }
    fun request(site: InternalService, new: Boolean = false, reuse: Boolean = true) {
        val url = webAddress(site.url) ?: return tell(appString(R.string.valid_url))
        // Use the live session here: a settings save may have invalidated the
        // old proxy before Compose has collected its next lifecycle snapshot.
        val wait = routes.needsTunnel(url) && !tunnelController.state.value.ready
        switch { tabs.openSite(site.copy(url = url), wait, new, reuse) }
        if (wait) tunnelController.start()
    }
    fun submit() {
        val input = tab.draft.trim()
        if (input.isEmpty()) return
        val site = profile.sites.resolveSite(input)
        if (site != null) return request(site)
        val url = webAddress(input) ?: return tell(appString(R.string.select_favorite))
        request(InternalService(url.tabHost(), url), reuse = tab.isHome)
    }
    fun reload() {
        if (usesTunnel && !ready) return request(InternalService(tab.title, tab.address), reuse = false)
        tab.startLoading()
        if (view != null) {
            if (tab.firstFramePending || view.url == null) view.loadUrl(tab.address) else view.reload()
        }
    }
    LaunchedEffect(network) { settingsRepository.migrateHomeLink() }
    LaunchedEffect(tab, tab.waiting, ready) {
        if (ready && tunnelController.state.value.ready && tabs.active === tab && tab.waiting != null) tab.connected()
    }

    fun cancelOpen() {
        when {
            tab.initialLink -> switch { tabs.close(tab) }
            tab.waiting != null -> tabs.cancelWait()
            else -> showHome()
        }
    }
    fun back() {
        when {
            tab.waiting != null -> cancelOpen()
            view?.canGoBack() == true -> view.goBack()
            tab.openerId != null && tabs.items.size > 1 -> switch { tabs.close(tab) }
            else -> showHome()
        }
    }
    BackHandler(enabled = panel == null && editor == null) {
        when {
            fullscreen -> fullscreen = false
            tab.editingAddress -> { hideInput(); tab.editingAddress = false; tab.draft = "" }
            tab.waiting != null -> cancelOpen()
            tab.isHome -> {
                hideInput()
                if (!tabs.cancelNewTab()) {
                    if (tab.draft.isNotEmpty()) tab.draft = "" else onBackground()
                }
            }
            view != null && tab.document.isTerminal -> {
                val document = tab.document
                view.evaluateJavascript("window.amberWorkspace?.('back')") { handled ->
                    if (handled != "true" && tabs.active === tab && tab.view === view && tab.document === document) back()
                }
            }
            else -> back()
        }
    }

    fun action(item: Action) {
        when (item) {
            Action.HOME -> showHome()
            Action.NEW -> switch(tabs::beginNewTab)
            Action.TABS -> showTabs()
            Action.BACK -> back()
            Action.FORWARD -> view?.goForward()
            Action.RELOAD -> reload()
            Action.FULLSCREEN -> { fullscreen = true; tell(appString(R.string.exit_fullscreen)) }
            Action.BOOKMARK -> editor = if (bookmark != null) BookmarkEditor(bookmark)
                else BookmarkEditor(name = tab.displayTitle, url = tab.address)
            Action.DOWNLOADS -> { hideInput(); downloads.dialog = true }
            Action.TIMING -> if (view == null || tab.error.isNotBlank()) tell(appString(R.string.not_loaded))
                else view.readTiming { if (tabs.active.view === view) timing = it }
            Action.TUNNEL -> when (tunnel.status) {
                TunnelStatus.CONNECTED -> panel = Panel.Nodes
                TunnelStatus.STOPPED -> tunnelController.start()
                TunnelStatus.STOPPING -> Unit
                else -> panel = Panel.Connection
            }
            Action.SCAN_PAGE -> if (panel == null && tab.canScanPage) {
                // Pin the visible document at the tap, before the next composition.
                panel = Panel.Access(PageScan(tabs))
            }
            Action.ACCESS -> { hideInput(); panel = Panel.Access() }
            Action.SETTINGS -> { hideInput(); panel = Panel.Settings }
        }
    }

    val close = { panel = null }
    when (panel) {
        is Panel.Access -> Unit // Drawn over the page, including while decoding.
        Panel.Settings -> ConnectionSettings(settingsRepository, downloads.running,
            confirmChange = tabs.items.isNotEmpty() || tunnel.status !in listOf(TunnelStatus.STOPPED, TunnelStatus.ERROR),
            dismiss = close, exit = onExit) { choice ->
            if (choice == network || downloads.running) return@ConnectionSettings
            val auto = settingsRepository.savedProfiles().firstOrNull { it.connection == choice }?.auto ?: false
            settingsRepository.configure(choice, auto)
            tabs.resetNetwork()
            tunnelController.switchProfile()
            close()
        }
        Panel.Nodes -> {
            val lifecycle = LocalLifecycleOwner.current.lifecycle
            LaunchedEffect(lifecycle, ready) {
                if (!ready) return@LaunchedEffect close()
                lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
                    while (true) {
                        tunnelController.samplePaths()
                        delay(5_000)
                    }
                }
            }
            AccessNodesDialog(tunnel, online, tunnelController::refreshAccessNodes, onDisconnect = {
                close()
                if (downloads.running) tell(appString(R.string.stay_connected)) else tunnelController.disconnect()
            }, onNodeClick = {
                close()
                editor = BookmarkEditor(name = it.name, url = "http://${it.ip}")
            }, onDismiss = close)
        }
        Panel.Connection -> {
            val failed = tunnel.status == TunnelStatus.ERROR
            if (ready || tunnel.status == TunnelStatus.STOPPED) LaunchedEffect(Unit) { close() }
            AlertDialog(onDismissRequest = close,
                title = { Text(appString(if (failed) R.string.connect_failed else R.string.connect_progress, network.label)) },
                text = { Text(tunnel.detail.ifBlank { if (!online) appString(R.string.waiting_online) else appString(R.string.please_wait) }) },
                confirmButton = {
                    TextButton(onClick = {
                        close()
                        if (failed) tunnelController.start() else tunnelController.disconnect()
                    }) { Text(if (failed) appString(R.string.reconnect) else appString(R.string.cancel_connection)) }
                },
                dismissButton = { TextButton(onClick = close) { Text(appString(R.string.close)) } })
        }
        Panel.Tabs -> {
            DisposableEffect(tabs) { onDispose { tabs.discardClosed() } }
            LaunchedEffect(tabs.pendingClose) {
                if (tabs.pendingClose != null) {
                    delay(5_000)
                    tabs.discardClosed()
                }
            }
            TabSwitcherSheet(tabs, onSelect = { switch { tabs.select(it) } },
                onNewTab = { action(Action.NEW) }, onCloseTab = tabs::closeWithUndo, onDismiss = close)
        }
        null -> Unit
    }
    editor?.let { source ->
        AddServiceDialog(
            source, profile.sites,
            onEdit = { editor = BookmarkEditor(it) },
            onSave = { site ->
                if (!settingsRepository.saveService(site, source.previous)) tell(appString(R.string.favorite_changed))
                editor = null
            },
            onDelete = { settingsRepository.removeService(it); editor = null },
            onDismiss = { editor = null },
        )
    }
    timing?.let {
        AlertDialog(onDismissRequest = { timing = null }, title = { Text(appString(R.string.load_time)) },
            text = { Text(it) }, confirmButton = { TextButton(onClick = { timing = null }) { Text(appString(R.string.close)) } })
    }

    val shortWindow = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.height < 500.dp.toPx() }
    // A WebView resize can reflow a remote PTY. During IME animation keep
    // one target rectangle instead of sizing the terminal at every frame.
    // The address bar and ordinary pages retain animated system insets.
    val terminal = tab.document.isTerminal && !tab.editingAddress && tab.error.isEmpty()
    val snapIme = terminal && android.os.Build.VERSION.SDK_INT >= 30
    val density = LocalDensity.current
    val imeBottom = if (snapIme) WindowInsets.imeAnimationTarget.getBottom(density) else 0
    // Keep the WebView's top edge fixed when the terminal keyboard toggles.
    // Only the bottom inset changes, unless the user explicitly enters fullscreen.
    val insets = if (snapIme) WindowInsets.systemBars.union(WindowInsets.displayCutout)
        .union(WindowInsets(bottom = imeBottom)) else WindowInsets.safeDrawing
    val compactHome = tab.isHome && shortWindow && WindowInsets.isImeVisible
    val hideBar = fullscreen || compactHome
    if (hideBar) HideStatusBar()
    Surface(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize().windowInsetsPadding(insets),
            horizontalAlignment = Alignment.CenterHorizontally) {
            if (!hideBar) key(tab.id) {
                BrowserChrome(tab, tabs.items.size, network.label, tunnel.status, online, bookmark != null,
                    onAdjacent = { delta ->
                        // Empty, single-page and stale gestures must not hide the terminal keyboard.
                        if (tab === tabs.active) {
                            val target = tabs.adjacent(delta)
                            if (target != null) switch { tabs.select(target) }
                        }
                    },
                    openAddress = ::submit, action = ::action)
            }
            key(tab.id) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
                    if (tab.isHome) {
                        HomeScreen(tab, profile.sites, tabs.recentPages(), compactHome,
                            pinTools = !shortWindow && !WindowInsets.isImeVisible, openAddress = ::submit,
                            open = { site, new -> request(site, new) },
                            edit = { editor = it }, action = ::action, select = { switch { tabs.select(it) } })
                    } else if (tab.address.isNotEmpty()) {
                        if (view != null || tab.error.isEmpty()) BrowserPage(tabs) { request(it, new = true) }
                        if (tab.error.isNotEmpty()) {
                            PageMessage(appString(R.string.page_error), tab.address, tab.error, appString(R.string.reload).takeUnless { tab.pendingAddress },
                                ::reload, tab.leaveLabel, ::cancelOpen)
                        } else PageLoadStatus(tab, online, if (usesTunnel) tunnel.status else null, network.label, ::reload, ::cancelOpen)
                    }
                    (panel as? Panel.Access)?.let { current ->
                        AccessDialog(settingsRepository.webProfile, current.source, close) { url ->
                            request(InternalService(url.tabHost(), url), new = true, reuse = false)
                        }
                    }
                    tab.waiting?.let { destination ->
                        val retry = tunnel.status == TunnelStatus.ERROR || tunnel.status == TunnelStatus.STOPPED
                        val label = network.label
                        PageMessage(if (retry) appString(R.string.requires_tunnel, label) else appString(R.string.connecting_to, label),
                            destination.url, if (!online) appString(R.string.network_recovery) else tunnel.detail,
                            if (retry) appString(R.string.reconnect) else null, tunnelController::start, appString(R.string.cancel_open), ::cancelOpen)
                    }
                }
            }
        }
    }
}

@Composable
private fun PageMessage(title: String, url: String, message: String, retry: String?, onRetry: () -> Unit,
                        cancel: String, onCancel: () -> Unit) {
    Surface(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
            if (retry == null) CircularProgressIndicator(Modifier.size(32.dp), strokeWidth = 3.dp)
            Text(title, Modifier.padding(top = 16.dp), style = MaterialTheme.typography.titleLarge)
            Text(url.tabHost(), Modifier.padding(top = 6.dp), style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.primary)
            if (message.isNotBlank()) Text(message, Modifier.padding(top = 12.dp),
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center)
            Spacer(Modifier.height(16.dp))
            if (retry != null) Button(onClick = onRetry) { Text(retry) }
            TextButton(onClick = onCancel) { Text(cancel) }
        }
    }
}
