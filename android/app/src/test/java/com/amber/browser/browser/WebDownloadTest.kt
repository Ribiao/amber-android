package com.amber.browser.browser

import com.amber.browser.download.DownloadMeter
import com.amber.browser.download.fileLimit
import com.amber.browser.download.isPackageDownload
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class WebDownloadTest {
    @get:org.junit.Rule val resources = com.amber.browser.ChineseResources()

    private val base = "http://100.64.0.42:1469"
    private fun file(header: String?, page: String = base, length: Long = 4) = checkNotNull(
        WebDownload.parse("$base/download?name=test%20%2B%20file.txt", page, header, "application/octet-stream", length, "Amber"))

    @Test fun packagesAreSaveOnlyByNameOrType() {
        assertTrue(isPackageDownload("Amber.APK", "application/octet-stream"))
        assertTrue(isPackageDownload("Amber (1).apk", null))
        assertTrue(isPackageDownload("download", "Application/Vnd.Android.Package-Archive; charset=utf-8"))
        assertFalse(isPackageDownload("Amber.apk.txt", "text/plain"))
        assertFalse(isPackageDownload("manual.pdf", "application/pdf"))
        assertFalse(isPackageDownload("photo.png", null))
    }

    @Test fun fileNamesAndOrigins() {
        assertEquals("中文 + 1.pdf", file("attachment; filename=fallback.pdf; filename*=utf-8''%E4%B8%AD%E6%96%87%20+%201.pdf").name)
        assertEquals("test + file.txt", file(null).name)
        assertEquals("a;b.apk", file("attachment; filename=\"../a;b.apk\"").name)
        assertTrue(file(null).sameOrigin)
        assertFalse(file(null, "$base.evil").sameOrigin)
        assertFalse(file(null, "http://100.64.0.42:7822/").sameOrigin)
        assertFalse(file(null, "https://100.64.0.42:1469/").sameOrigin)
        for (address in listOf("blob:$base/id","file:///tmp/file","http://someone@host/path","data:,content"))
            assertNull(WebDownload.parse(address,base,null,null,0,null))
    }

    @Test fun routeOnlyMappedAddressesAndNeverLeakPrivateDownloads() {
        for(host in listOf("100.64.0.0","100.127.255.255","10.44.3.16","Nas.Amber.")) {
            val proxy = NetworkRoutes(setOf("nas.amber"), listOf("10.44.3.0/24")).downloadProxy(host, 10201)
            assertNotNull(proxy)
        }
        for(host in listOf("100.63.255.255","100.128.0.0","example.net","127.0.0.1"))
            assertNull(NetworkRoutes(emptySet(), emptyList()).downloadProxy(host, 0))
        assertThrows(IllegalStateException::class.java) {
            NetworkRoutes(emptySet(), emptyList()).downloadProxy("100.64.0.42", 0)
        }
    }

    @Test fun unknownLengthStreamsRemainBounded() {
        val meter = DownloadMeter(-1,0)
        meter.record(1024)
        assertEquals(1024, meter.sample(1000).bytes)
        assertEquals(0, meter.sample(1000).percent)
        meter.finish()
        assertThrows(IllegalStateException::class.java) { meter.record(fileLimit.toInt()) }
    }

    @Test fun privateTransferActuallyUsesHttpProxy() {
        ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { server ->
            server.soTimeout = 4000
            val incoming = CompletableFuture.supplyAsync {
                server.accept().use { socket ->
                    socket.soTimeout = 4000
                    val reader = socket.getInputStream().bufferedReader()
                    val headers = generateSequence { reader.readLine() }.takeWhile { it.isNotEmpty() }.toList()
                    socket.getOutputStream().write("HTTP/1.1 200 OK\r\nContent-Type: text/plain; charset=utf-8\r\nContent-Length: 4\r\nConnection: close\r\n\r\ntest".toByteArray())
                    headers
                }
            }
            val link = file(null,"https://different.invalid/")
            val proxy = NetworkRoutes(emptySet(), emptyList()).downloadProxy(link.url.host, server.localPort)
            runBlocking {
                WebTransfer().receive(link,proxy,"should-not-send") { size, stream, type ->
                    assertEquals("text/plain", type)
                    assertEquals(4L,size)
                    assertEquals("test",stream.reader().readText())
                }
            }
            val headers = incoming.get(4,TimeUnit.SECONDS)
            assertTrue(headers.first().startsWith("GET $base/download?"))
            assertFalse(headers.any { it.startsWith("Cookie:",true) })
        }
    }
}
