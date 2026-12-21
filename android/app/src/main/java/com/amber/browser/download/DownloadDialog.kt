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
import com.amber.browser.R
import com.amber.browser.appString

internal data class DownloadFile(val name: String) {
    val mime get() = if (isPackageDownload(name, null)) APK_MIME else MimeTypeMap.getSingleton()
        .getMimeTypeFromExtension(name.substringAfterLast('.', "").lowercase()) ?: "application/octet-stream"
}

@Composable
internal fun DownloadDialog(downloads: Downloads) {
    val dismiss = { downloads.dialog = false }
    AlertDialog(onDismissRequest = dismiss, title = { Text(appString(R.string.downloads)) },
        text = {
            if (downloads.status == null) Text(appString(R.string.no_downloads))
            else DownloadCard(downloads)
        },
        confirmButton = { TextButton(onClick = dismiss) { Text(appString(R.string.close)) } })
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
                if (state.cancellable) TextButton(onClick = { downloads.cancel(request.id) }) { Text(appString(R.string.cancel_download)) }
                if (!state.running) {
                    if (state.phase == DownloadPhase.DONE && !request.saveOnly) DownloadAction(downloads, request)
                    IconButton(onClick = downloads::clear) { Icon(Icons.Default.Close, appString(R.string.clear_download)) }
                }
            }
            if (state.phase == DownloadPhase.DONE && request.saveOnly) {
                Text(
                    if (request.chosen == null) appString(R.string.package_download)
                    else appString(R.string.package_chosen),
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
                Text(appString(R.string.background_download, request.link.url.host),
                    color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                if (Build.VERSION.SDK_INT >= 33) {
                    var allowed by remember { mutableStateOf(context.checkSelfPermission(
                        Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) }
                    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { allowed = it }
                    if (!allowed) TextButton(onClick = { permission.launch(Manifest.permission.POST_NOTIFICATIONS) }) {
                        Text(appString(R.string.allow_notifications))
                    }
                }
            }
        }
    }
}
