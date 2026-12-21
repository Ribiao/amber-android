package com.amber.browser.browser

import android.graphics.Bitmap
import android.graphics.Canvas
import android.webkit.WebView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.sqrt

internal val BrowserTab.canScanPage: Boolean get() =
    !isHome && !pendingAddress && !firstFramePending && waiting == null &&
        error.isEmpty() && loadingSince == null && view != null && resumed

// Pin the originating tab, document and address. Never use another page if a
// redirect, a reload of the same URL or a tab change wins the race.
internal class PageScan(private val tabs: BrowserTabs) {
    private val tab = tabs.active
    private val document = tab.document
    private val view = tab.view
    private val url = tab.address
    val origin = checkOrigin(url)

    fun isCurrent(): Boolean = tabs.active === tab && tab.document === document && tab.view === view &&
        tab.canScanPage && tab.address == url && view != null && view.isAttachedToWindow &&
        view.isShown && view.url == url

    suspend fun read(): AccessCode? {
        if (!isCurrent()) return null
        val bitmap = requireNotNull(view).visibleBitmap() ?: return null
        return try {
            withContext(Dispatchers.Default) { decodeAccessBitmap(bitmap) }.takeIf { isCurrent() }
        } finally { bitmap.recycle() }
    }

    fun openWorkspace(server: String) {
        check(server == origin && isCurrent())
        // Keep the current file/terminal destination, never a third-party
        // return URL. Load a GET rather than re-submitting a form.
        tab.navigate(tab.title, if (url == "$server/?files") url else "$server/")
    }
}

// Draw only the WebView viewport. No system screenshot, DOM access, file,
// additional Android permission or clipboard round trip is involved.
internal fun WebView.visibleBitmap(): Bitmap? {
    if (width < 32 || height < 32) return null
    val scale = minOf(1.0, sqrt(2_000_000.0 / (width.toDouble() * height)), 2560.0 / maxOf(width, height))
    val bitmap = Bitmap.createBitmap((width * scale).toInt().coerceAtLeast(1),
        (height * scale).toInt().coerceAtLeast(1), Bitmap.Config.ARGB_8888)
    try {
        val canvas = Canvas(bitmap)
        canvas.scale(scale.toFloat(), scale.toFloat())
        canvas.translate(-scrollX.toFloat(), -scrollY.toFloat())
        draw(canvas)
        return bitmap
    } catch (_: RuntimeException) {
        bitmap.recycle()
        return null
    }
}
