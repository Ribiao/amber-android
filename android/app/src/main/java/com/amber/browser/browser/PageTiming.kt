package com.amber.browser.browser

import android.webkit.WebView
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
    if (!firstByte.isFinite() || firstByte <= 0) return "暂无页面计时数据，请在加载完成后重试"
    return buildString {
        appendLine("首字节　${firstByte.toLong()} ms")
        if (responseEnd >= firstByte) appendLine("主文档接收　${(responseEnd - firstByte).toLong()} ms")
        if (firstPaint.isFinite() && firstPaint > 0) {
            appendLine("首次内容绘制　${firstPaint.toLong()} ms")
        }
        appendLine(if (loadEnd >= firstByte) "页面加载　${loadEnd.toLong()} ms" else "页面仍在加载")
        appendLine(if (bytes > 0) "主文档传输　$bytes 字节" else "传输量未知，可能使用了缓存")
        append("\n从本次导航开始计时，包含服务端响应和浏览器处理时间。")
    }
}
