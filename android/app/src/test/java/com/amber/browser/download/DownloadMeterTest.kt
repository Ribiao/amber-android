package com.amber.browser.download

import org.junit.Assert.*
import org.junit.Test

class DownloadMeterTest {
    @get:org.junit.Rule val resources = com.amber.browser.ChineseResources()

    @Test fun samplesActualElapsedTimeAndStalls() {
        val meter = DownloadMeter(2048, 1000)
        meter.record(1024)
        assertNull(meter.sample(1000).rate)
        val half = meter.sample(1500)
        assertEquals(50L, half.percent)
        assertEquals(2048L, half.rate)
        assertEquals(0L, meter.sample(2500).rate)
        meter.record(1024)
        assertEquals(512L, meter.sample(4500).rate)
        meter.finish()
    }

    @Test fun emptyAndLargeFiles() {
        DownloadMeter(0, 0).also {
            it.finish()
            assertEquals(100L, it.sample(10).percent)
        }
        val meter = DownloadMeter(fileLimit, 100)
        meter.record(fileLimit.toInt())
        val full = meter.sample(1100)
        assertEquals(fileLimit, full.rate)
        assertEquals(100L, full.percent)
    }

    @Test fun rejectsTruncatedOrExcessBytes() {
        val meter = DownloadMeter(8, 0)
        meter.record(7)
        assertThrows(IllegalStateException::class.java) { meter.finish() }
        assertThrows(IllegalStateException::class.java) { meter.record(2) }
        assertEquals(7L, meter.received)
    }
}
