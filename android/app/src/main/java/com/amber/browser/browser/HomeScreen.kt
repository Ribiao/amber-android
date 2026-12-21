package com.amber.browser.browser

import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.amber.browser.R
import com.amber.browser.appString
import com.amber.browser.data.InternalService

@Composable
internal fun HomeScreen(
    tab: BrowserTab,
    sites: List<InternalService>,
    recent: List<BrowserTab>,
    compact: Boolean,
    pinTools: Boolean,
    openAddress: () -> Unit,
    open: (InternalService, Boolean) -> Unit,
    edit: (BookmarkEditor) -> Unit,
    action: (Action) -> Unit,
    select: (BrowserTab) -> Unit,
) {
    val query = tab.draft.trim()
    val favorites = remember(sites) { sites.homeSites() }
    val results = remember(favorites, query) { favorites.matchingServices(query) }
    val colors = MaterialTheme.colorScheme
    val add = { edit(BookmarkEditor(url = if (webAddress(query) != null) query else "")) }
    Column(Modifier.widthIn(max = 720.dp).fillMaxSize().padding(horizontal = 18.dp)) {
        AddressField(tab, openAddress, compact)
        val tools = !compact && query.isEmpty()
        if (tools && pinTools) HomeTools(action)
        LazyColumn(state = tab.homeScroll, modifier = Modifier.fillMaxWidth(),
            contentPadding = PaddingValues(bottom = 24.dp, top = if (tools) 0.dp else if (compact) 4.dp else 12.dp)) {
            if (tools && !pinTools) item("tools") { HomeTools(action) }
            if (!compact) item("sites") {
                Row(Modifier.fillMaxWidth().heightIn(min = 52.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(appString(R.string.favorites), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.weight(1f))
                    if (favorites.isNotEmpty()) TextButton(onClick = add, contentPadding = PaddingValues(horizontal = 8.dp)) {
                        Icon(Icons.Default.Add, null, Modifier.size(18.dp))
                        Text(appString(R.string.add))
                    }
                }
            }
            if (favorites.isEmpty()) item("empty") {
                Surface(onClick = add, color = colors.surfaceContainerLow,
                    shape = RoundedCornerShape(18.dp), modifier = Modifier.fillMaxWidth()) {
                    Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                        Box(Modifier.size(40.dp).background(colors.primaryContainer, RoundedCornerShape(13.dp)),
                            contentAlignment = Alignment.Center) {
                            Icon(Icons.Default.Add, null, tint = colors.primary)
                        }
                        Column {
                            Text(appString(R.string.add_favorite), style = MaterialTheme.typography.titleSmall)
                            Text(appString(R.string.favorites_hint), color = colors.onSurfaceVariant,
                                style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 4.dp))
                        }
                    }
                }
            } else if (results.isEmpty()) item("no-match") {
                Text(appString(R.string.no_favorites), color = colors.onSurfaceVariant,
                    style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(vertical = 12.dp))
            }
            itemsIndexed(results, key = { _, site -> site.key }) { index, site ->
                var menu by remember(site) { mutableStateOf(false) }
                val editor = { edit(BookmarkEditor(site)) }
                SiteRow(site.name, site.url, first = index == 0, last = index == results.lastIndex,
                    click = { open(site, false) }, hold = { menu = true }) {
                    Box {
                        IconButton(onClick = { menu = true }) {
                            Icon(Icons.Default.MoreVert, appString(R.string.manage_site, site.name), tint = colors.onSurfaceVariant, modifier = Modifier.size(20.dp))
                        }
                        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                            DropdownMenuItem(text = { Text(appString(R.string.open_new_tab)) }, onClick = { menu = false; open(site, true) })
                            DropdownMenuItem(text = { Text(appString(R.string.edit_favorite)) },
                                onClick = { menu = false; editor() })
                        }
                    }
                }
            }
            if (query.isEmpty() && recent.isNotEmpty()) {
                item("recent") {
                    Text(appString(R.string.continue_browsing), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(top = 26.dp, bottom = 14.dp))
                }
                itemsIndexed(recent, key = { _, page -> page.id }) { index, page ->
                    SiteRow(page.displayTitle, page.address, first = index == 0, last = index == recent.lastIndex,
                        click = { select(page) }) {
                        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, Modifier.padding(end = 12.dp), tint = colors.onSurfaceVariant)
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun HomeTools(action: (Action) -> Unit) {
    val palette = if (MaterialTheme.colorScheme.surface.luminance() < .5f) nightMarks else marks
    // Keep words intact when four translated labels no longer fit side by side.
    val columns = with(LocalDensity.current) {
        val available = LocalWindowInfo.current.containerSize.width.toDp() - 36.dp
        if (available < 320.dp * fontScale) 2 else 4
    }
    FlowRow(Modifier.fillMaxWidth().padding(top = 18.dp, bottom = 6.dp), maxItemsInEachRow = columns) {
        @Composable
        fun Tool(label: String, item: Action, tint: Color, icon: @Composable () -> Unit) {
            Surface(onClick = { action(item) }, modifier = Modifier.weight(1f),
                shape = RoundedCornerShape(16.dp), color = Color.Transparent) {
                Column(Modifier.padding(vertical = 8.dp), horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Surface(Modifier.size(48.dp), shape = RoundedCornerShape(16.dp),
                        color = if (item == Action.ACCESS) accessGold else tint.copy(alpha = .13f),
                        contentColor = if (item == Action.ACCESS) accessInk else tint) {
                        Box(contentAlignment = Alignment.Center) { icon() }
                    }
                    Text(label, style = MaterialTheme.typography.labelLarge,
                        textAlign = TextAlign.Center)
                }
            }
        }
        Tool(appString(R.string.scan_short), Action.ACCESS, palette[0]) { Icon(painterResource(R.drawable.ic_scan), null) }
        Tool(appString(R.string.new_tab), Action.NEW, palette[1]) { Icon(Icons.Default.Add, null) }
        Tool(appString(R.string.home_downloads), Action.DOWNLOADS, palette[2]) { Icon(painterResource(R.drawable.ic_download), null) }
        Tool(appString(R.string.settings), Action.SETTINGS, palette[3]) { Icon(Icons.Default.Settings, null) }
    }
}

@Composable
private fun SiteRow(
    title: String, url: String, first: Boolean, last: Boolean, click: () -> Unit, hold: (() -> Unit)? = null,
    trailing: @Composable RowScope.() -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val top = if (first) 18.dp else 0.dp
    val bottom = if (last) 18.dp else 0.dp
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(top, top, bottom, bottom))
        .background(colors.surfaceContainerLow).combinedClickable(onClick = click, onLongClick = hold)) {
        Row(Modifier.fillMaxWidth().padding(start = 14.dp, end = 2.dp, top = 9.dp, bottom = 9.dp),
            verticalAlignment = Alignment.CenterVertically) {
            SiteMark(title, url)
            Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                Text(title, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                val detail = remember(url, title) { locationLabel(title, url) }
                Text(detail, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant,
                    maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 3.dp))
            }
            trailing()
        }
        if (!last) HorizontalDivider(Modifier.padding(start = 66.dp, end = 16.dp), color = colors.outlineVariant)
    }
}

private val marks = listOf(Color(0xFFA95700), Color(0xFF285EB7), Color(0xFF197554), Color(0xFF7852B2))
private val nightMarks = listOf(Color(0xFFFFBF76), Color(0xFFA0C0FF), Color(0xFF88DDB7), Color(0xFFCDB5FF))

@Composable
internal fun SiteMark(name: String, url: String) {
    val palette = if (MaterialTheme.colorScheme.surface.luminance() < .5f) nightMarks else marks
    val tint = palette[(url.tabHost().hashCode() and Int.MAX_VALUE) % palette.size]
    Box(Modifier.size(40.dp).background(tint.copy(alpha = .14f), RoundedCornerShape(13.dp)),
        contentAlignment = Alignment.Center) {
        val label = name.ifBlank { "?" }
        Text(label.substring(0, label.offsetByCodePoints(0, 1)).uppercase(), color = tint, style = MaterialTheme.typography.titleMedium)
    }
}
