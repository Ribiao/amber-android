package com.amber.browser.browser

import android.annotation.SuppressLint
import android.content.Context
import android.net.Uri
import android.os.Message
import android.view.ViewGroup
import android.webkit.RenderProcessGoneDetail
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import com.amber.browser.AmberApp
import com.amber.browser.R
import com.amber.browser.appString
import com.amber.browser.data.InternalService

// A tab owns the WebView. Composition only borrows it while the tab is visible.
@Composable
internal fun BrowserPage(tabs: BrowserTabs, openLink: (InternalService) -> Unit) {
    val tab = tabs.active
    AndroidView(
        // An unpainted WebView can clear the entire window, including the toolbar.
        // Keep it attached for navigation, but skip drawing it until the first commit.
        modifier = Modifier.fillMaxSize().graphicsLayer {
            alpha = if (tab.firstFramePending || tab.error.isNotEmpty()) 0f else 1f
        },
        factory = { context ->
            val view = tab.view ?: createPage(context, tabs, tab)
            (view.parent as? ViewGroup)?.removeView(view)
            view
        },
        onRelease = { view -> (view.parent as? ViewGroup)?.removeView(view) },
    )
    val view = tab.view ?: return
    key(tab.id) {
        BindFileChooser(tab, view)
        BindBrowserDownload(tabs, tab, view)
        if (!tab.document.isTerminal) LinkActions(view, openLink)
    }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(view, lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            if (tab.view === view) when (event) {
                Lifecycle.Event.ON_RESUME -> tab.updateVisibility(true)
                Lifecycle.Event.ON_PAUSE -> tab.updateVisibility(false)
                else -> Unit
            }
        }
        lifecycle.addObserver(observer)
        // The new WebView must already have the correct profile, download
        // listener and client before Chromium transfers the pending window.
        tab.deliverWindow(view)
        onDispose {
            lifecycle.removeObserver(observer)
            if (tab.view === view) tab.updateVisibility(false)
        }
    }
    if (tab.document.isTerminal && tab.error.isEmpty()) {
        BindTerminal(tab, view, tab.document)
    }
}

// A picker result belongs to a single document in a single tab. A new
// navigation must never receive a previous page's selection.
private class FileChoice {
    var pending: ValueCallback<Array<Uri>>? = null
    var source: PageDocument? = null

    fun complete(uris: List<Uri> = emptyList()) {
        val callback = pending
        pending = null
        source = null
        callback?.onReceiveValue(uris.takeIf { it.isNotEmpty() }?.toTypedArray())
    }
}

@Composable
private fun BindFileChooser(tab: BrowserTab, view: WebView) {
    val choice = remember(view) { FileChoice() }
    fun deliver(uris: List<Uri>) {
        if (tab.view === view && tab.document === choice.source) {
            choice.complete(uris.filter { it.scheme == "content" }.distinct())
        } else choice.complete()
    }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { deliver(listOfNotNull(it)) }
    val multiPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments(), ::deliver)
    DisposableEffect(tab, view) {
        tab.chooseFile = { callback, multiple ->
            if (choice.pending != null || tab.view !== view) {
                false
            } else {
                choice.pending = callback
                choice.source = tab.document
                try {
                    if (multiple) multiPicker.launch(arrayOf("*/*")) else picker.launch(arrayOf("*/*"))
                } catch (_: android.content.ActivityNotFoundException) {
                    choice.complete()
                }
                true
            }
        }
        onDispose {
            tab.chooseFile = null
            choice.complete()
        }
    }
}

internal fun separateProfiles() = WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)

// Select the profile before touching WebSettings, cookies or scripts.
internal fun WebView.selectNetworkProfile(profile: String?) {
    if (profile != null && separateProfiles()) WebViewCompat.setProfile(this, profile)
}

internal fun cookiesFor(view: WebView) = if (separateProfiles())
    WebViewCompat.getProfile(view).cookieManager else android.webkit.CookieManager.getInstance()

@SuppressLint("SetJavaScriptEnabled")
private fun createPage(context: Context, tabs: BrowserTabs, tab: BrowserTab) = WebView(context).apply {
    val app = context.applicationContext as AmberApp
    val routes = app.settings.routes()
    selectNetworkProfile(app.settings.webProfile)
    settings.allowFileAccess = false
    settings.javaScriptEnabled = true
    settings.setSupportMultipleWindows(true)
    settings.javaScriptCanOpenWindowsAutomatically = false
    settings.domStorageEnabled = true
    settings.loadsImagesAutomatically = true
    settings.mediaPlaybackRequiresUserGesture = true
    settings.builtInZoomControls = true
    settings.displayZoomControls = false
    settings.mixedContentMode = android.webkit.WebSettings.MIXED_CONTENT_NEVER_ALLOW
    settings.safeBrowsingEnabled = true
    cookiesFor(this).setAcceptThirdPartyCookies(this, false)
    webViewClient = object : WebViewClient() {
        override fun shouldOverrideUrlLoading(
            view: WebView,
            request: WebResourceRequest,
        ): Boolean {
            val url = request.url
            if (url.scheme != "http" && url.scheme != "https") {
                if (request.isForMainFrame && tab.initialLink && url.toString() != "about:blank") {
                    view.post {
                        if (tab.view === view && tab.initialLink && tab.pendingAddress) tabs.close(tab)
                    }
                }
                return true
            }
            if (tab.view !== view || !request.isForMainFrame || request.method != "GET") return false
            val host = url.host ?: return false
            val tunnel = app.current?.tunnel
            if (!routes.contains(host) || tunnel?.state?.value?.ready == true) return false
            // A link on a LAN dashboard can target a mesh address. Do not
            // send that navigation directly while the proxy is unavailable.
            val target = webAddress(url.toString()) ?: return true
            tab.waitForTunnel(InternalService(target.tabHost(), target))
            if (tab.resumed && (request.hasGesture() || tab.initialLink)) tunnel?.start()
            return true
        }

        override fun onPageStarted(
            view: WebView,
            url: String?,
            favicon: android.graphics.Bitmap?,
        ) {
            if (tab.view !== view || url == null || url == "about:blank") return
            tab.beginNavigation()
            if (tab.initialLink) tab.title = url.tabHost()
            tab.address = url
            tab.pageTitle = ""
            if (tab.loadingSince == null || tab.error.isNotEmpty()) tab.startLoading()
        }

        override fun onPageCommitVisible(view: WebView, url: String?) {
            if (tab.view !== view || tab.error.isNotEmpty()) return
            tab.commitPage()
        }

        override fun doUpdateVisitedHistory(view: WebView, url: String?, isReload: Boolean) {
            if (tab.view === view && url != null && (url.startsWith("https://") || url.startsWith("http://"))) {
                tab.address = url
            }
        }

        override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
            if (tab.view === view) {
                tab.finishLoading { appString(R.string.renderer_gone) }
                tab.release()
            }
            return true
        }

        override fun onPageFinished(view: WebView, url: String?) {
            if (tab.view !== view || tab.error.isNotBlank()) return
            if (url?.substringBefore('#') != view.url?.substringBefore('#')) return
            if (view.progress < 100) return
            tab.progress = 100
            tab.finishLoading()
            tab.document.inspect { script, result -> view.evaluateJavascript(script, result) }
        }

        override fun onReceivedError(
            view: WebView,
            request: WebResourceRequest,
            failure: WebResourceError,
        ) {
            if (tab.view === view && request.isForMainFrame) {
                val code = failure.errorCode
                val detail = failure.description?.toString().orEmpty()
                tab.finishLoading { pageFailure(code, detail) }
            }
        }
    }
    webChromeClient = object : WebChromeClient() {
        override fun onCreateWindow(view: WebView, isDialog: Boolean, isUserGesture: Boolean, resultMsg: Message): Boolean {
            if (!isUserGesture || tab.view !== view || !tab.resumed || !view.isAttachedToWindow) return false
            val transport = resultMsg.obj as? WebView.WebViewTransport ?: return false
            return tabs.openWindow(tab) { child ->
                transport.webView = child
                resultMsg.sendToTarget()
            }
        }

        override fun onCloseWindow(window: WebView) {
            if (tab.openerId == null) return
            window.post { if (tab.view === window) tabs.close(tab) }
        }

        override fun onShowFileChooser(
            webView: WebView,
            filePathCallback: ValueCallback<Array<Uri>>,
            fileChooserParams: FileChooserParams,
        ): Boolean = tab.view === webView &&
            (fileChooserParams.mode == FileChooserParams.MODE_OPEN ||
                fileChooserParams.mode == FileChooserParams.MODE_OPEN_MULTIPLE) &&
            tab.chooseFile?.invoke(filePathCallback, fileChooserParams.mode == FileChooserParams.MODE_OPEN_MULTIPLE) == true

        override fun onReceivedTitle(view: WebView, title: String?) {
            if (tab.view !== view || tab.error.isNotBlank()) return
            tab.pageTitle = pageLabel(title, tab.address)
        }

        override fun onProgressChanged(view: WebView, newProgress: Int) {
            if (tab.view !== view || tab.error.isNotEmpty()) return
            if (newProgress < 100 && tab.loadingSince == null) tab.startLoading()
            tab.progress = newProgress
            if (newProgress == 100 && !tab.firstFramePending) tab.finishLoading()
        }
    }
    tab.firstFramePending = true
    tab.view = this
    if (!tab.awaitingWindow) loadUrl(tab.address)
}
