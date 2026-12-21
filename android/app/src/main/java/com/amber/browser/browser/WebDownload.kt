package com.amber.browser.browser

import com.amber.browser.R
import com.amber.browser.appString
import com.amber.browser.download.fileLimit
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.Proxy
import java.net.URI
import java.net.URLDecoder

// No Cookie or WebView in the download descriptor. The URL may contain a
// temporary query, so do not put it in notifications, logs or Intents.
internal class WebDownload private constructor(
    val url: URI, val name: String, val userAgent: String, val sameOrigin: Boolean,
    val mime: String, val length: Long,
) {
    companion object {
        private val encodedName = Regex("""(?:^|;)\s*filename\*\s*=\s*UTF-8'[^']*'([^;]+)""", RegexOption.IGNORE_CASE)
        private val plainName = Regex("""(?:^|;)\s*filename\s*=\s*(?:"([^"]*)"|([^;]*))""", RegexOption.IGNORE_CASE)
        private fun decode(value: String) = runCatching {
            URLDecoder.decode(value.replace("+", "%2B"), "UTF-8")
        }.getOrNull()

        fun parse(address: String, page: String?, disposition: String?, type: String?, size: Long, agent: String?): WebDownload? {
            val uri = runCatching { URI(address) }.getOrNull() ?: return null
            if (uri.scheme !in setOf("http", "https") || uri.host.isNullOrBlank() ||
                uri.rawUserInfo != null || uri.port == 0 || uri.port > 65535) return null
            val header = disposition.orEmpty()
            val raw = encodedName.find(header)?.groupValues?.get(1)?.trim()?.let(::decode)
                ?: plainName.find(header)?.groupValues?.let { it[1].ifBlank { it[2] } }
                ?: uri.rawQuery?.split('&')?.firstOrNull { it.startsWith("name=") }?.substringAfter('=')?.let(::decode)
                ?: decode(uri.rawPath.orEmpty().substringAfterLast('/')).orEmpty()
            val name = raw.substringAfterLast('/').substringAfterLast('\\')
                .filterNot { it.isISOControl() || it.category == CharCategory.FORMAT || it in ":*?\"<>|" }
                .trim().trim('.').takeIf { it.isNotBlank() && it.toByteArray().size <= 240 } ?: "download"
            val parent = runCatching { URI(page.orEmpty()) }.getOrNull()
            val same = parent != null && parent.scheme == uri.scheme &&
                parent.host.equals(uri.host, true) && parent.port == uri.port
            return WebDownload(uri, name, agent.orEmpty(), same,
                type.orEmpty().substringBefore(';').trim().lowercase(), size.coerceAtLeast(-1))
        }
    }
}

internal class WebTransfer {
    @Volatile private var connection: HttpURLConnection? = null
    @Volatile private var cancelled = false

    fun cancel() {
        cancelled = true
        connection?.disconnect()
    }

    suspend fun receive(file: WebDownload, proxy: Proxy?, cookie: String?, consume: suspend (Long, InputStream, String) -> Unit) {
        val url = file.url.toURL()
        val http = (if (proxy == null) url.openConnection() else url.openConnection(proxy)) as HttpURLConnection
        connection = http
        try {
            check(!cancelled)
            http.connectTimeout = 30_000
            http.readTimeout = 45_000
            // WebView supplies the final URL. Never replay the session to a redirect.
            http.instanceFollowRedirects = false
            http.useCaches = false
            http.setRequestProperty("Accept-Encoding", "identity")
            if (file.userAgent.isNotBlank()) http.setRequestProperty("User-Agent", file.userAgent)
            if (file.sameOrigin && !cookie.isNullOrEmpty()) http.setRequestProperty("Cookie", cookie)
            val status = http.responseCode
            check(status == 200) { appString(R.string.download_http, status) }
            val type = http.contentType.orEmpty().substringBefore(';').trim().lowercase()
            check(type != "text/html" || file.mime == type) { appString(R.string.download_html) }
            val size = http.contentLengthLong
            check(size <= fileLimit && file.length <= fileLimit) { appString(R.string.file_too_large) }
            check(size < 0 || file.length <= 0 || file.length == size) { appString(R.string.file_changed) }
            val total = if (size >= 0) size else file.length.takeIf { it > 0 } ?: -1L
            http.inputStream.use { consume(total, it, type) }
        } finally {
            connection = null
            http.disconnect()
        }
    }
}
