package com.amber.browser.download

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.webkit.MimeTypeMap
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

internal data class DownloadFile(val name: String) {
    val mime get() = if (isPackageDownload(name, null)) APK_MIME else MimeTypeMap.getSingleton()
        .getMimeTypeFromExtension(name.substringAfterLast('.', "").lowercase()) ?: "application/octet-stream"
}

@Composable
internal fun DownloadDialog(downloads: Downloads) {
    val dismiss = { downloads.dialog = false }
    AlertDialog(onDismissRequest = dismiss, title = { Text("文件下载") },
        text = {
            if (downloads.status == null) Text("当前没有下载任务")
            else DownloadCard(downloads)
        },
        confirmButton = { TextButton(onClick = dismiss) { Text("关闭") } })
}

@Composable
private fun DownloadCard(downloads: Downloads) {
    val state = downloads.status ?: return
    val context = LocalContext.current
    val request = state.request
    val colors = MaterialTheme.colorScheme
    Surface(Modifier.fillMaxWidth().padding(vertical = 4.dp), shape = RoundedCornerShape(14.dp),
        color = colors.surfaceContainerHigh) {
        Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(state.title, color = if (state.phase == DownloadPhase.FAILED) colors.error else colors.primary,
                        style = MaterialTheme.typography.labelLarge)
                    Text(request.displayName, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                if (state.cancellable) TextButton(onClick = { downloads.cancel(request.id) }) { Text("取消下载") }
                if (!state.running) {
                    if (state.phase == DownloadPhase.DONE && !request.saveOnly) DownloadAction(downloads, request)
                    IconButton(onClick = downloads::clear) { Icon(Icons.Default.Close, "清除下载记录") }
                }
            }
            if (state.phase == DownloadPhase.DONE && request.saveOnly) {
                Text(
                    if (request.chosen == null) "请在系统文件管理器的「下载」中打开安装包。"
                    else "请用系统文件管理器在所选位置打开安装包。",
                    color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodySmall,
                )
            }
            if (state.running) {
                val bar = Modifier.fillMaxWidth().padding(vertical = 6.dp)
                val sample = state.sample
                if (sample == null || sample.total < 0) LinearProgressIndicator(bar)
                else LinearProgressIndicator(progress = { sample.fraction }, modifier = bar)
            }
            val details = state.details(context)
            if (details.isNotBlank()) Text(details, maxLines = 2, overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.bodySmall)
            if (state.running) {
                Text(request.link.url.host + " · 离开页面继续下载",
                    color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                if (Build.VERSION.SDK_INT >= 33) {
                    var allowed by remember { mutableStateOf(context.checkSelfPermission(
                        Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) }
                    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { allowed = it }
                    if (!allowed) TextButton(onClick = { permission.launch(Manifest.permission.POST_NOTIFICATIONS) }) {
                        Text("允许通知以查看后台进度")
                    }
                }
            }
        }
    }
}
