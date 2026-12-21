package com.amber.browser.browser

import android.view.ViewGroup
import android.webkit.WebView
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.amber.browser.R
import com.amber.browser.appString
import com.amber.browser.data.InternalService

// WebView may supply the URL as a temporary title. Never promote it to the
// toolbar, tab list, or Home. Keep the actual origin separate from page text.
private val titleControls = Regex("[\\p{Cc}\\p{Z}\\u061c\\u200b\\u200e\\u200f\\u202a-\\u202e\\u2066-\\u2069\\ufeff]+")
private val addressTitle = Regex("^(?:[a-z][a-z0-9+.-]*://|//|about:|data:|blob:)", RegexOption.IGNORE_CASE)

internal fun pageLabel(raw: String?, address: String): String {
    val label = raw.orEmpty().take(160).trimEnd { it.isHighSurrogate() }
        .replace(titleControls, " ").trim()
    if (label.isEmpty() || addressTitle.containsMatchIn(label)) return ""
    val host = address.tabHost()
    if (host.isNotEmpty() && label.startsWith(host, ignoreCase = true) &&
        label.getOrNull(host.length) in listOf('/', '?', '#')) return ""
    return label
}

internal class BrowserTab(val id: Long, opener: BrowserTab? = null) {
    // Keep neither a reference to the parent WebView nor its private path/query.
    val openerId = opener?.id
    private val openerOrigin = opener?.address?.let(::webAddress)?.let {
        it.substringBefore("://") + "://" + it.tabHost()
    }
    val initialLink: Boolean get() = openerId != null && firstFramePending
    val pendingAddress: Boolean get() = address == "about:blank"
    val addressLabel: String get() = if (pendingAddress) appString(R.string.opening_link) else address.tabHost()
    val chromeTitle: String get() = if (pendingAddress || error.isNotEmpty()) addressLabel
        else pageTitle.ifBlank { addressLabel }
    val leaveLabel: String get() = if (initialLink) appString(R.string.previous_tab) else appString(R.string.back_home)
    fun downloadSource(page: String?) = if (initialLink) openerOrigin else page

    // Chromium supplies the initial navigation, including a possible POST.
    // Complete the transport exactly once, even if the tab closes before mount.
    private var windowRequest: ((WebView?) -> Unit)? = null
    val awaitingWindow: Boolean get() = windowRequest != null
    fun prepareWindow(deliver: (WebView?) -> Unit) {
        windowRequest = deliver
        title = appString(R.string.tab_placeholder)
        address = "about:blank"
        startLoading()
    }

    fun deliverWindow(child: WebView?) {
        val deliver = windowRequest ?: return
        windowRequest = null
        deliver(child)
    }

    internal var chooseFile: ((android.webkit.ValueCallback<Array<android.net.Uri>>, Boolean) -> Boolean)? = null
    // An authorization round trip may finish after changing tabs. Keep the
    // destination with its owner and never replace the currently viewed page.
    var waiting by mutableStateOf<InternalService?>(null)
        private set
    fun cancelWait() { waiting = null }
    fun waitForTunnel(site: InternalService) {
        editingAddress = false
        focusOnOpen = false
        waiting = site
    }

    fun connected() {
        val target = waiting ?: return
        navigate(target.name, target.url)
    }

    var focusOnOpen by mutableStateOf(false)
    var document by mutableStateOf(PageDocument())
        private set
    var resumed by mutableStateOf(false)
        private set

    var editingAddress by mutableStateOf(false)
    var title by mutableStateOf("Amber")
    var pageTitle by mutableStateOf("")
    var address by mutableStateOf("")
    var draft by mutableStateOf("")
    // Resolve an existing page error again when the user switches languages.
    private var failureText by mutableStateOf<(() -> String)?>(null)
    val error: String get() = failureText?.invoke().orEmpty()
    var firstFramePending by mutableStateOf(true)
    var loadingSince by mutableStateOf<Long?>(null)
        private set

    fun startLoading() {
        loadingSince = System.nanoTime()
        progress = 0
        failureText = null
    }

    fun commitPage() {
        if (error.isNotEmpty()) return
        firstFramePending = false
        if (progress == 100) finishLoading()
    }

    fun finishLoading(failure: (() -> String)? = null) {
        // WebView can finish the cancelled request after retrying the same URL.
        // Only onPageCommitVisible can reveal a previously blank WebView.
        if (failure == null && (firstFramePending || failureText != null)) return
        loadingSince = null
        progress = 100
        failureText = failure
    }

    var restoreCount by mutableIntStateOf(0)
    var progress by mutableIntStateOf(100)
    var view by mutableStateOf<WebView?>(null)
    val homeScroll by lazy { LazyListState() }
    val isHome: Boolean get() = address.isEmpty() && waiting == null

    val displayTitle: String get() = pageTitle.ifBlank { title }

    fun beginNavigation() {
        document = PageDocument()
    }

    fun updateVisibility(active: Boolean) {
        val current = view ?: return
        if (active == resumed) return
        resumed = active
        if (active) current.onResume()
        document.visibility(active) { current.evaluateJavascript(it, null) }
        if (!active) current.onPause()
    }

    fun navigate(name: String, target: String) {
        beginNavigation()
        waiting = null
        title = name
        focusOnOpen = false
        editingAddress = false
        pageTitle = ""
        address = target
        draft = ""
        startLoading()
        // AndroidView creates the WebView on first navigation.
        view?.loadUrl(target)
    }

    fun release() {
        deliverWindow(null)
        waiting = null
        beginNavigation()
        val old = view ?: return
        resumed = false
        view = null
        (old.parent as? ViewGroup)?.removeView(old)
        old.destroy()
    }
}

internal class BrowserTabs {
    private var nextId = 0L
    // Only real destinations enter the tab order. Home owns one search draft
    // and scroll position per network, independently of any live WebView.
    private var home = BrowserTab(nextId++)
    var active by mutableStateOf(home)
        private set
    private val open = mutableStateListOf<BrowserTab>()
    val items: List<BrowserTab> get() = open
    private val recent = mutableStateListOf<BrowserTab>()
    private var creating = false

    fun recentPages(): List<BrowserTab> =
        recent.asReversed().asSequence().filter { it.address.isNotEmpty() }.take(3).toList()

    private fun activate(tab: BrowserTab) {
        if (tab === active) return
        recent.remove(tab)
        if (active !== home) recent.add(active)
        creating = false
        home.focusOnOpen = false
        active = tab
    }

    fun select(tab: BrowserTab) {
        if (tab in open) activate(tab)
    }

    fun showHome() = activate(home)

    // "New tab" focuses the same entry field. Only submitting a destination
    // allocates a tab. Back can return to the source without losing the draft.
    fun beginNewTab() {
        showHome()
        creating = true
        home.focusOnOpen = true
    }

    fun cancelNewTab(): Boolean {
        if (!creating) return false
        creating = false
        home.focusOnOpen = false
        val source = recent.lastOrNull() ?: return false
        select(source)
        return true
    }

    private fun add(tab: BrowserTab) {
        val anchor = if (active === home) recent.lastOrNull() else active
        open.add(if (anchor == null) open.size else open.indexOf(anchor) + 1, tab)
        activate(tab)
    }

    fun openWindow(parent: BrowserTab, deliver: (WebView?) -> Unit): Boolean {
        if (parent !== active || parent === home || parent.waiting != null) return false
        add(BrowserTab(nextId++, parent).apply { prepareWindow(deliver) })
        return true
    }

    fun finishAttachment(tab: BrowserTab, previous: String?) {
        if (tab.firstFramePending) {
            // An attachment has no document commit. Remove its temporary tab.
            close(tab)
        } else {
            if (previous != null && webAddress(previous) != null) tab.address = previous
            tab.finishLoading()
        }
    }

    fun cancelWait() {
        val tab = active
        if (tab.waiting == null) return
        if (tab.address.isEmpty()) {
            val fromHome = tab.openerId == null
            close(tab)
            if (fromHome) showHome()
        } else tab.cancelWait()
    }

    // Opening a bookmark from Home resumes an existing document. Explicit
    // new tabs and address-bar navigation always get the requested target.
    fun openSite(site: InternalService, wait: Boolean, newTab: Boolean = false, reuse: Boolean = true) {
        if (!newTab && !creating && reuse) {
            val target = siteKey(site.url)
            val existing = open.firstOrNull {
                it.error.isEmpty() && siteKey(it.waiting?.url ?: it.address) == target
            }
            if (existing != null) {
                if (active.isHome) active.draft = ""
                select(existing)
                existing.editingAddress = false
                if (!wait) existing.connected()
                return
            }
        }
        val source = active.takeUnless { it === home }
        val tab = if (newTab || source == null) BrowserTab(nextId++, source) else source
        if (source == null) home.draft = ""
        if (wait) tab.waitForTunnel(site) else tab.navigate(site.name, site.url)
        if (tab !== active) add(tab)
    }

    fun adjacent(delta: Int): BrowserTab? {
        if (open.size < 2 || (delta != -1 && delta != 1)) return null
        val index = open.indexOf(active)
        if (index < 0) return null // Home has no position in the page order.
        return open[(index + delta).mod(open.size)]
    }

    // Keep at most one paused WebView, only while the undo action is visible.
    private data class Removed(val tab: BrowserTab, val index: Int)
    private var removed by mutableStateOf<Removed?>(null)
    val pendingClose: BrowserTab? get() = removed?.tab

    private fun remove(tab: BrowserTab) {
        if (tab === active) {
            val opener = open.firstOrNull { it.id == tab.openerId }
            activate(opener ?: recent.lastOrNull() ?: home)
        }
        recent.remove(tab)
        open.remove(tab)
        tab.updateVisibility(false)
    }

    fun closeWithUndo(tab: BrowserTab) {
        val index = open.indexOf(tab)
        if (index < 0) return
        discardClosed()
        remove(tab)
        removed = Removed(tab, index)
    }

    fun undoClose() {
        val last = removed ?: return
        removed = null
        last.tab.restoreCount++
        open.add(last.index.coerceAtMost(open.size), last.tab)
        select(last.tab)
    }

    fun discardClosed() {
        removed?.tab?.release()
        removed = null
    }

    fun close(tab: BrowserTab) {
        if (tab !in open) return
        remove(tab)
        tab.release()
    }

    fun resetNetwork() {
        releaseAll()
        open.clear()
        recent.clear()
        creating = false
        home = BrowserTab(nextId++)
        active = home
    }

    fun releaseAll() {
        discardClosed()
        open.forEach { it.release() }
    }
}
