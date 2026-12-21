package com.amber.browser.browser

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

// Every top-level navigation owns fresh state. Late callbacks can only mutate
// their old document, even when the new page uses the same URL and WebView.
internal class PageDocument {
    private var inspected = false
    var isTerminal by mutableStateOf(false)
        private set
    var bound by mutableStateOf(false)
        private set

    fun inspect(evaluate: (String, (String?) -> Unit) -> Unit) {
        if (inspected) return
        inspected = true
        evaluate(DETECT) { value ->
            isTerminal = value == "true"
            if (value == null || value == "null") inspected = false
        }
    }

    fun bind(script: String, evaluate: (String) -> Unit) {
        if (!isTerminal || bound) return
        bound = true
        evaluate(script)
    }

    fun visibility(active: Boolean, evaluate: (String) -> Unit) {
        if (bound) evaluate("window.__amberSurfaceV1 && window.__amberSurfaceV1($active)")
    }

    companion object {
        private const val DETECT =
            """!!document.querySelector('meta[name="amber-surface"][content="terminal-v1"],meta[name="ovis-dictionaries"]')"""
    }
}
