package com.amber.browser.browser

import android.webkit.WebViewClient
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.amber.browser.tunnel.TunnelStatus
import kotlinx.coroutines.delay

internal fun pageFailure(code: Int, detail: String): String = when (code) {
    WebViewClient.ERROR_HOST_LOOKUP -> "无法解析站点地址，请检查域名或网络连接"
    WebViewClient.ERROR_CONNECT -> "无法连接到服务器，请检查服务是否运行、端口是否正确"
    WebViewClient.ERROR_TIMEOUT -> "连接超时，服务器长时间没有响应"
    WebViewClient.ERROR_FAILED_SSL_HANDSHAKE -> "无法建立安全连接，请检查证书和 HTTPS 配置"
    WebViewClient.ERROR_IO -> "传输中断，请检查网络后重试"
    else -> detail.ifBlank { "网页加载失败" }
}

internal fun waitMessage(online: Boolean, first: Boolean, seconds: Long): String = when {
    !online -> "当前无网络连接"
    !first -> "正在加载网页"
    seconds >= 8 -> "页面响应较慢"
    seconds >= 2 -> "正在等待页面响应"
    else -> "正在打开网页"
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
                Text("已等待 ${seconds} 秒", Modifier.padding(top = 4.dp),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (seconds >= 3 || !online) {
                    val hint = when {
                        !online -> "请检查 Wi-Fi 或移动数据连接"
                        tunnel == TunnelStatus.CONNECTING -> "$engine 正在连接"
                        tunnel == TunnelStatus.ERROR -> "$engine 连接失败"
                        tunnel == TunnelStatus.STOPPED -> "访问内网站点时，请先确认 $engine 已连接"
                        seconds >= 8 -> "仍在等待，可继续等待或重新加载"
                        else -> null
                    }
                    if (hint != null) Text(hint, Modifier.padding(top = 16.dp),
                        style = MaterialTheme.typography.bodySmall, textAlign = TextAlign.Center)
                    Row(Modifier.padding(top = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        TextButton(onClick = leave) { Text(tab.leaveLabel) }
                        if (!tab.pendingAddress) FilledTonalButton(onClick = retry) { Text("重新加载") }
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
                        Text("$title · ${seconds} 秒", style = MaterialTheme.typography.labelMedium)
                        Icon(Icons.Default.Close, "收起加载提示", Modifier.size(14.dp))
                    }
                }
            }
        }
    }
}
