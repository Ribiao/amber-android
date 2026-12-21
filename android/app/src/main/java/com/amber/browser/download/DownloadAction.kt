package com.amber.browser.download

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Intent
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext

// Only open completed documents. Package archives stay in the file manager.
@Composable
internal fun DownloadAction(downloads: Downloads, request: DownloadRequest) = key(request.id) {
    val context = LocalContext.current
    val file = request.file
    var error by remember { mutableStateOf("") }

    fun open() {
        val uri = request.destination ?: return
        val status = downloads.status
        if (status?.request !== request || status.phase != DownloadPhase.DONE || request.saveOnly) return
        try {
            context.startActivity(Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, file.mime)
                clipData = ClipData.newRawUri(request.displayName, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            })
        } catch (_: ActivityNotFoundException) {
            error = "没有可以打开此文件的应用。可安装对应的阅读器后重试。"
        } catch (_: SecurityException) {
            error = "系统未允许打开此文件。请从手机文件管理器中打开已保存的文件。"
        } catch (_: RuntimeException) {
            error = "无法启动应用。请检查文件是否仍在保存位置。"
        }
    }

    TextButton(onClick = ::open) {
        Text(if (file.mime == "application/pdf") "打开 PDF" else "打开")
    }
    if (error.isNotBlank()) AlertDialog(onDismissRequest = { error = "" },
        title = { Text(file.name) }, text = { Text(error) },
        confirmButton = { TextButton(onClick = { error = "" }) { Text("知道了") } })
}
