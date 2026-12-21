package com.amber.browser.browser

import android.webkit.WebView
import com.amber.browser.R
import com.amber.browser.appString
import org.json.JSONArray

// Read Navigation Timing only when requested. No extra network request or URL logging.
internal fun WebView.readTiming(show: (String) -> Unit) {
    evaluateJavascript(
        """(() => {
            const n = performance.getEntriesByType('navigation')[0];
            if (!n) return null;
            const paint = performance.getEntriesByName('first-contentful-paint', 'paint')[0];
            return [n.responseStart, n.responseEnd, n.loadEventEnd, n.transferSize, paint ? paint.startTime : 0];
        })()""",
    ) { raw ->
        val values = runCatching { JSONArray(raw) }.getOrNull()
        show(
            describeTiming(
                firstByte = values?.optDouble(0, 0.0) ?: 0.0,
                responseEnd = values?.optDouble(1, 0.0) ?: 0.0,
                loadEnd = values?.optDouble(2, 0.0) ?: 0.0,
                bytes = values?.optLong(3, 0L) ?: 0L,
                firstPaint = values?.optDouble(4, 0.0) ?: 0.0,
            ),
        )
    }
}

internal fun describeTiming(
    firstByte: Double,
    responseEnd: Double,
    loadEnd: Double,
    bytes: Long,
    firstPaint: Double = 0.0,
): String {
    if (!firstByte.isFinite() || firstByte <= 0) return appString(R.string.no_timing)
    return buildString {
        appendLine(appString(R.string.first_byte, firstByte.toLong()))
        if (responseEnd >= firstByte) appendLine(appString(R.string.document_received, (responseEnd - firstByte).toLong()))
        if (firstPaint.isFinite() && firstPaint > 0) {
            appendLine(appString(R.string.first_paint, firstPaint.toLong()))
        }
        appendLine(if (loadEnd >= firstByte) appString(R.string.page_load, loadEnd.toLong()) else appString(R.string.still_loading))
        appendLine(if (bytes > 0) appString(R.string.transfer_size, bytes) else appString(R.string.cached_size))
        append(appString(R.string.timing_hint))
    }
}
