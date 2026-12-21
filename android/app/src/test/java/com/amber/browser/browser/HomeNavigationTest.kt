package com.amber.browser.browser

import com.amber.browser.data.InternalService
import org.junit.Assert.*
import org.junit.Test

class HomeNavigationTest {
    @Test fun sameAddressWithDifferentTitlesOnlyAppearsOnce() {
        val first = InternalService("我的工作台", "http://nas/")
        val alias = InternalService("NAS", "HTTP://NAS:80")
        val other = InternalService("我的工作台", "http://nas:8080/")
        assertEquals(listOf(first, other), listOf(first, alias, other).homeSites())
    }

    @Test fun rootAliasesDoNotHideOtherPortsOrDistinctPaths() {
        val urls = listOf("http://nas:80/", "http://nas", "https://nas:443", "https://nas/",
            "https://nas:80/", "https://nas/d", "https://nas/d/", "https://nas/?a=1")
        val shown = urls.map { InternalService("NAS", it) }.homeSites()
        assertEquals(listOf(0, 2, 4, 5, 6, 7).map { urls[it] }, shown.map { it.url })
    }

    @Test fun uniqueLocalMatchDoesNotOverrideAnExplicitAddress() {
        val site = InternalService("Files", "http://nas.home/docs")
        val services = listOf(site, InternalService("Other", "https://other.home"))
        assertEquals(site, services.resolveSite("fil"))
        assertNull(services.resolveSite("nas.home"))
        assertNull(services.resolveSite("home"))
        assertNull(services.resolveSite(""))
    }

    @Test fun undoRestoresPageAtItsPositionAndKeepsDraft() {
        val tabs = BrowserTabs()
        tabs.openSite(InternalService("Page", "https://example.test/"), false)
        val original = tabs.active
        tabs.beginNewTab()
        tabs.active.draft = "project"
        tabs.closeWithUndo(original)
        assertSame(original, tabs.pendingClose)
        tabs.undoClose()
        assertEquals(listOf(original), tabs.items)
        assertSame(original, tabs.active)
        tabs.showHome()
        assertEquals("project", tabs.active.draft)
        assertNull(tabs.pendingClose)
    }

    @Test fun undoLastTabCanExpireWithoutLeavingAPlaceholder() {
        val tabs = BrowserTabs()
        tabs.openSite(InternalService("Page", "https://example.test/"), false)
        val original = tabs.active
        tabs.closeWithUndo(original)
        tabs.undoClose()
        assertEquals(listOf(original), tabs.items)
        tabs.closeWithUndo(original)
        tabs.discardClosed()
        tabs.undoClose()
        assertTrue(tabs.active.isHome)
        assertEquals("", tabs.active.draft)
        assertNull(tabs.pendingClose)
    }

    @Test fun recentOnlyShowsThreeLivePagesInVisitOrder() {
        val tabs = BrowserTabs()
        val pages = (1..4).map { i ->
            tabs.showHome()
            tabs.openSite(InternalService("Page $i", "https://test/$i"), false)
            tabs.active
        }
        tabs.select(pages.first())
        tabs.showHome()
        assertEquals(listOf(pages[0], pages[3], pages[2]), tabs.recentPages())
        tabs.close(pages[3])
        assertEquals(listOf(pages[0], pages[2], pages[1]), tabs.recentPages())
    }
}
