package com.amber.browser.download

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Intent
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import com.amber.browser.R
import com.amber.browser.appString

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
            error = appString(R.string.no_reader)
        } catch (_: SecurityException) {
            error = appString(R.string.open_denied)
        } catch (_: RuntimeException) {
            error = appString(R.string.open_failed)
        }
    }

    TextButton(onClick = ::open) {
        Text(if (file.mime == "application/pdf") appString(R.string.open_pdf) else appString(R.string.open))
    }
    if (error.isNotBlank()) AlertDialog(onDismissRequest = { error = "" },
        title = { Text(file.name) }, text = { Text(error) },
        confirmButton = { TextButton(onClick = { error = "" }) { Text(appString(R.string.got_it)) } })
}
