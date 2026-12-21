package com.amber.browser.browser

import android.webkit.WebViewClient
import org.junit.Assert.*
import org.junit.Test

class PageLoadTest {
    @get:org.junit.Rule val resources = com.amber.browser.ChineseResources()

    @Test fun retryIgnoresCompletionBeforeFirstCommit() {
        val tab = BrowserTab(1)
        tab.navigate("site", "http://test/")
        tab.startLoading()
        val started = tab.loadingSince
        tab.finishLoading()
        assertNotNull(started)
        assertEquals(started, tab.loadingSince)
        assertTrue(tab.firstFramePending)
        tab.commitPage()
        assertFalse(tab.firstFramePending)
        tab.finishLoading()
        assertNull(tab.loadingSince)
    }

    @Test fun progressCanReachOneHundredBeforeCommit() {
        val tab = BrowserTab(1)
        tab.startLoading()
        tab.progress = 100
        tab.commitPage()
        assertFalse(tab.firstFramePending)
        assertNull(tab.loadingSince)
    }

    @Test fun failureSurvivesWebViewErrorDocumentUntilRetry() {
        val tab = BrowserTab(1)
        tab.startLoading()
        tab.finishLoading { "timeout" }
        tab.commitPage()
        tab.finishLoading()
        assertEquals("timeout", tab.error)
        assertNull(tab.loadingSince)
        tab.startLoading()
        assertTrue(tab.error.isEmpty())
        assertTrue(tab.firstFramePending)
        assertNotNull(tab.loadingSince)
    }

    @Test fun waitingDoesNotInventTimeoutOrTunnelFailure() {
        assertEquals("正在打开网页", waitMessage(true, true, 0))
        assertEquals("正在等待页面响应", waitMessage(true, true, 2))
        assertEquals("页面响应较慢", waitMessage(true, true, 8))
        assertEquals("当前无网络连接", waitMessage(false, true, 9))
        assertEquals("正在加载网页", waitMessage(true, false, 9))
        assertTrue(pageFailure(WebViewClient.ERROR_TIMEOUT, "").contains("超时"))
    }
}
