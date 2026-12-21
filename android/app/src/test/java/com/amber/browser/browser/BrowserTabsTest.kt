package com.amber.browser.browser

import com.amber.browser.data.InternalService
import org.junit.Assert.*
import org.junit.Test

class BrowserTabsTest {
    private val tabs = BrowserTabs()
    private val home = tabs.active

    @Test fun titleFollowsThePageWithoutExposingNavigationDetails() {
        val tab = BrowserTab(1)
        val url = "https://example.test:8443/a?code=secret#fragment"
        tab.navigate("Old bookmark", url)
        assertEquals("example.test:8443", tab.chromeTitle)
        for (title in listOf(null, "", "  ", url, url.uppercase(), "example.test:8443/a?code=secret",
                "//example.test/a", "about:blank", "data:text/plain,secret", "\u202ehttps://example.test/?token")) {
            tab.pageTitle = pageLabel(title, url)
            assertEquals("example.test:8443", tab.chromeTitle)
        }
        tab.pageTitle = pageLabel(" Lab\n\u202e ·  t1\t· Shell ", url)
        assertEquals("Lab · t1 · Shell", tab.chromeTitle)
        tab.pageTitle = pageLabel("Lab · t2 · 工作区", url)
        assertEquals("Lab · t2 · 工作区", tab.chromeTitle)
        assertEquals("x".repeat(159), pageLabel("x".repeat(159) + "🟢", url))
        tab.finishLoading { "offline" }
        assertEquals("example.test:8443", tab.chromeTitle)
        tab.navigate("New bookmark", "http://192.0.2.1:1469/?key=private")
        assertEquals("192.0.2.1:1469", tab.chromeTitle)
    }

    private fun page(name: String): BrowserTab {
        tabs.openSite(InternalService(name, "https://example.test/$name"), false, newTab = true)
        return tabs.active
    }

    @Test fun swipesWrapInTabOrderWithoutVisitingHome() {
        val first = page("first")
        val last = page("last")
        tabs.select(first)
        tabs.beginNewTab()
        val middle = page("middle")
        assertEquals(listOf(first, middle, last), tabs.items)
        assertSame(middle, tabs.active)
        fun swipe(delta: Int, expected: BrowserTab) {
            val before = tabs.active
            val target = tabs.adjacent(delta)
            assertSame(before, tabs.active)
            assertSame(expected, target)
            tabs.select(requireNotNull(target))
        }
        swipe(1, last)
        swipe(1, first)
        swipe(-1, last)
        swipe(-1, middle)
        swipe(-1, first)
        assertEquals(listOf(first, middle, last), tabs.items)
        tabs.showHome()
        assertNull(tabs.adjacent(1))
        assertNull(tabs.adjacent(-1))
        assertSame(home, tabs.active)
    }

    @Test fun swipesUseOnlyOpenPagesAndRespectUndo() {
        assertNull(tabs.adjacent(1))
        val first = page("first")
        assertNull(tabs.adjacent(1))
        assertNull(tabs.adjacent(-1))
        val second = page("second")
        val third = page("third")
        tabs.select(first)
        tabs.closeWithUndo(third)
        assertSame(second, tabs.adjacent(-1))
        assertSame(second, tabs.adjacent(1))
        tabs.undoClose()
        assertSame(third, tabs.active)
        assertSame(first, tabs.adjacent(1))
        assertSame(second, tabs.adjacent(-1))
    }

    @Test fun closeUsesVisitOrderAcrossVisitsToHome() {
        val a = page("a")
        tabs.showHome()
        val b = page("b")
        tabs.showHome()
        val c = page("c")
        tabs.select(a)
        tabs.close(a)
        assertSame(c, tabs.active)
        tabs.close(c)
        assertSame(b, tabs.active)
    }

    @Test fun closingAnInactiveTabDoesNotStealFocusOrRestoreClosedTabs() {
        val a = page("a")
        val b = page("b")
        tabs.close(a)
        tabs.close(a)
        tabs.select(a)
        assertSame(b, tabs.active)
        tabs.showHome()
        assertEquals(listOf(b), tabs.items)
        assertEquals(listOf(b), tabs.recentPages())
    }

    @Test fun closingLastPageReusesTheOnlyHome() {
        assertTrue(tabs.items.isEmpty())
        tabs.close(home)
        val tab = page("a")
        tabs.close(tab)
        assertSame(home, tabs.active)
        assertTrue(tabs.items.isEmpty())
        assertTrue(tabs.recentPages().isEmpty())
        assertFalse(tabs.cancelNewTab())
    }

    @Test fun newTabDefersAllocationAndBackRestoresTheSource() {
        val tab = page("a")
        repeat(3) { tabs.beginNewTab() }
        assertTrue(home.focusOnOpen)
        assertSame(home, tabs.active)
        assertEquals(listOf(tab), tabs.items)
        home.draft = "alpha"
        assertTrue(tabs.cancelNewTab())
        assertSame(tab, tabs.active)
        assertFalse(home.focusOnOpen)
        tabs.showHome()
        assertSame(home, tabs.active)
        assertEquals("alpha", home.draft)
        assertFalse(tabs.cancelNewTab())
    }

    @Test fun explicitNewTabCanOpenTheSameAddressTwice() {
        val a = page("a")
        tabs.beginNewTab()
        val site = InternalService(a.title, a.address)
        tabs.openSite(site, false)
        assertNotSame(a, tabs.active)
        assertEquals(2, tabs.items.size)
        tabs.showHome()
        tabs.openSite(site, false)
        assertSame(a, tabs.active)
        assertEquals(2, tabs.items.size)
    }

    @Test fun homeNeverEntersTabOrderAndKeepsTheLiveDocument() {
        val tab = page("web")
        val original = tab.document
        tab.pageTitle = "Workspace"
        repeat(5) {
            tabs.showHome()
            tabs.showHome()
            assertSame(home, tabs.active)
            assertFalse(home.focusOnOpen)
            assertEquals(listOf(tab), tabs.items)
            assertEquals(listOf(tab), tabs.recentPages())
            tabs.select(tab)
            assertSame(original, tab.document)
            assertEquals("Workspace", tab.displayTitle)
        }
    }

    @Test fun switchingPreservesIndependentDraftsAndTitles() {
        val tab = page("a")
        tab.pageTitle = "Project"
        tab.draft = "unsubmitted"
        tab.editingAddress = true
        tabs.showHome()
        home.draft = "find"
        tabs.select(tab)
        assertEquals("Project", tabs.active.displayTitle)
        assertTrue(tabs.active.editingAddress)
        assertEquals("unsubmitted", tabs.active.draft)
        tabs.showHome()
        assertEquals("find", tabs.active.draft)
        assertEquals(listOf(tab), tabs.items)
    }

    @Test fun overviewHostOmitsCredentialsAndQuery() {
        assertEquals("example.test:8443", "https://user@example.test:8443/path?x=1#abc".tabHost())
        assertEquals("[::1]", "http://[::1]?name=value".tabHost())
    }
}
