package com.amber.browser.browser

import com.amber.browser.data.InternalService
import org.junit.Assert.*
import org.junit.Test

class AddressTest {
    @Test fun canonicalRootIsIndependentOfQueryAndFragment() {
        assertEquals(siteKey("NAS?files"), siteKey("http://nas:80/?files"))
        assertEquals(siteKey("nas#tab"), siteKey("http://nas/#tab"))
        assertEquals(siteKey("nas?next=http://intranet/"), siteKey("nas/?next=http://intranet/"))
        assertNotEquals(siteKey("nas?a=1"), siteKey("nas?a=2"))
        assertNotEquals(siteKey("nas#tab"), siteKey("nas#other"))
        assertNotEquals(siteKey("nas/docs"), siteKey("nas/docs/"))
        assertNotEquals(siteKey("nas/Docs"), siteKey("nas/docs"))
        assertNotEquals(siteKey("nas?next=/"), siteKey("nas?next="))
        assertNotEquals(siteKey("nas//"), siteKey("nas/"))
    }

    @Test fun matchesServiceByNameOrUrl() {
        val service = InternalService("运维 NAS", "https://storage.local")
        val services = listOf(service, InternalService("终端", "http://shell.local"))
        assertEquals(listOf(service), services.matchingServices("nas"))
        assertEquals(listOf(service), services.matchingServices("STORAGE"))
        assertEquals(services, services.matchingServices(""))
        assertTrue(services.matchingServices("no match").isEmpty())
    }

    @Test fun localHostsAndAddressesNeverBecomeSearchQueries() {
        for (target in listOf("nas:8080/Files", "nas", "localhost", "[::1]:8080", "nas.local:5555/D",
            "nas.lan", "router.home.arpa", "printer.internal", "192.168.7.2", "100.64.0.7:1469/?files")) {
            assertEquals(target, "http://$target", webAddress(" $target "))
        }
        assertEquals("https://nas:5001/", webAddress("https://NAS:5001/"))
        assertEquals("http://localhost/a%20b", webAddress("LOCALHOST/a b"))
        assertNull(webAddress("a b&c"))
        assertNull(webAddress("nas :5000"))
    }

    @Test fun keepsHttpsAndPathCase() {
        assertEquals("https://example.org/A", webAddress("example.org/A"))
        assertEquals("https://example.org/A?q=B#C", webAddress("HTTPS://example.ORG/A?q=B#C"))
        assertEquals("http://nas/文件%20夹/?q=A%2FB#x", webAddress("http://NAS:80/文件%20夹/?q=A%2FB#x"))
        assertEquals("https://xn--fsqu00a.example", webAddress("例子.example"))
        assertEquals("http://nas/?next=https://intranet", webAddress("nas/?next=https://intranet"))
    }

    @Test fun malformedUrlsAndNativeSchemesAreNotNavigations() {
        for (target in listOf("", "file:///tmp", "about:blank", "intent://browser", "javascript:alert(1)",
            "//host", "data:,foo", "nas:", "nas:0", "nas:99999", "nas:-1", "host:5000:90", "100.064.0.1",
            "100.64.0.256", "http://user:pass@nas", "http://host/%xx", "http://bad\nheader", "host\\name",
            "http://example.test:123abc", "[::1", "http:///path", "127.1", "http://0x7f000001[@]")) {
            assertNull(target, webAddress(target))
        }
    }

    @Test fun pathIsVisibleButTokensAreOmittedFromLists() {
        assertEquals("nas.local:5000/files", locationLabel("Files", "http://nas.local:5000/files?q=test#fragment"))
        assertEquals("https://intranet", locationLabel("intranet", "https://user@intranet/?t=value"))
    }

    @Test fun explicitAddressesWinOverNamesAndPreserveRoutes() {
        val named = InternalService("nas.local", "http://other.lan")
        assertNull(listOf(named).resolveSite(named.name))
        assertEquals(siteKey("https://NAS:443/"), siteKey("https://nas"))
        assertNotEquals(siteKey("https://nas/docs/"), siteKey("https://nas/docs"))
        assertNotEquals(siteKey("http://nas"), siteKey("http://nas/?files"))
        assertNotEquals(siteKey("http://nas:1469"), siteKey("http://nas:8080"))
    }
}
