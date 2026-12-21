package com.amber.browser.browser

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.amber.browser.data.ConnectionProfile
import com.amber.browser.data.DEFAULT_NETBIRD
import com.amber.browser.data.SettingsRepository
import com.amber.browser.data.managementOrigin

@Composable
internal fun ConnectionSettings(
    settings: SettingsRepository,
    downloading: Boolean,
    dismiss: () -> Unit,
    exit: () -> Unit,
    save: (ConnectionProfile, Boolean) -> Unit,
) {
    val active = settings.load().connection
    val profiles = remember { settings.savedProfiles() }
    val servers = remember { profiles.mapNotNull { (it.connection as? ConnectionProfile.NetBird)?.server } }
    var netbird by remember { mutableStateOf(active is ConnectionProfile.NetBird) }
    var server by remember { mutableStateOf(servers.firstOrNull() ?: DEFAULT_NETBIRD) }
    val choice = remember(netbird, server) {
        if (netbird) managementOrigin(server)?.let { ConnectionProfile.NetBird(it) }
        else ConnectionProfile.Tailscale
    }
    val changing = choice != null && choice != active
    val saved = remember(choice) { profiles.firstOrNull { it.connection == choice } }
    var auto by remember(choice) { mutableStateOf(saved?.auto ?: false) }
    var menu by remember(netbird) { mutableStateOf(false) }
    var confirmingExit by remember { mutableStateOf(false) }
    var privacy by remember { mutableStateOf(false) }
    val scroll = rememberScrollState()
    if (privacy) {
        PrivacyPolicy { privacy = false }
        return
    }
    if (confirmingExit) {
        val cancel = { confirmingExit = false }
        AlertDialog(onDismissRequest = cancel,
            title = { Text("退出 Amber？") },
            text = { Text("退出会断开内网、停止下载并关闭所有标签页。") },
            confirmButton = { TextButton(onClick = exit) { Text("退出") } },
            dismissButton = { TextButton(onClick = cancel) { Text("取消") } })
        return
    }
    AlertDialog(
        onDismissRequest = dismiss,
        title = { Text("浏览器设置") },
        text = {
            Column(Modifier.fillMaxWidth().verticalScroll(scroll),
                verticalArrangement = Arrangement.spacedBy(12.dp)) {
                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                    SegmentedButton(selected = netbird, onClick = { netbird = true },
                        shape = SegmentedButtonDefaults.itemShape(0, 2)) { Text("NetBird") }
                    SegmentedButton(selected = !netbird, onClick = { netbird = false },
                        shape = SegmentedButtonDefaults.itemShape(1, 2)) { Text("Tailscale") }
                }
                if (netbird) {
                    OutlinedTextField(
                        value = server, onValueChange = { server = it.take(512) }, modifier = Modifier.fillMaxWidth(),
                        singleLine = true, isError = choice == null,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                        label = { Text("NetBird 管理服务器") },
                        supportingText = if (choice == null) ({ Text("请输入服务器地址，可附带端口") }) else null,
                        trailingIcon = {
                            Box {
                                IconButton(onClick = { menu = true }) { Icon(Icons.Default.ArrowDropDown, "已保存的网络") }
                                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                                    servers.forEach { url ->
                                        DropdownMenuItem(text = { Text(url) }, onClick = { menu = false; server = url })
                                    }
                                }
                            }
                        },
                    )
                    if (choice?.key?.startsWith("http://") == true) Text("该管理地址使用未加密的 HTTP。")
                } else {
                    Text("首次连接时在浏览器中登录 Tailscale。", style = MaterialTheme.typography.bodyMedium)
                }
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("启动时自动连接", Modifier.weight(1f))
                    Switch(checked = auto, enabled = choice != null, onCheckedChange = { auto = it })
                }
                if (changing) {
                    Text(if (downloading) "下载完成后才能切换网络。"
                        else "切换会断开原连接并关闭当前标签。各网络分别保存登录、常用网址和自动连接偏好。",
                        style = MaterialTheme.typography.bodySmall,
                        color = if (downloading) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
                    if (!separateProfiles()) Text("当前 WebView 会共用网页数据。更新系统 WebView 可隔离不同网络的网页数据。")
                }
                HorizontalDivider()
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    TextButton(onClick = { privacy = true }) { Text("隐私政策") }
                    TextButton(onClick = { confirmingExit = true }) { Text("退出 Amber", color = MaterialTheme.colorScheme.error) }
                }
            }
        },
        confirmButton = {
            Button(enabled = choice != null && !(changing && downloading),
                onClick = { if (choice != null) save(choice, auto) }) {
                Text(if (changing) "保存并切换" else "保存")
            }
        },
        dismissButton = { TextButton(onClick = dismiss) { Text("取消") } },
    )
}
