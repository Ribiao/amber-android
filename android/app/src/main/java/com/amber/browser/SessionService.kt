package com.amber.browser

import android.app.*
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import com.amber.browser.tunnel.TunnelStatus
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.combine

// Keep the process holding the in-app network binding in the foreground.
// A different Activity instance can rejoin the exact same session.
class SessionService : Service() {
    private val scope = MainScope()
    private var observer: Job? = null
    private val app get() = application as AmberApp
    private val connection get() = app.settings.load().connection

    override fun onBind(intent: Intent): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        showLoginNotification()
        observer?.cancel()
        val owner = app.current
        if (owner == null) stopSelf(startId)
        else observer = scope.launch {
            owner.tunnel.state.map { it.status }.distinctUntilChanged()
                .combine(androidx.compose.runtime.snapshotFlow { AppLanguage.locale }) { state, _ -> state }
                .collect { status ->
                    when (status) {
                        TunnelStatus.CONNECTED -> showConnectedNotification()
                        TunnelStatus.STOPPED, TunnelStatus.ERROR -> stopSelf(startId)
                        else -> showLoginNotification()
                    }
                }
        }
        return START_NOT_STICKY
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        app.taskRemoved()
    }

    override fun onDestroy() {
        scope.cancel()
        hideNotification()
        super.onDestroy()
    }

    private fun showLoginNotification() {
        ServiceCompat.startForeground(
            this,
            NOTIFICATION_ID,
            buildNotification(appString(R.string.session_connecting, connection.label), appString(R.string.starting_tunnel)),
            if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE else 0,
        )
    }

    private fun showConnectedNotification() {
        getSystemService(NotificationManager::class.java).notify(
            NOTIFICATION_ID,
            buildNotification(appString(R.string.session_connected, connection.label), appString(R.string.tunnel_active)),
        )
    }

    private fun buildNotification(title: String, text: String): Notification {
        val manager = getSystemService(NotificationManager::class.java)
        val channel = "${connection.engine}_connection"
        manager.createNotificationChannel(
            NotificationChannel(channel, connection.label, NotificationManager.IMPORTANCE_LOW),
        )
        val launchIntent = packageManager.getLaunchIntentForPackage(packageName)
        val contentIntent = PendingIntent.getActivity(
            this,
            0,
            launchIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        return NotificationCompat.Builder(this, channel)
            .setSmallIcon(R.drawable.amber_status)
            .setColor(getColor(R.color.gem_mid))
            .setContentTitle(title)
            .setContentText(text)
            .setContentIntent(contentIntent)
            .setOngoing(true)
            .build()
    }

    private fun hideNotification() {
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
    }

    companion object {
        private const val NOTIFICATION_ID = 1
    }
}
