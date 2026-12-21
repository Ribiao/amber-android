package com.amber.browser.browser

import org.junit.Assert.*
import org.junit.Test

class AccessCodeTest {
    private val origin = "https://amber.example.com"
    private val ticket = "A".repeat(43)
    @Test fun diagnosticsOnlyUseHttpsOrigins() {
        assertEquals(origin, checkOrigin("Amber.example.com"))
        assertEquals(origin, checkOrigin("$origin:443/private?token=secret#fragment"))
        assertEquals("$origin:8443", checkOrigin("amber.example.com:8443?name=secret"))
        for (bad in listOf("", "http://server", "https://u:p@server/", "amber:1|pair|$origin|$ticket",
            "javascript:alert(1)", "$origin:99999", "https://host\\@other")) assertNull(checkOrigin(bad))
    }

    @Test fun distinguishesAuthorityAndPurpose() {
        val pair = AccessCode.parse("amber:1|pair|$origin|$ticket")!!
        assertNull(pair.digits)
        val login = AccessCode.parse("amber:1|login|$origin|$ticket|012345")!!
        assertEquals("$ticket|012345", login.target)
        assertEquals("", login.action)
        val approved = AccessCode.parse("amber:1|manage|$origin|$ticket|012345|remove.$ticket")!!
        assertEquals("remove.$ticket", approved.action)
        assertEquals("$ticket|012345|remove.$ticket", approved.target)
        for (bad in listOf("http://server", "https://user@server", "$origin/", "$origin?url=x",
            "$origin#fragment", "$origin:443", "$origin:99999", "$origin\\@bad")) {
            assertNull(AccessCode.parse("amber:1|pair|$bad|$ticket"))
        }
        for (bad in listOf("amber:1|pair|$origin|abc", "amber:1|login|$origin|$ticket|12345",
            "amber:1|manage|$origin|$ticket|012345|root", "amber:1|login|$origin|$ticket|012345|reset")) {
            assertNull(AccessCode.parse(bad))
        }
    }
}
