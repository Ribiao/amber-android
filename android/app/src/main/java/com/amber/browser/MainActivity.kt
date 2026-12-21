package com.amber.browser

import android.app.Application
import android.content.Intent
import com.amber.browser.download.Downloads
import com.amber.browser.download.DownloadDialog
import com.amber.browser.download.SHOW_DOWNLOAD
import androidx.compose.runtime.SideEffect
import android.os.Bundle
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.core.view.doOnPreDraw
import androidx.core.view.WindowCompat
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewStartUpConfig
import com.amber.browser.browser.BrowserScreen
import com.amber.browser.data.SettingsRepository
import com.amber.browser.tunnel.TunnelController
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asExecutor

// Created lazily in the main process only. No Activity or WebView is retained.
class AmberApp : Application() {
    override fun onCreate() {
        super.onCreate()
        AppLanguage.initialize(this)
    }

    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        AppLanguage.refresh(this)
    }

    internal var current: BrowserSession? = null
        private set

    internal val downloads by lazy { Downloads(this) }
    internal val settings by lazy { SettingsRepository(this) }
    private var downloadOnly = false

    internal fun taskRemoved() {
        if (!downloads.running) return exit()
        downloadOnly = true
        downloads.dialog = false
    }

    internal fun downloadFinished() {
        if (downloadOnly) exit()
    }

    internal fun acquire(): BrowserSession {
        downloadOnly = false
        current?.let { return it }
        val next = BrowserSession(this)
        current = next
        if (next.repository.autoConnect) next.tunnel.start()
        return next
    }

    internal fun exit() {
        val owner = current ?: return
        current = null
        downloadOnly = false
        downloads.cancelActive()
        owner.close()
        stopService(Intent(this, SessionService::class.java))
    }
}

internal class BrowserSession(private val application: Application) {
    val repository = (application as AmberApp).settings
    val tunnel = TunnelController(application, repository)

    private var warmupStarted = false

    @androidx.annotation.OptIn(WebViewCompat.ExperimentalAsyncStartUp::class)
    fun warmUpWebView() {
        if (warmupStarted) return
        warmupStarted = true
        val worker = Dispatchers.IO.asExecutor()
        val config = WebViewStartUpConfig.Builder { task ->
            worker.execute {
                try {
                    task.run()
                } catch (error: RuntimeException) {
                    // A missing/updating provider must not prevent showing home.
                    Log.w("AmberBrowser", "WebView warm-up unavailable", error)
                }
            }
        }.build()
        WebViewCompat.startUpWebView(application, config) {}
    }

    fun close() = tunnel.dispose()
}

class MainActivity : ComponentActivity() {
    private val app get() = application as AmberApp
    private lateinit var session: BrowserSession

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        session = app.acquire()
        if (intent.action == SHOW_DOWNLOAD) app.downloads.dialog = true
        setContent {
            val dark = isSystemInDarkTheme()
            SideEffect {
                val bars = WindowCompat.getInsetsController(window, window.decorView)
                bars.isAppearanceLightNavigationBars = !dark
                bars.isAppearanceLightStatusBars = !dark
            }
            AmberTheme {
                BrowserScreen(
                    tunnelController = session.tunnel,
                    settingsRepository = session.repository,
                    onBackground = { moveTaskToBack(true) },
                    onExit = { app.exit(); finishAndRemoveTask() },
                )
                if (app.downloads.dialog) DownloadDialog(app.downloads)
            }
        }
        // Warm the engine once. Tabs own their own WebViews.
        window.decorView.doOnPreDraw { view ->
            view.post {
                if (!isFinishing && !isDestroyed) session.warmUpWebView()
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (intent.action == SHOW_DOWNLOAD) app.downloads.dialog = true
    }

    override fun onStart() {
        super.onStart()
        AppLanguage.refresh(app)
        session.tunnel.attach()
    }

    override fun onStop() {
        session.tunnel.detach()
        super.onStop()
    }
}
