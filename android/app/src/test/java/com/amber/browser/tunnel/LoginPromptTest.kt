package com.amber.browser.tunnel

import org.junit.Assert.*
import org.junit.Test

class LoginPromptTest {
    @Test fun authorizedLaunchDoesNotOpenBrowser() {
        val login = LoginPrompt()
        assertNull(login.takeUrl(true))
        assertFalse(login.waiting)
    }

    @Test fun deferUntilVisibleAndNeverRelaunchOnReturn() {
        val login = LoginPrompt()
        assertTrue(login.request("https://example.test/sso"))
        assertNull(login.takeUrl(false))
        assertTrue(login.waiting)
        assertFalse(login.request("https://example.test/duplicate"))
        assertEquals("https://example.test/sso", login.takeUrl(true))
        assertTrue(login.waiting)
        assertNull(login.takeUrl(true))
        assertFalse(login.request("https://example.test/sso"))
    }

    @Test fun cancellationClearsDeferredUrlBeforeNewAttempt() {
        val login = LoginPrompt()
        login.request("https://example.test/expired")
        login.clear()
        assertNull(login.takeUrl(true))
        assertFalse(login.waiting)
        assertTrue(login.request("https://example.test/new"))
        assertEquals("https://example.test/new", login.takeUrl(true))
    }
}
