package com.amber.browser.browser

import android.content.ClipData
import android.content.ClipboardManager
import android.webkit.WebView
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import com.amber.browser.R
import com.amber.browser.appString
import com.amber.browser.data.InternalService

// Only handle link hits. Leave text selection, scrolling and long presses
// inside a terminal to the document and the WebView.
@Composable
internal fun LinkActions(view: WebView, open: (InternalService) -> Unit) {
    var link by remember(view) { mutableStateOf<String?>(null) }
    DisposableEffect(view) {
        view.setOnLongClickListener {
            val hit = view.hitTestResult
            if (hit.type != WebView.HitTestResult.SRC_ANCHOR_TYPE &&
                hit.type != WebView.HitTestResult.SRC_IMAGE_ANCHOR_TYPE) return@setOnLongClickListener false
            val target = webAddress(hit.extra.orEmpty()) ?: return@setOnLongClickListener false
            link = target
            true
        }
        onDispose { view.setOnLongClickListener(null) }
    }
    link?.let { target ->
        AlertDialog(onDismissRequest = { link = null },
            title = { Text(target.tabHost(), maxLines = 2, overflow = TextOverflow.Ellipsis) },
            text = {
                Column(Modifier.fillMaxWidth()) {
                    TextButton(onClick = {
                        link = null
                        open(InternalService(target.tabHost(), target))
                    }) { Text(appString(R.string.open_new_tab)) }
                    TextButton(onClick = {
                        view.context.getSystemService(ClipboardManager::class.java)
                            .setPrimaryClip(ClipData.newPlainText(appString(R.string.url), target))
                        link = null
                    }) { Text(appString(R.string.copy_link)) }
                }
            },
            confirmButton = { TextButton(onClick = { link = null }) { Text(appString(R.string.cancel)) } })
    }
}
