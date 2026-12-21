package com.amber.browser.browser

import android.webkit.WebView
import androidx.activity.compose.LocalActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
internal fun HideStatusBar() {
    val window = LocalActivity.current?.window ?: return
    val view = LocalView.current
    DisposableEffect(window, view) {
        val bars = WindowInsetsCompat.Type.statusBars()
        val controller = WindowCompat.getInsetsController(window, view)
        val visible = ViewCompat.getRootWindowInsets(view)?.isVisible(bars) != false
        controller.hide(bars)
        onDispose { if (visible) controller.show(bars) }
    }
}

@Volatile private var cachedScript: String? = null

@Composable
internal fun BindTerminal(tab: BrowserTab, view: WebView, document: PageDocument) {
    val active = tab.resumed
    LaunchedEffect(view, document, active) {
        if (!active || document.bound) return@LaunchedEffect
        val assets = view.context.applicationContext.assets
        val script = cachedScript ?: withContext(Dispatchers.IO) {
            assets.open("terminal-surface.js")
                .bufferedReader().use { it.readText() }.also { cachedScript = it }
        }
        if (tab.document === document && tab.view === view && tab.resumed) {
            document.bind(script) { view.evaluateJavascript(it, null) }
        }
    }
    // A sheet can take window focus without pausing the Activity. Restore
    // the Android view, leaving selection and IME visibility with the page.
    val focus = active && !tab.editingAddress && document.bound && LocalWindowInfo.current.isWindowFocused
    LaunchedEffect(view, document, focus) {
        if (focus && view.isAttachedToWindow && !view.hasFocus()) view.requestFocus()
    }
}
