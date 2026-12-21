package com.amber.browser.browser

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.amber.browser.AppLanguage
import com.amber.browser.R
import com.amber.browser.appString
import java.text.DateFormat
import java.util.Date

internal val accessGold = Color(0xFFFFBD63)
internal val accessInk = Color(0xFF30200A)

@Composable
internal fun AccessButton(label: String, enabled: Boolean, danger: Boolean = false, action: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Button(onClick = action, enabled = enabled, modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
        shape = RoundedCornerShape(16.dp), colors = ButtonDefaults.buttonColors(
            containerColor = if (danger) colors.error else accessGold,
            contentColor = if (danger) colors.onError else accessInk)) {
        Text(label, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun AccessCard(content: @Composable ColumnScope.() -> Unit) {
    Surface(color = MaterialTheme.colorScheme.surfaceContainerLow, shape = RoundedCornerShape(20.dp),
        modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp), content = content)
    }
}

@Composable
private fun SectionTitle(title: String) {
    Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold,
        modifier = Modifier.padding(top = 6.dp))
}

@Composable
internal fun AccessNote(text: String) {
    Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
internal fun ServerTitle(origin: String) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Box(Modifier.size(36.dp).background(MaterialTheme.colorScheme.primaryContainer, RoundedCornerShape(12.dp)),
            contentAlignment = Alignment.Center) {
            Icon(Icons.Default.Lock, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onPrimaryContainer)
        }
        Text(origin.removePrefix("https://"), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
internal fun AccessHome(origins: List<String>, enabled: Boolean, scan: () -> Unit, album: () -> Unit,
                       test: () -> Unit, enter: (String) -> Unit, manage: (String) -> Unit) {
    val colors = MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        listOf(R.drawable.ic_scan to appString(R.string.scan), R.drawable.ic_album to appString(R.string.scan_image)).forEachIndexed { i, item ->
            Surface(modifier = Modifier.weight(1f), onClick = if (i == 0) scan else album, enabled = enabled,
                shape = RoundedCornerShape(20.dp), color = if (i == 0) accessGold else colors.surfaceContainerLow,
                contentColor = if (i == 0) accessInk else colors.onSurface) {
                Column(Modifier.padding(vertical = 20.dp), horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Icon(painterResource(item.first), null, Modifier.size(30.dp))
                    Text(item.second, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
    AccessNote(appString(R.string.scan_hint))
    SectionTitle(appString(R.string.servers, origins.size))
    if (origins.isEmpty()) AccessCard {
        ServerTitle(appString(R.string.first_server))
        AccessNote(appString(R.string.first_hint))
    }
    origins.forEach { origin ->
        AccessCard {
            ServerTitle(origin)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilledTonalButton(onClick = { enter(origin) }, enabled = enabled,
                    modifier = Modifier.weight(1f).heightIn(min = 46.dp), shape = RoundedCornerShape(13.dp),
                    contentPadding = PaddingValues(horizontal = 8.dp),
                    colors = ButtonDefaults.filledTonalButtonColors(containerColor = colors.primaryContainer,
                        contentColor = colors.onPrimaryContainer)) { Text(appString(R.string.open_workspace)) }
                TextButton(onClick = { manage(origin) }, enabled = enabled, modifier = Modifier.weight(1f).heightIn(min = 46.dp),
                    contentPadding = PaddingValues(horizontal = 4.dp)) { Text(appString(R.string.manage_share)) }
            }
        }
    }
    TextButton(onClick = test, enabled = enabled, modifier = Modifier.fillMaxWidth()) { Text(appString(R.string.test_connection)) }
}

@Composable
internal fun AccessSummary(title: String, origin: String, description: String, digits: String? = null,
                          detail: String = "", danger: Boolean = false, success: Boolean = false) {
    val colors = MaterialTheme.colorScheme
    Column(Modifier.fillMaxWidth().padding(top = 12.dp), horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Box(Modifier.size(64.dp).background(if (danger) colors.errorContainer else colors.primaryContainer, CircleShape),
            contentAlignment = Alignment.Center) {
            Icon(when { success -> Icons.Default.Check; danger -> Icons.Default.Warning; else -> Icons.Default.Lock },
                null, Modifier.size(30.dp), tint = if (danger) colors.onErrorContainer else colors.onPrimaryContainer)
        }
        Text(title, textAlign = TextAlign.Center, style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.SemiBold)
        Text(origin.removePrefix("https://"), textAlign = TextAlign.Center, style = MaterialTheme.typography.titleMedium)
        if (detail.isNotBlank()) AccessNote(detail)
    }
    if (digits != null) AccessCard {
        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
            AccessNote(appString(R.string.verification_code))
            Text(digits.chunked(3).joinToString(" "), fontFamily = FontFamily.Monospace, letterSpacing = 2.sp,
                fontWeight = FontWeight.SemiBold, fontSize = 36.sp, lineHeight = 46.sp, maxLines = 1)
            AccessNote(appString(R.string.verify_hint))
        }
    }
    Text(description, color = if (danger) colors.error else colors.onSurfaceVariant,
        style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(vertical = 4.dp))
}

@Composable
internal fun ShareCode(origin: String, image: ImageBitmap, time: String) {
    ServerTitle(origin)
    AccessCard {
        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(appString(R.string.scan_new_phone), style = MaterialTheme.typography.titleLarge)
            Image(image, appString(R.string.single_use_code), Modifier.widthIn(max = 288.dp).fillMaxWidth().aspectRatio(1f))
            Text(appString(R.string.code_time, time), color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.SemiBold)
        }
    }
    AccessNote(appString(R.string.share_hint))
}

@Composable
private fun AccessRow(name: String, info: String, action: String, enabled: Boolean, click: () -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(name, fontWeight = FontWeight.Medium)
            AccessNote(info)
        }
        TextButton(onClick = click, enabled = enabled, contentPadding = PaddingValues(horizontal = 6.dp)) { Text(action) }
    }
}

@Composable
internal fun DeviceList(data: AccessState, enabled: Boolean,
                        remove: (String, String, Boolean, Boolean) -> Unit, kick: (String, String) -> Unit, all: () -> Unit) {
    val names = data.phones
    val browsers = data.browsers
    val current = data.current
    SectionTitle(appString(R.string.phones, names.size))
    AccessCard {
        names.entries.sortedWith(compareBy({ it.key != current }, { it.value }, { it.key })).forEachIndexed { index, (id, name) ->
            if (index > 0) HorizontalDivider()
            val self = id == current
            AccessRow(if (self) appString(R.string.this_phone, name) else name, appString(R.string.device_id, id.take(6)), if (self) appString(R.string.unpair) else appString(R.string.remove), enabled) {
                remove(id, name + " · " + id.take(6), self, names.size == 1)
            }
        }
    }
    SectionTitle(appString(R.string.browsers, browsers.size))
    AccessCard {
        if (browsers.size == 0) AccessNote(appString(R.string.no_browsers))
        val format = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT, AppLanguage.locale)
        browsers.forEachIndexed { index, browser ->
            if (index > 0) HorizontalDivider()
            val status = if (browser.online) appString(R.string.online) else appString(R.string.offline)
            val expires = format.format(Date(browser.expires * 1000))
            AccessRow("${browser.client} · $status", appString(R.string.browser_expiry, browser.phone, expires), appString(R.string.sign_out), enabled) {
                kick(browser.id, browser.client)
            }
        }
        if (browsers.size > 1) TextButton(onClick = all, enabled = enabled) { Text(appString(R.string.sign_out_all)) }
    }
}
