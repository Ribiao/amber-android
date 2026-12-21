package com.amber.browser.download

import com.amber.browser.R
import com.amber.browser.appString

internal const val fileLimit = 512L * 1024 * 1024

// The receiver only publishes byte counts. Sampling on the UI side means a
// slow frame cannot hold up the stream and a stalled connection shows 0 B/s.
internal class DownloadMeter(val total: Long, started: Long) {
    @Volatile var received = 0L
        private set
    private var lastTime = started
    private var lastBytes = 0L

    init { require(total in -1..fileLimit) }

    fun record(count: Int) {
        check(count > 0 && received + count <= fileLimit) { appString(R.string.file_too_large) }
        check(total < 0 || received + count <= total) { appString(R.string.excess_data) }
        received += count
    }

    fun finish() = check(total < 0 || received == total) { appString(R.string.incomplete) }

    fun sample(now: Long): Sample {
        val bytes = received
        val elapsed = now - lastTime
        if (elapsed <= 0) return Sample(bytes, total, null)
        val rate = (bytes - lastBytes) * 1000L / elapsed
        lastTime = now
        lastBytes = bytes
        return Sample(bytes, total, rate)
    }

    data class Sample(val bytes: Long, val total: Long, val rate: Long?) {
        val fraction get() = if (total < 0) 0f else if (total == 0L) 1f else bytes.toFloat() / total
        val percent get() = if (total < 0) 0L else if (total == 0L) 100L else bytes * 100L / total
    }
}
