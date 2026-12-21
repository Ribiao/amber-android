package com.amber.browser.browser

import android.content.ClipData
import android.content.ClipboardManager
import android.os.Build
import android.os.PersistableBundle
import android.widget.Toast
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.amber.browser.R
import com.amber.browser.appString

internal data class AddressQuickInfo(val tabId: Long, val address: String, val title: String)

@Composable
internal fun AddressQuickSheet(
    tab: BrowserTab,
    info: AddressQuickInfo,
    onDismiss: () -> Unit,
    onEdit: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val context = LocalContext.current
    val scheme = info.address.substringBefore("://").lowercase()
    val secure = scheme == "https"
    val origin = if (secure || scheme == "http") "$scheme://${info.address.tabHost()}" else info.address.tabHost()
    val copyable = webAddress(info.address) != null
    fun unchanged() = tab.id == info.tabId && tab.address == info.address
    PageActionSheet(onDismiss) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())
            .padding(start = 16.dp, end = 16.dp, bottom = 16.dp)) {
            Surface(shape = RoundedCornerShape(18.dp), color = colors.surfaceContainerHigh) {
                Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(if (secure) Icons.Default.Lock else Icons.Default.Info,
                        if (secure) "HTTPS" else scheme.uppercase(), Modifier.size(24.dp),
                        tint = if (secure) colors.primary else colors.onSurfaceVariant)
                    Column(Modifier.weight(1f).padding(start = 13.dp)) {
                        Text(origin, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                        if (info.title != info.address.tabHost()) Text(info.title, Modifier.padding(top = 4.dp), style = MaterialTheme.typography.bodySmall,
                            color = colors.onSurfaceVariant, maxLines = 3, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
            if (copyable && info.address.removePrefix(origin).trim('/').isNotEmpty()) {
                Text(appString(R.string.address_display_hint), Modifier.padding(horizontal = 8.dp, vertical = 12.dp),
                    style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
            } else Spacer(Modifier.height(12.dp))
            Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min),
                horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                PagePrimaryAction(appString(R.string.copy_full_link), enabled = copyable, prominent = true,
                    modifier = Modifier.weight(1f), icon = {
                        Icon(painterResource(R.drawable.ic_copy), null, Modifier.size(23.dp))
                    }, onClick = {
                        if (copyable && unchanged()) {
                            // The complete URL may include a private route or a sign-in token.
                            val clip = ClipData.newPlainText(appString(R.string.url), info.address)
                            clip.description.extras = PersistableBundle().apply {
                                // ClipDescription.EXTRA_IS_SENSITIVE is named in the SDK from API 33.
                                putBoolean("android.content.extra.IS_SENSITIVE", true)
                            }
                            context.getSystemService(ClipboardManager::class.java).setPrimaryClip(clip)
                            if (Build.VERSION.SDK_INT < 33) {
                                Toast.makeText(context, appString(R.string.link_copied), Toast.LENGTH_SHORT).show()
                            }
                        }
                        onDismiss()
                    })
                PagePrimaryAction(appString(R.string.edit_url), modifier = Modifier.weight(1f), icon = {
                    Icon(Icons.Default.Edit, null, Modifier.size(23.dp))
                }, onClick = { if (unchanged()) onEdit() else onDismiss() })
            }
        }
    }
}
