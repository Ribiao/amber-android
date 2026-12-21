package com.amber.browser.browser

import com.amber.browser.tunnel.AccessNode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DiagnosticTest {
    @get:org.junit.Rule val resources = com.amber.browser.ChineseResources()

    private val node = AccessNode("test", "100.64.0.2", "", true, emptyList())

    @Test fun unknownPathIsNotMarkedDirect() {
        assertEquals("在线", node.pathLabel)
        assertEquals("中继", node.copy(relayed = true, latencyMs = 52).pathLabel)
        assertEquals("直连", node.copy(relayed = false).pathLabel)
        assertEquals("直连 · 17 ms", node.copy(relayed = false, latencyMs = 17).pathLabel)
    }

    @Test fun noTimingForUnloadedPage() {
        assertTrue(describeTiming(0.0, 0.0, 0.0, 0).contains("暂无"))
        assertTrue(describeTiming(10.0, 12.0, 0.0, 0).contains("缓存"))
    }

    @Test fun onlyReportsAvailableContentPaint() {
        val label = "首次内容绘制"
        assertTrue(describeTiming(20.0, 34.0, 62.0, 10, 88.5).contains("$label　88 ms"))
        for (missing in listOf(0.0, -1.0, Double.NaN, Double.POSITIVE_INFINITY)) {
            assertFalse(describeTiming(20.0, 34.0, 62.0, 10, missing).contains(label))
        }
    }

    @Test fun distinguishesDocumentAndPageTimings() {
        val text = describeTiming(40.0, 57.0, 128.0, 512)
        for (value in listOf("40 ms", "17 ms", "128 ms", "512 字节")) assertTrue(text.contains(value))
        assertFalse(text.contains("缓存"))
    }
}
