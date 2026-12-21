package com.amber.browser.data

import java.io.File
import org.junit.Assert.*
import org.junit.Test

class ManagementTest {
    @Test fun validateAndCanonicalizeControllers() {
        for (value in listOf("api.netbird.io", "HTTPS://API.NETBIRD.IO:443/", DEFAULT_NETBIRD))
            assertEquals(DEFAULT_NETBIRD, managementOrigin(value))
        assertEquals("https://lab.example:9443", managementOrigin("lab.example:9443"))
        assertEquals("http://127.0.0.1", managementOrigin("http://127.0.0.1:80/"))
        assertEquals("https://[::1]:9443", managementOrigin("https://[::1]:9443"))
        for (value in listOf("", "://", "https://", "http://evil.test@lab.example", "ftp://lab.example",
            "https://a:0", "http://lab.example:65536", "https://a/path", "a#x", "a?q=1", "a:", "a b"))
            assertNull(value, managementOrigin(value))
    }

    @Test fun allFreshNetBirdProfilesArePartitionedByAuthority() {
        val root = File("/private/app")
        val netbird = NetworkProfiles(root)
        fun path(url: String) = netbird.identityFile(ConnectionProfile.NetBird(requireNotNull(managementOrigin(url))))
        val old = File(root, "netbird/config.json")
        assertNotEquals(old, path(DEFAULT_NETBIRD))
        assertEquals(path(DEFAULT_NETBIRD), path("api.netbird.io:443"))
        assertNotEquals(path(DEFAULT_NETBIRD), path("lab.example"))
        assertNotEquals(old, path("lab.example"))
        assertEquals(path("lab.example"), path("https://LAB.EXAMPLE:443"))
        assertNotEquals(path("lab.example"), path("lab.example:9443"))
        assertTrue(path("lab.example").path.matches(Regex("/private/app/netbird/profiles/amber-[a-f0-9]{64}/config.json")))
        assertEquals(File(root, "tailscale/config.json"), netbird.identityFile(ConnectionProfile.Tailscale))
    }
}
