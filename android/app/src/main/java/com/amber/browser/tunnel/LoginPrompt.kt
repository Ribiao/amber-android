package com.amber.browser.tunnel

// Main-thread only. The engine can request SSO after the user presses Home.
// Keep the URL in memory until we can present it, at most once per attempt.
internal class LoginPrompt {
    private var pending: String? = null
    var waiting = false
        private set

    fun request(url: String): Boolean {
        if (waiting) return false
        waiting = true
        pending = url
        return true
    }

    fun takeUrl(visible: Boolean): String? {
        if (!visible) return null
        return pending.also { pending = null }
    }

    fun clear() {
        pending = null
        waiting = false
    }
}
