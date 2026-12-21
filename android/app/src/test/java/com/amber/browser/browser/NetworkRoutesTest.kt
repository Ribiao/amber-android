package com.amber.browser.browser

import org.junit.Assert.*
import org.junit.Test

class NetworkRoutesTest {
    @get:org.junit.Rule val resources = com.amber.browser.ChineseResources()

    private val routes = NetworkRoutes(setOf("Nas.Example."), listOf("10.10.4.5/24", "10.10.4.1/24", "100.64.0.0/10"))

    @Test fun browserRuleAndDownloadDecisionsUseTheSameNormalizedSubnets() {
        assertEquals(listOf("nas.example", "10.10.4.0/24", "100.64.0.0/10"), routes.rules)
        for (host in listOf("NAS.EXAMPLE", "10.10.4.0", "10.10.4.255", "100.64.0.1", "100.127.255.255")) {
            assertTrue(routes.needsTunnel("http://$host:1469/foo"))
            assertNotNull(routes.downloadProxy(host, 8880))
        }
        for (host in listOf("nas.example.net", "10.10.5.0", "192.168.0.7", "127.0.0.1", "[::1]", "localhost")) {
            assertFalse(routes.needsTunnel("http://$host:8880/?return=http://100.64.0.1:1469"))
            assertNull(routes.downloadProxy(host, 0))
        }
    }

    @Test fun systemExceptionsCannotOverrideMeshRoutes() {
        val separate = listOf("localhost", "192.168.*", "*.lan", "192.168.1.0/24", "example.org")
        val conflict = listOf("NAS.EXAMPLE", "*.example", "100.64.0.1", "100.64.0.0/10", "100.*",
            "10.10.*", "10.10.4.0/25", "*", "<-loopback>")
        assertEquals(separate, routes.systemBypass(separate + conflict))
    }

    @Test fun malformedNetworkIsNotASilentFallback() {
        for (cidr in listOf("10.0.0.1", "10.0.0.1/33", "127.0.0.0/0", "dog/8", "0/0")) {
            assertThrows(IllegalArgumentException::class.java) { NetworkRoutes(emptySet(), listOf(cidr)) }
        }
    }
}
