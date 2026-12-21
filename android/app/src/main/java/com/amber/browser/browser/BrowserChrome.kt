package com.amber.browser.browser

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.*
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.amber.browser.R
import com.amber.browser.tunnel.TunnelStatus

@Composable
internal fun AddressField(tab: BrowserTab, submit: () -> Unit, compact: Boolean = false) {
    val home = tab.isHome
    val focus = remember { FocusRequester() }
    var focused by remember { mutableStateOf(false) }
    var input by remember(tab) {
        val selection = if (home) TextRange(tab.draft.length) else TextRange(0, tab.draft.length)
        mutableStateOf(TextFieldValue(tab.draft, selection))
    }
    val value = if (input.text == tab.draft) input else TextFieldValue(tab.draft, TextRange(tab.draft.length))
    LaunchedEffect(tab, tab.focusOnOpen) {
        if (!home || tab.focusOnOpen) {
            tab.focusOnOpen = false
            focus.requestFocus()
        }
    }
    val colors = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(if (home) 18.dp else 14.dp)
    val field = Modifier.fillMaxWidth().heightIn(min = if (home && !compact) 56.dp else 48.dp)
        .clip(shape).background(colors.surfaceContainerLow)
        .border(1.dp, if (focused) colors.primary else colors.outlineVariant, shape)
    Row(field, verticalAlignment = Alignment.CenterVertically) {
        if (home) Icon(Icons.Default.Search, null, Modifier.padding(horizontal = 14.dp).size(22.dp),
            tint = colors.onSurfaceVariant)
        else IconButton(onClick = { tab.editingAddress = false; tab.draft = "" }) {
            Icon(Icons.AutoMirrored.Filled.ArrowBack, "取消编辑")
        }
        BasicTextField(
            value = value, onValueChange = { input = it; tab.draft = it.text },
            modifier = Modifier.weight(1f).focusRequester(focus)
                .onFocusChanged { focused = it.isFocused }.semantics { contentDescription = "地址栏" },
            singleLine = true,
            textStyle = MaterialTheme.typography.bodyLarge.copy(color = colors.onSurface),
            cursorBrush = SolidColor(colors.primary),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go, autoCorrectEnabled = false),
            keyboardActions = KeyboardActions(onGo = { submit() }),
            decorationBox = { content ->
                Box(Modifier.heightIn(min = 48.dp), contentAlignment = Alignment.CenterStart) {
                    if (value.text.isEmpty()) Text(if (home) "输入网址或查找常用网址" else "输入网址",
                        color = colors.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    content()
                }
            },
        )
        if (value.text.isNotEmpty()) {
            IconButton(onClick = {
                input = TextFieldValue("")
                tab.draft = ""
                focus.requestFocus()
            }, modifier = Modifier.size(42.dp)) {
                Icon(Icons.Default.Close, "清空地址", Modifier.size(18.dp), tint = colors.onSurfaceVariant)
            }
            IconButton(onClick = submit, modifier = Modifier.padding(end = 4.dp)) {
                Box(Modifier.size(36.dp).background(colors.primary, CircleShape), contentAlignment = Alignment.Center) {
                    Icon(Icons.AutoMirrored.Filled.ArrowForward, "打开网址", Modifier.size(20.dp), tint = colors.onPrimary)
                }
            }
        } else Spacer(Modifier.width(10.dp))
    }
}

internal enum class Action {
    HOME, NEW, TABS, BACK, FORWARD, RELOAD, FULLSCREEN, BOOKMARK, TUNNEL,
    DOWNLOADS, TIMING, SCAN_PAGE, ACCESS, SETTINGS,
}

@Composable
internal fun BrowserChrome(
    tab: BrowserTab,
    count: Int,
    engine: String,
    status: TunnelStatus,
    online: Boolean,
    bookmarked: Boolean,
    onAdjacent: (Int) -> Unit,
    openAddress: () -> Unit,
    action: (Action) -> Unit,
) {
    // A destination waiting for the tunnel has no document to edit or scan.
    val home = tab.address.isEmpty()
    val colors = MaterialTheme.colorScheme
    val label = when (status) {
        TunnelStatus.CONNECTED -> if (online) "已连接" else "网络已中断"
        TunnelStatus.CONNECTING -> "连接中"
        TunnelStatus.WAITING_NETWORK -> "等待网络"
        TunnelStatus.STOPPED -> "未连接"
        TunnelStatus.STOPPING -> "断开中"
        TunnelStatus.ERROR -> "连接失败"
    }
    val tint = when {
        status == TunnelStatus.CONNECTED && online ->
            if (colors.surface.luminance() < .5f) Color(0xFF71D6A6) else Color(0xFF148258)
        status == TunnelStatus.ERROR -> colors.error
        status == TunnelStatus.STOPPED -> colors.outline
        else -> colors.primary
    }
    if (tab.editingAddress && !home) {
        Box(Modifier.padding(horizontal = 6.dp, vertical = 2.dp)) { AddressField(tab, openAddress) }
        return
    }
    val showTabs = { action(Action.TABS) }
    val connection = { action(Action.TUNNEL) }
    // Leave room for the system's edge-back gesture on both sides.
    Row(Modifier.fillMaxWidth()
        .heightIn(min = if (home) 70.dp else 48.dp).padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically) {
        TabActions(count, showTabs, if (tab.isHome) null else ({ action(Action.HOME) }))
        if (home) {
            Image(painterResource(R.drawable.amber_gem), null, Modifier.padding(start = 6.dp).size(30.dp))
            Text("Amber", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, maxLines = 1,
                modifier = Modifier.weight(1f).padding(start = 9.dp))
            Surface(onClick = connection, color = colors.surfaceContainerHigh, shape = CircleShape,
                modifier = Modifier.semantics { contentDescription = "$engine $label" }) {
                Row(Modifier.padding(horizontal = 11.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(8.dp).background(tint, CircleShape))
                    Text(engine, modifier = Modifier.padding(start = 7.dp),
                        style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        } else {
            PageTitle(tab, onAdjacent, Modifier.weight(1f))
        }
        if (!home) PageMenu(tab, count, bookmarked, action)
    }
}

@Composable
private fun PageTitle(tab: BrowserTab, onAdjacent: (Int) -> Unit, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    val feedback = LocalHapticFeedback.current
    val largeText = LocalDensity.current.fontScale > 1.25f
    var details by remember(tab.id, tab.address) { mutableStateOf(false) }
    val scheme = tab.address.substringBefore("://").lowercase()
    val origin = if (scheme == "http" || scheme == "https") "$scheme://${tab.addressLabel}" else tab.addressLabel
    fun editAddress() {
        details = false
        tab.cancelWait()
        tab.draft = if (tab.pendingAddress) "" else tab.address
        tab.editingAddress = true
    }
    Box(modifier) {
        Surface(
            color = colors.surfaceContainerHigh,
            shape = RoundedCornerShape(12.dp),
            modifier = Modifier.fillMaxWidth().height(48.dp)
                .pageTitleGestures(
                    onClick = { details = true },
                    onLongClick = {
                        feedback.performHapticFeedback(HapticFeedbackType.LongPress)
                        editAddress()
                    },
                    onAdjacent = onAdjacent,
                )
                .clearAndSetSemantics {
                    contentDescription = "网页标题"
                    stateDescription = if (tab.chromeTitle == tab.addressLabel) origin else tab.chromeTitle + "，" + origin
                    role = Role.Button
                    onClick("查看网页信息") { details = true; true }
                    onLongClick("编辑网址") { editAddress(); true }
                }.padding(vertical = if (largeText) 1.dp else 3.dp),
        ) {
            Row(Modifier.fillMaxSize().padding(horizontal = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                if (!tab.pendingAddress) {
                    val secure = scheme == "https"
                    Icon(if (secure) Icons.Default.Lock else Icons.Default.Info,
                        if (secure) "HTTPS" else "HTTP", Modifier.size(15.dp), tint = colors.onSurfaceVariant)
                }
                Column(
                    Modifier.weight(1f).padding(start = if (tab.pendingAddress) 0.dp else 7.dp),
                    verticalArrangement = Arrangement.Center,
                ) {
                    Text(tab.chromeTitle, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, lineHeight = 18.sp,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (!largeText && tab.chromeTitle != tab.addressLabel) {
                        Text(tab.addressLabel, style = MaterialTheme.typography.labelSmall, lineHeight = 14.sp, fontWeight = FontWeight.Normal,
                            color = colors.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
        DropdownMenu(
            expanded = details,
            onDismissRequest = { details = false },
            modifier = Modifier.widthIn(min = 240.dp, max = 320.dp),
            shape = RoundedCornerShape(16.dp),
            containerColor = colors.surfaceContainerLow,
        ) {
            Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp), verticalAlignment = Alignment.Top) {
                Text(tab.chromeTitle, style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.weight(1f).padding(top = 12.dp, bottom = 8.dp))
                IconButton(onClick = { details = false }, modifier = Modifier.size(40.dp)) {
                    Icon(Icons.Default.Close, "关闭网页信息", Modifier.size(20.dp))
                }
            }
            Text(origin, style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp))
            TextButton(onClick = ::editAddress, modifier = Modifier.align(Alignment.End).padding(end = 8.dp)) {
                Icon(Icons.Default.Edit, null, Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("编辑网址")
            }
        }
    }
}

@Composable
private fun PageMenu(tab: BrowserTab, count: Int, bookmarked: Boolean, action: (Action) -> Unit) {
    var menu by remember { mutableStateOf(false) }
    fun choose(item: Action) { menu = false; action(item) }
    Box {
        IconButton(onClick = { menu = true }) { Icon(Icons.Default.MoreVert, "网页设置") }
        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }, modifier = Modifier.widthIn(min = 208.dp),
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                IconButton(onClick = { choose(Action.BACK) },
                    enabled = tab.view?.canGoBack() == true || tab.openerId != null && count > 1) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, "后退")
                }
                IconButton(onClick = { choose(Action.FORWARD) }, enabled = tab.view?.canGoForward() == true) {
                    Icon(Icons.AutoMirrored.Filled.ArrowForward, "前进")
                }
                IconButton(onClick = { choose(Action.RELOAD) }, enabled = !tab.pendingAddress) {
                    Icon(Icons.Default.Refresh, "重新加载")
                }
            }
            HorizontalDivider()
            DropdownMenuItem(text = { Text("全屏") }, enabled = tab.error.isEmpty() && !tab.pendingAddress,
                leadingIcon = { Icon(painterResource(R.drawable.ic_expand), null) },
                onClick = { choose(Action.FULLSCREEN) })
            DropdownMenuItem(text = { Text("识别当前页") }, enabled = tab.canScanPage,
                leadingIcon = { Icon(painterResource(R.drawable.ic_qr), null) },
                onClick = { choose(Action.SCAN_PAGE) })
            DropdownMenuItem(text = { Text("新建标签") }, leadingIcon = { Icon(Icons.Default.Add, null) },
                onClick = { choose(Action.NEW) })
            if (!tab.pendingAddress) {
                DropdownMenuItem(text = { Text(if (bookmarked) "编辑常用网址" else "添加到常用网址") },
                    leadingIcon = { Icon(Icons.Default.Star, null) }, onClick = { choose(Action.BOOKMARK) })
                DropdownMenuItem(text = { Text("网页加载耗时") }, leadingIcon = { Icon(Icons.Default.Info, null) },
                    onClick = { choose(Action.TIMING) })
            }
        }
    }
}
