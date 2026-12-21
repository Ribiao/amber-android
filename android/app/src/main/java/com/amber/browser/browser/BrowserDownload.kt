package com.amber.browser.browser

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.text.format.Formatter
import android.webkit.WebView
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.amber.browser.AmberApp
import com.amber.browser.R
import com.amber.browser.appString
import com.amber.browser.download.DownloadFile
import com.amber.browser.download.DownloadRequest
import com.amber.browser.download.fileLimit

// A user confirms each download. On Android 10+ the normal path can start
// immediately, even if the user goes Home before a picker could return.
@Composable
internal fun BindBrowserDownload(tabs: BrowserTabs, tab: BrowserTab, view: WebView) {
    var offered by remember(view) { mutableStateOf<WebDownload?>(null) }
    var picking by remember(view) { mutableStateOf<WebDownload?>(null) }
    val app = view.context.applicationContext as AmberApp
    val downloads = app.downloads
    fun tell(message: String) = Toast.makeText(app, message, Toast.LENGTH_SHORT).show()
    fun leaveLink() {
        // Never destroy the WebView from inside its own download callback.
        val source = tab.document
        view.post {
            if (tab.view === view && tab.document === source) tabs.finishAttachment(tab, view.url)
        }
    }
    fun start(link: WebDownload, chosen: Uri?) {
        if (tab.view !== view) return
        if (downloads.running) tell(appString(R.string.downloading_already))
        else downloads.start(DownloadRequest(link, cookiesFor(view), chosen))
        downloads.dialog = true
        leaveLink()
    }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val link = picking
        picking = null
        val uri = result.data?.data
        if (link != null && result.resultCode == Activity.RESULT_OK && uri?.scheme == "content") start(link, uri)
        else leaveLink()
    }
    fun saveAs(web: WebDownload) {
        picking = web
        try {
            picker.launch(Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                .setType(DownloadFile(web.name).mime).putExtra(Intent.EXTRA_TITLE, web.name))
        } catch (_: RuntimeException) {
            picking = null
            tell(appString(R.string.save_dialog_error))
            leaveLink()
        }
    }
    DisposableEffect(tab, view) {
        view.setDownloadListener { url, agent, disposition, mime, length ->
            if (tab.view !== view || picking != null || offered != null) return@setDownloadListener
            tab.finishLoading()
            if (downloads.running) {
                downloads.dialog = true
                tell(appString(R.string.wait_download))
                leaveLink()
                return@setDownloadListener
            }
            val web = WebDownload.parse(url.orEmpty(), tab.downloadSource(view.url), disposition, mime, length, agent)
            when {
                web == null -> { tell(appString(R.string.downloads_http_only)); leaveLink() }
                web.length > fileLimit -> { tell(appString(R.string.file_too_large)); leaveLink() }
                Build.VERSION.SDK_INT >= 29 -> offered = web
                else -> saveAs(web)
            }
        }
        onDispose { if (tab.view === view) view.setDownloadListener(null) }
    }
    offered?.let { link ->
        AlertDialog(
            onDismissRequest = { offered = null; leaveLink() },
            title = { Text(appString(R.string.download_file)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(link.name, style = MaterialTheme.typography.titleSmall, maxLines = 3, overflow = TextOverflow.Ellipsis)
                    val size = if (link.length > 0) " · " + Formatter.formatFileSize(app, link.length) else ""
                    Text(link.url.host + size, style = MaterialTheme.typography.bodySmall)
                    Text(appString(R.string.download_hint))
                }
            },
            confirmButton = { Button(onClick = { offered = null; start(link, null) }) { Text(appString(R.string.download)) } },
            dismissButton = {
                Row {
                    TextButton(onClick = { offered = null; leaveLink() }) { Text(appString(R.string.cancel)) }
                    TextButton(onClick = { offered = null; saveAs(link) }) { Text(appString(R.string.save_as)) }
                }
            },
        )
    }
}
