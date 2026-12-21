package com.amber.browser.browser

import com.amber.browser.data.InternalService
import org.junit.Assert.*
import org.junit.Test

class PageDocumentTest {
    @Test fun normalPageIsInspectedOnceAndReceivesNoRuntime() {
        val doc = PageDocument()
        doc.inspect { _, done -> done("false") }
        doc.inspect { _, _ -> fail("duplicate inspection") }
        doc.bind("install") { fail("unexpected terminal") }
        doc.visibility(true) { fail("unexpected activity event") }
        assertFalse(doc.isTerminal)
    }

    @Test fun previousNavigationCannotPromoteANewDocument() {
        val tab = BrowserTab(1)
        lateinit var complete: (String?) -> Unit
        tab.document.inspect { _, done -> complete = done }
        tab.beginNavigation()
        complete("true")
        assertFalse(tab.document.isTerminal)
    }

    @Test fun oneRuntimePerDocumentEvenAfterSwitchingTabs() {
        val tabs = BrowserTabs()
        tabs.openSite(InternalService("Page", "https://example.test"), false)
        val page = tabs.active
        val calls = mutableListOf<String>()
        val doc = page.document
        doc.inspect { _, done -> done("true") }
        doc.bind("install", calls::add)
        doc.visibility(false, calls::add)
        tabs.showHome()
        tabs.select(page)
        assertSame(doc, tabs.active.document)
        doc.bind("duplicate", calls::add)
        doc.visibility(true, calls::add)
        assertEquals(3, calls.size)
        assertEquals("install", calls[0])
        assertTrue(calls[1].endsWith("(false)"))
        assertTrue(calls[2].endsWith("(true)"))
        page.release()
        assertFalse(page.document.bound)
    }
}
