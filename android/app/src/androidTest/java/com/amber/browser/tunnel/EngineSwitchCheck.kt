package com.amber.browser.tunnel

import com.amber.browser.STORAGE_CHECK_PACKAGE
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.net.ConnectivityManager
import android.os.IBinder
import android.provider.Settings
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.nio.file.Files
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

@RunWith(AndroidJUnit4::class)
class EngineSwitchCheck {
    private val app get() = InstrumentationRegistry.getInstrumentation().targetContext

    private fun withWorker(test: (ITunnelService) -> Unit) {
        assumeTrue(app.packageName == STORAGE_CHECK_PACKAGE)
        val binders = LinkedBlockingQueue<ITunnelService>()
        val connection = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName, service: IBinder) {
                binders.add(ITunnelService.Stub.asInterface(service))
            }
            override fun onServiceDisconnected(name: ComponentName) = Unit
        }
        assertTrue(app.bindService(Intent(app, TunnelService::class.java), connection, Context.BIND_AUTO_CREATE))
        try {
            val worker = requireNotNull(binders.poll(10, TimeUnit.SECONDS))
            try {
                test(worker)
                assertTrue(worker.asBinder().isBinderAlive)
                assertTrue(binders.isEmpty())
            } finally {
                worker.stop()
            }
        } finally {
            app.unbindService(connection)
        }
    }

    @Test fun oneWorkerDispatchesBothEnginesAndAcceptsAnotherStartAfterFailure() {
        withWorker { worker ->
            // Reach the actual AIDL + JNI + Go validation paths, without
            // creating an identity or making a request to a login service.
            for ((engine, reason) in listOf(
                "netbird" to "management URL is required",
                "tailscale" to "missing state directory",
                "netbird" to "management URL is required",
            )) {
                val responses = LinkedBlockingQueue<String>()
                worker.start(engine, "{}", object : ITunnelCallback.Stub() {
                    override fun onStatusChanged(state: String, detail: String) = Unit
                    override fun onStarted(port: Int) { responses.add("unexpected start") }
                    override fun onOpenLoginUrl(url: String, userCode: String) { responses.add("unexpected login") }
                    override fun onStartError(message: String) { responses.add(message) }
                })
                assertEquals(reason, responses.poll(10, TimeUnit.SECONDS))
                worker.stop()
            }
        }
    }

    @Test(timeout = 40_000) fun cancelInFlightLoginBeforeChangingEnginesOffline() {
        // Only an isolated test device can create disposable SDK state here.
        // No external login or account credentials are required.
        assumeTrue(Settings.Global.getInt(app.contentResolver, Settings.Global.AIRPLANE_MODE_ON, 0) == 1)
        assumeTrue(app.getSystemService(ConnectivityManager::class.java).activeNetwork == null)
        withWorker { worker ->
            val root = Files.createTempDirectory(app.cacheDir.toPath(), "engine-check").toFile()
            try {
                for (engine in listOf("tailscale", "netbird", "tailscale")) {
                    val dir = File(root, engine)
                    val config = JSONObject().put("configPath", File(dir, "config.json").absolutePath)
                    if (engine == "netbird") config.put("managementUrl", "http://127.0.0.1:1")
                    val results = LinkedBlockingQueue<String>()
                    val callback = object : ITunnelCallback.Stub() {
                        override fun onStatusChanged(state: String, detail: String) { results.add(state) }
                        override fun onStarted(port: Int) { results.add("unexpected start") }
                        override fun onOpenLoginUrl(url: String, userCode: String) { results.add("unexpected login") }
                        override fun onStartError(message: String) { results.add("failed") }
                    }
                    worker.start(engine, config.toString(), callback)
                    assertEquals(engine, "connecting", results.poll(6, TimeUnit.SECONDS))
                    assertTrue(dir.isDirectory)
                    if (engine == "tailscale") {
                        // A second login cannot take the active engine's place.
                        assertThrows(IllegalStateException::class.java) { worker.start("netbird", "{}", callback) }
                        assertNull("Tailscale should be waiting for a network", results.poll(350, TimeUnit.MILLISECONDS))
                    }
                    worker.stop()
                    assertFalse(results.contains("unexpected start"))
                    assertFalse(results.contains("unexpected login"))
                    assertThrows(IllegalStateException::class.java) { worker.accessNodes }
                }
            } finally {
                worker.stop()
                root.deleteRecursively()
            }
        }
    }
}
