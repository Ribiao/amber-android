package com.amber.browser.tunnel

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

@Composable
fun AccessNodesDialog(
    state: TunnelUiState,
    networkAvailable: Boolean,
    onRefresh: () -> Unit,
    onDisconnect: () -> Unit,
    onNodeClick: (AccessNode) -> Unit,
    onDismiss: () -> Unit,
) {
    val nodes = state.onlineAccessNodes
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("连接详情") },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth().heightIn(max = 480.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (!networkAvailable) {
                    Text("网络已中断，等待恢复", style = MaterialTheme.typography.bodySmall)
                }
                if (networkAvailable) Text("在线节点（${nodes.size}）", style = MaterialTheme.typography.titleMedium)
                if (networkAvailable && state.accessNodesLoading) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        CircularProgressIndicator()
                        Text("正在同步在线节点")
                    }
                }
                if (networkAvailable && state.accessNodesError.isNotBlank()) {
                    Text(
                        text = state.accessNodesError,
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
                if (networkAvailable && !state.accessNodesLoading && state.accessNodesError.isBlank() && nodes.isEmpty()) {
                    Text("当前没有在线节点")
                }
                if (networkAvailable) nodes.forEach { node ->
                    Surface(
                        modifier = Modifier.fillMaxWidth().clickable { onNodeClick(node) },
                        shape = MaterialTheme.shapes.medium,
                        tonalElevation = 2.dp,
                    ) {
                        Column(
                            modifier = Modifier.padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = node.name.ifBlank { node.ip },
                                    style = MaterialTheme.typography.titleSmall,
                                    modifier = Modifier.weight(1f),
                                )
                                Text(
                                    text = node.pathLabel,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.primary,
                                )
                            }
                            Text(node.ip, style = MaterialTheme.typography.bodyMedium)
                            if (node.ipv6.isNotBlank()) {
                                Text(node.ipv6, style = MaterialTheme.typography.bodySmall)
                            }
                            if (node.routes.isNotEmpty()) {
                                Text(
                                    text = "路由  ${node.routes.joinToString()}",
                                    style = MaterialTheme.typography.bodySmall,
                                )
                            }
                            Text(
                                text = "点按添加常用网址，可填写端口",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.primary,
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onRefresh, enabled = networkAvailable && !state.accessNodesLoading) {
                Text("刷新")
            }
        },
        dismissButton = {
            Row {
                TextButton(onClick = onDisconnect) { Text("断开连接") }
                TextButton(onClick = onDismiss) { Text("关闭") }
            }
        },
    )
}
