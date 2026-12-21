package com.amber.browser.download

import android.app.*
import android.content.*
import android.content.pm.ServiceInfo
import android.net.Uri
import android.os.*
import android.provider.OpenableColumns
import android.text.format.Formatter
import androidx.compose.runtime.*
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.amber.browser.AmberApp
import com.amber.browser.MainActivity
import com.amber.browser.R
import com.amber.browser.appString
import com.amber.browser.browser.WebDownload
import com.amber.browser.browser.WebTransfer
import com.amber.browser.browser.routes
import java.util.UUID
import kotlinx.coroutines.*

internal const val APK_MIME = "application/vnd.android.package-archive"

internal fun isPackageDownload(name: String, mime: String?): Boolean =
    name.trimEnd().endsWith(".apk", ignoreCase = true) ||
        mime?.substringBefore(';')?.trim().equals(APK_MIME, ignoreCase = true)

internal class DownloadRequest(
    val link: WebDownload, val cookies: android.webkit.CookieManager, val chosen: Uri?,
) {
    val id: String = UUID.randomUUID().toString()
    val file = DownloadFile(link.name)
    @Volatile var destination: Uri? = null
    @Volatile var displayName = file.name
    // Never downgrade a package when a provider renames the file or reports a generic type.
    @Volatile var saveOnly = isPackageDownload(link.name, link.mime)
        private set

    fun checkPackage(name: String, mime: String?) {
        if (isPackageDownload(name, mime)) saveOnly = true
    }
}

internal enum class DownloadPhase { STARTING, RECEIVING, SAVING, DONE, CANCELLED, FAILED }

internal data class DownloadStatus(
    val request: DownloadRequest,
    val phase: DownloadPhase = DownloadPhase.STARTING,
    val sample: DownloadMeter.Sample? = null,
    val error: String = "",
) {
    val running get() = cancellable || phase == DownloadPhase.SAVING
    val cancellable get() = phase == DownloadPhase.STARTING || phase == DownloadPhase.RECEIVING
    val title get() = when (phase) {
        DownloadPhase.STARTING -> appString(R.string.preparing)
        DownloadPhase.RECEIVING -> if (sample?.total == -1L) appString(R.string.receiving) else appString(R.string.progress, sample?.percent ?: 0)
        DownloadPhase.SAVING -> appString(R.string.saving)
        DownloadPhase.DONE -> appString(R.string.complete)
        DownloadPhase.CANCELLED -> appString(R.string.cancelled)
        DownloadPhase.FAILED -> appString(R.string.failed)
    }
    fun details(context: Context): String {
        val progress = sample ?: return error
        fun size(n: Long) = Formatter.formatFileSize(context, n)
        val rate = progress.rate?.let { " · ${size(it)}/s" }.orEmpty()
        if (progress.total < 0) return size(progress.bytes) + rate
        return "${size(progress.bytes)} / ${size(progress.total)}$rate"
    }
}

// Main-thread state shared by the browser, notifications and the service.
// Keep only the operation descriptor, never an Activity or WebView.
internal class Downloads(private val app: AmberApp) {
    var status by mutableStateOf<DownloadStatus?>(null)
        private set
    val running get() = status?.running == true
    var dialog by mutableStateOf(false)
    private var abort: (() -> Unit)? = null

    fun start(request: DownloadRequest) {
        if (running) return
        status = DownloadStatus(request)
        val intent = Intent(app, DownloadService::class.java).apply {
            action = request.id
            if (request.chosen != null) {
                data = request.chosen
                addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION or Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
        }
        try {
            ContextCompat.startForegroundService(app, intent)
        } catch (_: RuntimeException) {
            finish(request, DownloadPhase.FAILED, appString(R.string.download_service))
        }
    }

    fun bind(request: DownloadRequest, cancel: () -> Unit) {
        check(status?.request === request && abort == null)
        abort = cancel
    }

    fun cancel(id: String) {
        val active = status ?: return
        if (active.request.id != id || !active.cancellable) return
        abort?.invoke() ?: finish(active.request, DownloadPhase.CANCELLED)
    }

    fun cancelActive() { status?.let { cancel(it.request.id) } }

    fun update(next: DownloadStatus) {
        if (running && next.request === status?.request) status = next
    }

    fun finish(request: DownloadRequest, phase: DownloadPhase, error: String = "") {
        if (!running || status?.request !== request) return
        abort = null
        status = DownloadStatus(request, phase, error = error)
        app.downloadFinished()
    }

    fun clear() {
        if (running) return
        status = null
        dialog = false
        app.getSystemService(NotificationManager::class.java).cancel(RESULT_ID)
    }
}

private const val ACTIVE_ID = 30
private const val RESULT_ID = 31
private const val CHANNEL = "amber_downloads"
internal const val SHOW_DOWNLOAD = "com.ribiao.amber.DOWNLOAD"

class CancelDownload : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val id = intent.action ?: return
        (context.applicationContext as AmberApp).downloads.cancel(id)
    }
}

class DownloadService : Service() {
    private val app get() = application as AmberApp
    private val downloads get() = app.downloads
    private val scope = MainScope()
    private val notifications get() = getSystemService(NotificationManager::class.java)
    private var active: DownloadRequest? = null

    override fun onBind(intent: Intent?) = null

    override fun onCreate() {
        super.onCreate()
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            androidx.compose.runtime.snapshotFlow { appString(R.string.downloads) }.collect { name ->
                notifications.createNotificationChannel(NotificationChannel(CHANNEL, name, NotificationManager.IMPORTANCE_LOW))
                if (active != null) downloads.status?.let { publish(ACTIVE_ID, it) }
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val status = downloads.status
        if (active != null) return START_NOT_STICKY
        if (status == null || !status.running || status.request.id != intent?.action) {
            stopSelf(startId)
            return START_NOT_STICKY
        }
        val request = status.request
        try {
            ServiceCompat.startForeground(this, ACTIVE_ID, notification(status),
                if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC else 0)
        } catch (_: RuntimeException) {
            downloads.finish(request, DownloadPhase.FAILED, appString(R.string.background_denied))
            stopSelf(startId)
            return START_NOT_STICKY
        }
        active = request
        notifications.cancel(RESULT_ID)
        val web = WebTransfer()
        val job = scope.launch(start = CoroutineStart.UNDISPATCHED) {
            var result = DownloadPhase.CANCELLED
            var error = ""
            try {
                val port = app.current?.tunnel?.state?.value?.proxyPort ?: 0
                withContext(Dispatchers.IO) { receive(request, web, port) }
                result = DownloadPhase.DONE
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (isActive) {
                    result = DownloadPhase.FAILED
                    error = if (e !is IllegalStateException)
                        appString(R.string.web_download_error) else e.message ?: appString(R.string.download_error)
                }
            } finally {
                active = null
                downloads.finish(request, result, error)
                ServiceCompat.stopForeground(this@DownloadService, ServiceCompat.STOP_FOREGROUND_REMOVE)
                if (result != DownloadPhase.CANCELLED) publish(RESULT_ID, DownloadStatus(request, result, error = error))
                stopSelf(startId)
            }
        }
        if (job.isActive) downloads.bind(request) {
            job.cancel()
            scope.launch(Dispatchers.IO) { web.cancel() }
        }
        return START_NOT_STICKY
    }

    private suspend fun receive(r: DownloadRequest, web: WebTransfer, port: Int) {
        val lock = getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Amber:FileDownload")
        lock.acquire(20 * 60_000L)
        try {
            currentCoroutineContext().ensureActive()
            val link = r.link
            val repository = checkNotNull(app.current).repository
            val proxy = repository.routes().downloadProxy(link.url.host, port)
            val cookie = if (link.sameOrigin) r.cookies.getCookie(link.url.toString()) else null
            web.receive(link, proxy, cookie) { length, input, type ->
                r.checkPackage(r.file.name, type)
                save(r, length, input)
            }
        } finally {
            if (lock.isHeld) lock.release()
        }
    }

    private suspend fun save(r: DownloadRequest, size: Long, input: java.io.InputStream) {
        val meter = DownloadMeter(size, SystemClock.elapsedRealtime())
        val saved = saveBrowserFile(r.file, r.chosen, write = { output ->
            coroutineScope {
                val sampler = launch(Dispatchers.Main.immediate) {
                    while (isActive) {
                        update(DownloadStatus(r, DownloadPhase.RECEIVING, meter.sample(SystemClock.elapsedRealtime())))
                        delay(1000)
                    }
                }
                try {
                    val data = ByteArray(128 * 1024)
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val count = input.read(data)
                        if (count < 0) break
                        if (count == 0) continue
                        meter.record(count)
                        output.write(data, 0, count)
                    }
                    meter.finish()
                } finally { sampler.cancel() }
            }
        }, finish = {
            withContext(Dispatchers.Main) { update(DownloadStatus(r, DownloadPhase.SAVING)) }
        })
        r.destination = saved
        // The provider may have added a suffix to avoid a collision.
        runCatching {
            contentResolver.query(saved, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
                if (it.moveToFirst()) it.getString(0)?.takeIf(String::isNotBlank)?.let { name -> r.displayName = name }
            }
        }
        r.checkPackage(r.displayName, runCatching { contentResolver.getType(saved) }.getOrNull())
    }

    private fun update(status: DownloadStatus) {
        downloads.update(status)
        publish(ACTIVE_ID, status)
    }

    private fun publish(id: Int, state: DownloadStatus) {
        if (notifications.areNotificationsEnabled()) {
            runCatching { notifications.notify(id, notification(state)) }
        }
    }

    private fun notification(state: DownloadStatus): Notification {
        val r = state.request
        val launch = Intent(this, MainActivity::class.java).setAction(SHOW_DOWNLOAD)
            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
        val flags = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        val builder = NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.amber_status)
            .setContentTitle("${state.title} · ${r.displayName}")
            .setContentText(state.details(this).ifEmpty { r.link.url.host })
            .setContentIntent(PendingIntent.getActivity(this, 30, launch, flags))
            .setOnlyAlertOnce(true).setOngoing(state.running).setAutoCancel(!state.running)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
        if (state.running) builder.setProgress(100, state.sample?.percent?.toInt() ?: 0, state.sample == null || state.sample.total < 0)
        if (state.cancellable) {
            val stop = Intent(this, CancelDownload::class.java).setAction(r.id)
            builder.addAction(0, appString(R.string.cancel_download), PendingIntent.getBroadcast(this, 30, stop, flags))
        }
        return builder.build()
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        active?.let { downloads.cancel(it.id) }
        stopSelf(startId)
    }

    override fun onDestroy() {
        active?.let { downloads.cancel(it.id) }
        scope.cancel()
        super.onDestroy()
    }
}
