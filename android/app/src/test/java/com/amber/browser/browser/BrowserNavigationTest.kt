package com.amber.browser.browser

import com.amber.browser.data.InternalService
import org.junit.Assert.*
import org.junit.Test

class BrowserNavigationTest {
    @get:org.junit.Rule val resources = com.amber.browser.ChineseResources()

    private val web = InternalService("Amber Web", "http://100.64.0.7:1469/")
    private val lan = InternalService("NAS", "http://nas.local:5080/")

    @Test fun linkedTabsReturnToTheirOwnDocumentEvenAfterSwitching() {
        val tabs = BrowserTabs()
        tabs.openSite(web, false)
        val terminal = tabs.active
        val document = terminal.document
        tabs.openSite(lan, false, newTab = true)
        val unrelated = tabs.active
        tabs.select(terminal)
        assertTrue(tabs.openWindow(terminal) {})
        val link = tabs.active
        assertFalse(link.focusOnOpen)
        assertFalse(link.isHome)
        assertTrue(link.pendingAddress)
        assertFalse(link.addressLabel.contains("about:blank"))
        assertFalse(tabs.openWindow(terminal) { fail("inactive tab opened a window") })
        assertTrue(tabs.openWindow(link) {})
        val nested = tabs.active
        tabs.select(unrelated)
        tabs.select(nested)
        tabs.close(nested)
        assertSame(link, tabs.active)
        tabs.close(link)
        assertSame(terminal, tabs.active)
        assertSame(document, terminal.document)
        assertEquals(web.url, terminal.address)
        assertEquals(listOf(terminal, unrelated), tabs.items)
    }

    @Test fun closingBeforeMountCancelsEachPendingTransportExactlyOnce() {
        val tabs = BrowserTabs()
        tabs.openSite(web, false)
        var count = 0
        assertTrue(tabs.openWindow(tabs.active) { assertNull(it); count++ })
        val first = tabs.active
        assertTrue(first.awaitingWindow)
        tabs.close(first)
        first.release()
        assertFalse(first.awaitingWindow)
        assertEquals(1, count)
        assertTrue(tabs.openWindow(tabs.active) { assertNull(it); count++ })
        tabs.resetNetwork()
        tabs.releaseAll()
        assertEquals(2, count)
    }

    @Test fun attachmentTabUsesOriginalOriginAndLeavesNoPlaceholder() {
        val tabs = BrowserTabs()
        tabs.openSite(web.copy(url = web.url + "dir?private=yes"), false)
        val terminal = tabs.active
        val doc = terminal.document
        tabs.openWindow(terminal) {}
        val link = tabs.active
        val source = link.downloadSource(lan.url)
        assertEquals(web.url.dropLast(1), source)
        assertTrue(WebDownload.parse(web.url + "file", source, null, null, 1, "")!!.sameOrigin)
        assertFalse(WebDownload.parse(lan.url, source, null, null, 1, "")!!.sameOrigin)
        tabs.finishAttachment(link, null)
        assertSame(terminal, tabs.items.single())
        assertSame(doc, terminal.document)
        tabs.openSite(lan, false, newTab = true)
        val site = tabs.active
        site.commitPage()
        assertEquals(lan.url, site.downloadSource(lan.url))
        tabs.finishAttachment(site, lan.url)
        assertSame(site, tabs.active)
        assertEquals(2, tabs.items.size)
    }

    @Test fun closingALinkWithMissingOpenerUsesMostRecentLiveTab() {
        val tabs = BrowserTabs()
        val home = tabs.active
        tabs.openSite(lan, false, newTab = true)
        val parent = tabs.active
        assertNull(parent.openerId)
        tabs.openWindow(parent) {}
        tabs.close(parent)
        tabs.close(tabs.active)
        assertSame(home, tabs.active)
        assertTrue(tabs.items.isEmpty())
    }

    @Test fun lateWindowCloseDoesNotDiscardAnotherTabsUndo() {
        val tabs = BrowserTabs()
        tabs.openSite(web, false)
        tabs.openWindow(tabs.active) {}
        val child = tabs.active
        tabs.close(child)
        tabs.openSite(lan, false, newTab = true)
        val another = tabs.active
        tabs.closeWithUndo(another)
        tabs.close(child)
        assertSame(another, tabs.pendingClose)
        tabs.undoClose()
        assertSame(another, tabs.active)
    }

    @Test fun bookmarkFromHomeResumesTheSameDocument() {
        val tabs = BrowserTabs()
        tabs.openSite(web, false)
        val page = tabs.active
        val document = page.document
        tabs.showHome()
        tabs.openSite(lan, false)
        val dashboard = tabs.active
        assertNotSame(page, dashboard)
        tabs.showHome()
        tabs.openSite(web.copy(url = web.url.dropLast(1)), false)
        assertSame(page, tabs.active)
        assertSame(document, tabs.active.document)
        assertSame(dashboard, tabs.recentPages().first())
        tabs.openSite(web, false, newTab = true)
        assertNotSame(page, tabs.active)
        assertNotSame(document, tabs.active.document)
    }

    @Test fun pendingLoginNeverStealsAnotherTabOrNavigatesTwice() {
        val tabs = BrowserTabs()
        tabs.openSite(web, true)
        val waiting = tabs.active
        assertFalse(waiting.isHome)
        assertEquals("", waiting.address)
        tabs.openSite(lan, false, newTab = true)
        val current = tabs.active.document
        waiting.connected()
        val document = waiting.document
        waiting.connected()
        assertSame(document, waiting.document)
        assertEquals(web.url, waiting.address)
        assertNull(waiting.waiting)
        assertSame(current, tabs.active.document)
        assertEquals(lan.url, tabs.active.address)
    }

    @Test fun cancelAndProfileSwitchDiscardPrivateDestinations() {
        val tabs = BrowserTabs()
        tabs.openSite(web, true)
        val tab = tabs.active
        tabs.cancelWait()
        tab.connected()
        assertTrue(tabs.items.isEmpty())
        assertTrue(tabs.active.isHome)
        tabs.openSite(web, true)
        val pending = tabs.active
        tabs.resetNetwork()
        assertNull(pending.waiting)
        assertNotSame(tab, tabs.active)
        assertTrue(tabs.active.isHome)
        assertEquals("", tabs.active.draft)
        assertTrue(tabs.items.isEmpty())
    }

    @Test fun distinctPathsOrPortsDoNotSwitchAnExistingPage() {
        val tabs = BrowserTabs()
        tabs.openSite(web, false)
        val original = tabs.active
        for (url in listOf("http://100.64.0.7:20469/", web.url + "?files", web.url + "admin")) {
            tabs.showHome()
            tabs.openSite(web.copy(url = url), false)
            assertNotSame(original, tabs.active)
            assertEquals(url, tabs.active.address)
        }
        assertEquals(web.url, original.address)
        assertEquals(4, tabs.items.size)
    }

    @Test fun standaloneDownloadReturnsToTheOnlyHome() {
        val tabs = BrowserTabs()
        val home = tabs.active
        tabs.openSite(InternalService("APK", "http://nas.local/Amber.apk"), false)
        assertTrue(tabs.active.firstFramePending)
        tabs.finishAttachment(tabs.active, null)
        assertSame(home, tabs.active)
        assertTrue(tabs.items.isEmpty())
    }

    @Test fun followingAnAttachmentDoesNotReplaceALivePage() {
        val tabs = BrowserTabs()
        tabs.openSite(lan, false)
        val tab = tabs.active
        tab.commitPage()
        val doc = tab.document
        tab.startLoading()
        tabs.finishAttachment(tab, lan.url)
        assertFalse(tab.isHome)
        assertSame(doc, tab.document)
        assertNull(tab.loadingSince)
        assertEquals(lan.url, tab.address)
    }

    @Test fun typedAddressAndFailureRetryAreRealNavigations() {
        val tabs = BrowserTabs()
        tabs.openSite(web, false)
        val first = tabs.active.document
        tabs.active.finishLoading { "error" }
        tabs.openSite(web, false)
        assertNotSame(first, tabs.active.document)
        assertEquals("", tabs.active.error)
        val next = tabs.active.document
        tabs.openSite(web, false, reuse = false)
        assertNotSame(next, tabs.active.document)
    }
}
