package com.amber.browser.data

import com.amber.browser.browser.siteKey

data class InternalService(
    val name: String,
    val url: String,
) {
    // Derived from the original address, independent of the editable title.
    internal val key = siteKey(url)
}

internal fun List<InternalService>.bookmarkConflict(key: String, previous: InternalService?) =
    firstOrNull { it.key == key && it != previous }
