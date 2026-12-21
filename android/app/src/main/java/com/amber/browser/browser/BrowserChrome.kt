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
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.*
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.amber.browser.R
import com.amber.browser.appString
import com.amber.browser.tunnel.TunnelStatus

@Composable
internal fun AddressField(tab: BrowserTab, submit: () -> Unit, compact: Boolean = false) {
    val home = tab.isHome
    val focus = remember { FocusRequester() }
    val focusManager = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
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
            keyboard?.show()
        }
    }
    fun cancelEdit() {
        keyboard?.hide()
        focusManager.clearFocus()
        tab.editingAddress = false
        tab.draft = ""
    }
    val colors = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(if (home) 18.dp else 14.dp)
    val field = Modifier.fillMaxWidth().heightIn(min = if (home && !compact) 56.dp else 48.dp)
        .clip(shape).background(colors.surfaceContainerLow)
        .border(1.dp, if (focused) colors.primary else colors.outlineVariant, shape)
    Row(field, verticalAlignment = Alignment.CenterVertically) {
        if (home) Icon(Icons.Default.Search, null, Modifier.padding(horizontal = 14.dp).size(22.dp),
            tint = colors.onSurfaceVariant)
        else IconButton(onClick = ::cancelEdit, modifier = Modifier.size(48.dp)) {
            Icon(Icons.AutoMirrored.Filled.ArrowBack, appString(R.string.cancel_edit))
        }
        BasicTextField(
            value = value, onValueChange = { input = it; tab.draft = it.text },
            modifier = Modifier.weight(1f).focusRequester(focus)
                .onFocusChanged { focused = it.isFocused }.semantics { contentDescription = appString(R.string.address_bar) },
            singleLine = true,
            textStyle = MaterialTheme.typography.bodyLarge.copy(color = colors.onSurface),
            cursorBrush = SolidColor(colors.primary),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go, autoCorrectEnabled = false),
            keyboardActions = KeyboardActions(onGo = { submit() }),
            decorationBox = { content ->
                Box(Modifier.heightIn(min = 48.dp), contentAlignment = Alignment.CenterStart) {
                    if (value.text.isEmpty()) Text(if (home) appString(R.string.address_search) else appString(R.string.enter_url),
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
            }, modifier = Modifier.size(48.dp)) {
                Icon(Icons.Default.Close, appString(R.string.clear_address), Modifier.size(18.dp), tint = colors.onSurfaceVariant)
            }
            IconButton(onClick = submit, modifier = Modifier.padding(end = 4.dp)) {
                Box(Modifier.size(36.dp).background(colors.primary, CircleShape), contentAlignment = Alignment.Center) {
                    Icon(Icons.AutoMirrored.Filled.ArrowForward, appString(R.string.go_address), Modifier.size(20.dp), tint = colors.onPrimary)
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
        TunnelStatus.CONNECTED -> if (online) appString(R.string.connected) else appString(R.string.disconnected)
        TunnelStatus.CONNECTING -> appString(R.string.connecting)
        TunnelStatus.WAITING_NETWORK -> appString(R.string.waiting_network)
        TunnelStatus.STOPPED -> appString(R.string.not_connected)
        TunnelStatus.STOPPING -> appString(R.string.disconnecting)
        TunnelStatus.ERROR -> appString(R.string.connection_error)
    }
    val tint = when {
        status == TunnelStatus.CONNECTED && online ->
            if (colors.surface.luminance() < .5f) Color(0xFF71D6A6) else Color(0xFF148258)
        status == TunnelStatus.ERROR -> colors.error
        status == TunnelStatus.STOPPED -> colors.outline
        else -> colors.primary
    }
    if (tab.editingAddress && !home) {
        Box(Modifier.padding(horizontal = 8.dp)) { AddressField(tab, openAddress) }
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
    val keyboard = LocalSoftwareKeyboardController.current
    val largeText = LocalDensity.current.fontScale > 1.25f
    var quickInfo by remember(tab.id, tab.address) { mutableStateOf<AddressQuickInfo?>(null) }
    val scheme = tab.address.substringBefore("://").lowercase()
    val origin = if (scheme == "http" || scheme == "https") "$scheme://${tab.addressLabel}" else tab.addressLabel
    fun editAddress() {
        quickInfo = null
        tab.draft = if (tab.pendingAddress) "" else tab.address
        tab.editingAddress = true
    }
    fun showAddressActions() {
        keyboard?.hide()
        quickInfo = AddressQuickInfo(tab.id, tab.address, tab.chromeTitle)
    }
    Box(modifier) {
        Surface(
            color = colors.surfaceContainerHigh,
            shape = RoundedCornerShape(12.dp),
            modifier = Modifier.fillMaxWidth().height(48.dp)
                .pageTitleGestures(
                    onClick = ::editAddress,
                    onLongClick = {
                        feedback.performHapticFeedback(HapticFeedbackType.LongPress)
                        showAddressActions()
                    },
                    onAdjacent = onAdjacent,
                )
                .clearAndSetSemantics {
                    contentDescription = appString(R.string.page_title)
                    stateDescription = if (tab.chromeTitle == tab.addressLabel) origin else tab.chromeTitle + "，" + origin
                    role = Role.Button
                    onClick(appString(R.string.edit_url)) { editAddress(); true }
                    onLongClick(appString(R.string.address_actions)) { showAddressActions(); true }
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
        quickInfo?.let { info ->
            AddressQuickSheet(tab, info, onDismiss = { quickInfo = null }, onEdit = ::editAddress)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PageActionSheet(onDismiss: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    val colors = MaterialTheme.colorScheme
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        sheetMaxWidth = 520.dp,
        shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
        containerColor = colors.surfaceContainerLow,
        dragHandle = {
            Box(Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 10.dp), contentAlignment = Alignment.Center) {
                Box(Modifier.width(32.dp).height(4.dp).background(colors.outlineVariant, CircleShape))
            }
        },
        content = content,
    )
}

@Composable
private fun PageMenu(tab: BrowserTab, count: Int, bookmarked: Boolean, action: (Action) -> Unit) {
    var menu by remember { mutableStateOf(false) }
    val colors = MaterialTheme.colorScheme
    fun choose(item: Action) { menu = false; action(item) }
    Box {
        IconButton(onClick = { menu = true }, modifier = Modifier.size(48.dp)) {
            Icon(Icons.Default.MoreVert, appString(R.string.page_menu))
        }
        if (menu) PageActionSheet(onDismiss = { menu = false }) {
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())
                .padding(start = 16.dp, end = 16.dp, bottom = 12.dp)) {
                Surface(shape = RoundedCornerShape(18.dp), color = colors.surfaceContainerHigh) {
                    Row(Modifier.fillMaxWidth().padding(4.dp)) {
                        PageNavigationButton(appString(R.string.go_back), { choose(Action.BACK) },
                            enabled = tab.view?.canGoBack() == true || tab.openerId != null && count > 1) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, null, Modifier.size(24.dp))
                        }
                        PageNavigationButton(appString(R.string.forward), { choose(Action.FORWARD) },
                            enabled = tab.view?.canGoForward() == true) {
                            Icon(Icons.AutoMirrored.Filled.ArrowForward, null, Modifier.size(24.dp))
                        }
                        PageNavigationButton(appString(R.string.reload), { choose(Action.RELOAD) },
                            enabled = !tab.pendingAddress) {
                            Icon(Icons.Default.Refresh, null, Modifier.size(24.dp))
                        }
                        PageNavigationButton(appString(R.string.new_tab), { choose(Action.NEW) }) {
                            Icon(Icons.Default.Add, null, Modifier.size(25.dp))
                        }
                    }
                }
                Row(Modifier.fillMaxWidth().padding(top = 12.dp).height(IntrinsicSize.Min),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    PagePrimaryAction(appString(R.string.scan_page), { choose(Action.SCAN_PAGE) },
                        enabled = tab.canScanPage, prominent = true, modifier = Modifier.weight(1f)) {
                        Icon(painterResource(R.drawable.ic_qr), null, Modifier.size(25.dp))
                    }
                    PagePrimaryAction(appString(R.string.fullscreen), { choose(Action.FULLSCREEN) },
                        enabled = tab.error.isEmpty() && !tab.pendingAddress, modifier = Modifier.weight(1f)) {
                        Icon(painterResource(R.drawable.ic_expand), null, Modifier.size(25.dp))
                    }
                }
                Spacer(Modifier.height(8.dp))
                if (!tab.pendingAddress) {
                    PageMenuRow(if (bookmarked) appString(R.string.edit_favorite) else appString(R.string.add_to_favorites),
                        { choose(Action.BOOKMARK) }) {
                        Icon(Icons.Default.Star, null, Modifier.size(22.dp),
                            tint = if (bookmarked) colors.primary else LocalContentColor.current)
                    }
                }
                PageMenuRow(appString(R.string.downloads), { choose(Action.DOWNLOADS) }) {
                    Icon(painterResource(R.drawable.ic_download), null, Modifier.size(22.dp))
                }
                if (!tab.pendingAddress) {
                    PageMenuRow(appString(R.string.load_time), { choose(Action.TIMING) }) {
                        Icon(Icons.Default.Info, null, Modifier.size(22.dp))
                    }
                }
                PageMenuRow(appString(R.string.settings), { choose(Action.SETTINGS) }) {
                    Icon(Icons.Default.Settings, null, Modifier.size(22.dp))
                }
            }
        }
    }
}

@Composable
private fun RowScope.PageNavigationButton(
    label: String,
    onClick: () -> Unit,
    enabled: Boolean = true,
    icon: @Composable () -> Unit,
) {
    val contentColor = if (enabled) MaterialTheme.colorScheme.onSurfaceVariant
        else MaterialTheme.colorScheme.onSurface.copy(alpha = .38f)
    Surface(onClick = onClick, enabled = enabled, shape = RoundedCornerShape(14.dp),
        color = Color.Transparent, modifier = Modifier.weight(1f).heightIn(min = 56.dp)
            .semantics(mergeDescendants = true) { contentDescription = label; role = Role.Button }) {
        Box(Modifier.padding(8.dp), contentAlignment = Alignment.Center) {
            CompositionLocalProvider(LocalContentColor provides contentColor) { icon() }
        }
    }
}

@Composable
internal fun PagePrimaryAction(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    prominent: Boolean = false,
    icon: @Composable () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val contentColor = when {
        !enabled -> colors.onSurface.copy(alpha = .38f)
        prominent -> colors.onPrimaryContainer
        else -> colors.onSecondaryContainer
    }
    Surface(onClick = onClick, enabled = enabled, modifier = modifier.fillMaxHeight().heightIn(min = 78.dp)
        .semantics { role = Role.Button },
        shape = RoundedCornerShape(18.dp),
        color = if (prominent) colors.primaryContainer else colors.secondaryContainer) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 11.dp),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
            CompositionLocalProvider(LocalContentColor provides contentColor) { icon() }
            Text(label, Modifier.padding(top = 5.dp), style = MaterialTheme.typography.labelLarge,
                color = contentColor, textAlign = TextAlign.Center)
        }
    }
}

@Composable
private fun PageMenuRow(
    label: String,
    onClick: () -> Unit,
    enabled: Boolean = true,
    icon: @Composable () -> Unit,
) {
    val contentColor = if (enabled) MaterialTheme.colorScheme.onSurfaceVariant
        else MaterialTheme.colorScheme.onSurface.copy(alpha = .38f)
    Surface(onClick = onClick, enabled = enabled, shape = RoundedCornerShape(12.dp),
        color = Color.Transparent, modifier = Modifier.fillMaxWidth().heightIn(min = 50.dp)) {
        CompositionLocalProvider(LocalContentColor provides contentColor) {
            Row(Modifier.padding(horizontal = 12.dp, vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
                icon()
                Text(label, Modifier.padding(start = 16.dp), style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = if (enabled) 1f else .38f))
            }
        }
    }
}
