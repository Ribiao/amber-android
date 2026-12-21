package com.amber.browser.browser

import com.amber.browser.STORAGE_CHECK_PACKAGE
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import com.google.zxing.BarcodeFormat
import com.journeyapps.barcodescanner.BarcodeEncoder
import java.io.ByteArrayOutputStream
import android.util.Base64
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.security.KeyStore
import java.security.cert.CertificateFactory
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManagerFactory

// Opt-in integration fixture. Use the isolated storageCheck package, an adb
// reverse to a disposable loopback server, and its per-run test certificate.
@RunWith(AndroidJUnit4::class)
class PairedAccessCheck {
    @Test fun scannerRotationUsesOnlyTheCroppedImage() {
        val plane = com.google.zxing.PlanarYUVLuminanceSource(byteArrayOf(0, 1, 2, 3, 4, 5, 6, 7), 4, 2, 1, 0, 3, 2, false)
        val rotated = plane.quarterTurn()
        assertEquals(2, rotated.width)
        assertEquals(3, rotated.height)
        assertArrayEquals(byteArrayOf(3, 7, 2, 6, 1, 5), rotated.matrix)
    }

    @Test fun recognizesPairingScreenshotAndRejectsNonAmberCodes() {
        val payload = "amber:1|pair|https://test.example.com|" + "x".repeat(43)
        fun screenshot(content: String): AccessCode? {
            val qr = BarcodeEncoder().encodeBitmap(content, BarcodeFormat.QR_CODE, 720, 720)
            val screen = Bitmap.createBitmap(1440, 3120, Bitmap.Config.ARGB_8888)
            val output = ByteArrayOutputStream()
            try {
                Canvas(screen).apply {
                    drawColor(Color.DKGRAY)
                    drawBitmap(qr, 360f, 1200f, null)
                }
                screen.compress(Bitmap.CompressFormat.PNG, 100, output)
            } finally { screen.recycle(); qr.recycle() }
            return decodeAccessImage(output.toByteArray().inputStream())
        }
        assertEquals(AccessCode.parse(payload), screenshot(payload))
        assertNull(screenshot("https://test.example.com"))
        assertNull(decodeAccessImage("not an image".byteInputStream()))
    }

    @Test fun pairSignApproveRevoke() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val fixture = File(context.filesDir, "access-fixture.json")
        assumeTrue(context.packageName == STORAGE_CHECK_PACKAGE && fixture.isFile)
        val input = JSONObject(fixture.readText())
        fixture.delete()
        val code = AccessCode.parse(input.getString("pair"))!!
        assertEquals("https://127.0.0.1:17454", code.origin)
        val access = DeviceAccess(context)
        assumeTrue(code.origin !in access.origins())
        val trust = KeyStore.getInstance(KeyStore.getDefaultType()).apply {
            load(null)
            setCertificateEntry("fixture", CertificateFactory.getInstance("X.509")
                .generateCertificate(input.getString("cert").byteInputStream()))
        }
        val managers = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm()).apply { init(trust) }
        val tls = SSLContext.getInstance("TLS").apply { init(null, managers.trustManagers, null) }
        val previous = HttpsURLConnection.getDefaultSSLSocketFactory()
        try {
            HttpsURLConnection.setDefaultSSLSocketFactory(tls.socketFactory)
            assertTrue(checkAccess(context, code.origin + "/unused?token=secret").contains("HTTP 200"))
            assertTrue(access.origins().isEmpty() || code.origin !in access.origins())
            access.pair(code)
            val origin = code.origin
            assertEquals(1, access.action(origin, "list").getJSONArray("devices").length())
            assertTrue(access.action(origin, "open").getString("cookie").startsWith("__Host-amber="))
            val login = java.net.URI("$origin/auth/start").toURL().openConnection() as HttpsURLConnection
            val start = try {
                login.requestMethod = "POST"
                login.doOutput = true
                login.setRequestProperty("Content-Type", "application/json")
                login.setRequestProperty("Origin", origin)
                login.outputStream.use { it.write("{}".toByteArray()) }
                JSONObject(login.inputStream.bufferedReader().use { it.readText() })
            } finally { login.disconnect() }
            val png = Base64.decode(start.getString("image").substringAfter(','), Base64.DEFAULT)
            val qr = requireNotNull(decodeAccessImage(png.inputStream()))
            assertEquals(start.getString("code"), qr.digits)
            val preview = access.action(origin, "preview", qr.target)
            assertTrue(preview.getInt("remaining") in 1..120)
            assertTrue(preview.getString("client").isNotEmpty())
            assertEquals(1, access.action(origin, "list").getJSONArray("sessions").length())
            access.action(origin, "approve", qr.target)
            val invite = access.action(origin, "invite").getString("qr")
            assertEquals(origin, AccessCode.parse(invite)?.origin)
            access.action(origin, "all")
            assertEquals(0, access.action(origin, "list").getJSONArray("sessions").length())
            access.action(origin, "remove", access.id(origin))
        } finally {
            HttpsURLConnection.setDefaultSSLSocketFactory(previous)
            if (code.origin in access.origins()) access.forget(code.origin)
        }
    }
}
