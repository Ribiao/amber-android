package com.amber.browser.browser

import android.webkit.WebViewClient
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.amber.browser.R
import com.amber.browser.appString
import com.amber.browser.tunnel.TunnelStatus
import kotlinx.coroutines.delay

internal fun pageFailure(code: Int, detail: String): String = when (code) {
    WebViewClient.ERROR_HOST_LOOKUP -> appString(R.string.page_dns)
    WebViewClient.ERROR_CONNECT -> appString(R.string.page_connect)
    WebViewClient.ERROR_TIMEOUT -> appString(R.string.page_timeout)
    WebViewClient.ERROR_FAILED_SSL_HANDSHAKE -> appString(R.string.page_tls)
    WebViewClient.ERROR_IO -> appString(R.string.page_io)
    else -> detail.ifBlank { appString(R.string.page_failed) }
}

internal fun waitMessage(online: Boolean, first: Boolean, seconds: Long): String = when {
    !online -> appString(R.string.no_network)
    !first -> appString(R.string.loading_page)
    seconds >= 8 -> appString(R.string.slow_page)
    seconds >= 2 -> appString(R.string.waiting_page)
    else -> appString(R.string.opening_page)
}

@Composable
internal fun PageLoadStatus(
    tab: BrowserTab,
    online: Boolean,
    tunnel: TunnelStatus?,
    engine: String,
    retry: () -> Unit,
    leave: () -> Unit,
) {
    val start = tab.loadingSince ?: return
    val first = tab.firstFramePending
    // The clock belongs to the navigation. Returning to a tab must not restart it.
    var seconds by remember(start) { mutableLongStateOf(0L) }
    LaunchedEffect(start, tab.resumed) {
        while (tab.resumed) {
            val elapsed = (System.nanoTime() - start) / 1_000_000L
            seconds = elapsed / 1000
            delay(1000 - elapsed % 1000)
        }
    }
    val title = waitMessage(online, first, seconds)
    val host = tab.addressLabel
    if (first) {
        Surface(Modifier.fillMaxSize()) {
            Column(
                Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                if (online) CircularProgressIndicator(Modifier.size(32.dp), strokeWidth = 3.dp)
                Text(title, Modifier.padding(top = 18.dp), style = MaterialTheme.typography.titleMedium)
                Text(host, Modifier.padding(top = 6.dp), maxLines = 2, overflow = TextOverflow.Ellipsis,
                    color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
                Text(appString(R.string.wait_seconds, seconds), Modifier.padding(top = 4.dp),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (seconds >= 3 || !online) {
                    val hint = when {
                        !online -> appString(R.string.check_network)
                        tunnel == TunnelStatus.CONNECTING -> appString(R.string.engine_connecting, engine)
                        tunnel == TunnelStatus.ERROR -> appString(R.string.engine_failed, engine)
                        tunnel == TunnelStatus.STOPPED -> appString(R.string.engine_hint, engine)
                        seconds >= 8 -> appString(R.string.still_waiting)
                        else -> null
                    }
                    if (hint != null) Text(hint, Modifier.padding(top = 16.dp),
                        style = MaterialTheme.typography.bodySmall, textAlign = TextAlign.Center)
                    Row(Modifier.padding(top = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        TextButton(onClick = leave) { Text(tab.leaveLabel) }
                        if (!tab.pendingAddress) FilledTonalButton(onClick = retry) { Text(appString(R.string.reload)) }
                    }
                }
            }
        }
    } else {
        // Keep an already visible document interactive while subresources load.
        LinearProgressIndicator(progress = { tab.progress / 100f }, modifier = Modifier.fillMaxWidth().height(2.dp))
        var dismissed by remember(start) { mutableStateOf(false) }
        if (!dismissed && (seconds >= 3 || !online)) {
            Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.Center) {
                Surface(onClick = { dismissed = true }, shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainerHigh) {
                    Row(Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (online) CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp)
                        Text(appString(R.string.loading_seconds, title, seconds), style = MaterialTheme.typography.labelMedium)
                        Icon(Icons.Default.Close, appString(R.string.hide_loading), Modifier.size(14.dp))
                    }
                }
            }
        }
    }
}
