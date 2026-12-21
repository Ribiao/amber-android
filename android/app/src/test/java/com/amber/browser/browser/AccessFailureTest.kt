package com.amber.browser.browser

import org.junit.Assert.*
import org.junit.Test
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.security.cert.CertificateException
import javax.net.ssl.SSLHandshakeException

class AccessFailureTest {
    @get:org.junit.Rule val resources = com.amber.browser.ChineseResources()

    @Test fun distinguishesNetworkAndAuthorizationWithoutLeakingExceptions() {
        val secret = "private-test-value"
        val host = "server.example"
        fun reason(cause: java.io.IOException) = accessFailure(AccessTransport(host, cause)).also {
            assertTrue(it.contains(host))
            assertFalse(it.contains(secret))
        }
        assertTrue(reason(UnknownHostException(secret)).contains("DNS"))
        assertTrue(reason(SocketTimeoutException(secret)).contains("超时"))
        val reset = SSLHandshakeException(secret).apply { initCause(SocketException(secret)) }
        assertTrue(reason(reset).contains("重置"))
        val invalid = SSLHandshakeException(secret).apply { initCause(CertificateException(secret)) }
        assertTrue(reason(invalid).contains("证书"))
        assertTrue(accessFailure(AccessResponse("pair", 403)).contains("配对码"))
        assertTrue(accessFailure(AccessResponse("nonce", 403)).contains("绑定"))
        assertTrue(accessFailure(AccessResponse("pair", 502)).contains("502"))
    }
}
