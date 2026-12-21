package com.amber.browser.data

import org.junit.Assert.*
import org.junit.Test

class LegacySitesTest {
    @Test fun duplicateLegacyNamesKeepTheirFirstPositionAndTitle() {
        val first = InternalService("收藏", "http://nas/")
        val ports = InternalService("收藏", "http://nas:8080/")
        val alias = InternalService("第二个名称", "NAS:80")
        assertEquals(listOf(first, ports), importComputers(listOf(first, ports, alias), null).sites)
    }

    private val a = "100.64.0.7"
    private val b = "100.64.0.8"
    private val old = InternalService("旧站点", "http://$a:7823/")

    @Test fun ambiguousBookmarksDoNotCreateStartPage() {
        assertNull(oldComputer(emptyList(), listOf(old, InternalService("B", "http://$b:1469/"))))
        assertNull(oldComputer(listOf("not-a-host", "$a:7822"), listOf(InternalService("A", "http://$a:7822/"))))
        assertEquals(a, oldComputer(listOf(null), listOf(old)))
        assertEquals(b, oldComputer(listOf(b, a), listOf(old)))
    }

    @Test fun convertAddressesOnceAndKeepCustomNames() {
        val existing = InternalService("已命名的设备", "http://$a:1469")
        val imported = importComputers(listOf(existing, old), a, 1469, mapOf(a to 1469, b to 20469))
        assertEquals("http://$a:1469/", imported.start)
        assertEquals(listOf(existing, old, InternalService("Amber Web · $b", "http://$b:20469/")), imported.sites)
    }

    @Test fun neverUseAnOldAgentPortOrAProductSpecificPathForNewSites() {
        assertEquals("http://$a:1469/", importComputers(emptyList(), a).start)
        assertEquals("http://$a/", importComputers(emptyList(), a, 80).start)
        assertNull(importComputers(emptyList(), null, computers = mapOf(a to 1469)).start)
        assertTrue(importComputers(emptyList(), "bad-host").sites.isEmpty())
    }
}
