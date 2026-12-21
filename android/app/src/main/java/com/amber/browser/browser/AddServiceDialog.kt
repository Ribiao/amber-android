package com.amber.browser.browser

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.amber.browser.R
import com.amber.browser.appString
import com.amber.browser.data.InternalService
import com.amber.browser.data.bookmarkConflict

internal data class BookmarkEditor(
    val previous: InternalService? = null,
    val name: String = previous?.name.orEmpty(),
    val url: String = previous?.url.orEmpty(),
)

@Composable
internal fun AddServiceDialog(
    editor: BookmarkEditor,
    sites: List<InternalService>,
    onEdit: (InternalService) -> Unit,
    onSave: (InternalService) -> Unit,
    onDelete: (InternalService) -> Unit,
    onDismiss: () -> Unit,
) {
    var name by remember(editor) { mutableStateOf(editor.name) }
    var text by remember(editor) { mutableStateOf(editor.url) }
    val url = remember(text) { webAddress(text) }
    val key = remember(url) { url?.let(::siteKey) }
    var removing by remember(editor) { mutableStateOf(false) }
    val existing = editor.previous
    val conflict = remember(sites, key, existing) { key?.let { sites.bookmarkConflict(it, existing) } }
    val saved = conflict?.takeIf { existing == null }
    if (removing && existing != null) {
        AlertDialog(
            onDismissRequest = { removing = false },
            title = { Text(appString(R.string.remove_favorite_title)) },
            text = { Text(existing.name) },
            confirmButton = {
                TextButton(onClick = { onDelete(existing) }) { Text(appString(R.string.remove), color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { removing = false }) { Text(appString(R.string.cancel)) } },
        )
        return
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (existing == null) appString(R.string.add_favorite) else appString(R.string.edit_favorite)) },
        text = {
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(
                    value = text, onValueChange = { text = it }, singleLine = true,
                    label = { Text(appString(R.string.url)) }, modifier = Modifier.fillMaxWidth(),
                    placeholder = { Text("nas.local:8080") },
                    isError = text.isNotBlank() && url == null || existing != null && conflict != null,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                    supportingText = {
                        // CJK fallback glyphs are taller than the Latin URL preview.
                        // Reserve one line so the centered dialog stays still as they swap.
                        val hintHeight = with(LocalDensity.current) { 20.sp.toDp() }
                        Text(when {
                            text.isNotBlank() && url == null -> appString(R.string.invalid_url)
                            conflict != null -> appString(R.string.saved_as, conflict.name)
                            url != null -> url.substringBefore('?').substringBefore('#')
                            else -> appString(R.string.address_hint)
                        }, modifier = Modifier.heightIn(min = hintHeight), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    },
                )
                // A partial URL can match an existing host while the user is
                // still typing a port. Keep the layout and their draft stable.
                OutlinedTextField(
                    value = saved?.name ?: name, onValueChange = { name = it.take(160) }, singleLine = true,
                    enabled = saved == null, label = { Text(appString(R.string.name)) }, modifier = Modifier.fillMaxWidth(),
                    placeholder = { Text(url?.tabHost() ?: appString(R.string.optional)) },
                )
                if (existing != null) TextButton(onClick = { removing = true }) {
                    Text(appString(R.string.remove_favorite), color = MaterialTheme.colorScheme.error)
                }
            }
        },
        confirmButton = {
            if (saved != null) {
                Button(onClick = { onEdit(saved) }) { Text(appString(R.string.edit_existing)) }
            } else {
                Button(enabled = url != null && conflict == null, onClick = {
                    if (url != null) onSave(InternalService(name.trim().ifBlank { url.tabHost() }, url))
                }) { Text(appString(R.string.save)) }
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(appString(R.string.cancel)) } },
    )
}
