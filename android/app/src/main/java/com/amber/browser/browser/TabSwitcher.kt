package com.amber.browser.browser

import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.changedToUp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.amber.browser.R
import com.amber.browser.appString
import kotlin.math.abs
import kotlinx.coroutines.withTimeoutOrNull

// Stop tracking as soon as another pointer joins, another recognizer wins,
// or Compose reports a cancelled release. awaitEachGesture drains the rest.
private suspend fun AwaitPointerEventScope.titlePointer(down: PointerInputChange): PointerInputChange? {
    val change = awaitPointerEvent().changes.singleOrNull() ?: return null
    if (change.id != down.id || change.isConsumed || (!change.pressed && !change.changedToUp())) return null
    change.consume()
    return change
}

@Composable
internal fun Modifier.pageTitleGestures(
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    onAdjacent: (Int) -> Unit,
): Modifier {
    // A live document.title update must not restart a gesture.
    val click by rememberUpdatedState(onClick)
    val longClick by rememberUpdatedState(onLongClick)
    val adjacent by rememberUpdatedState(onAdjacent)
    return pointerInput(Unit) {
        val threshold = 48.dp.toPx()
        val slop = viewConfiguration.touchSlop
        awaitEachGesture {
            val down = awaitFirstDown()
            down.consume()
            var finger = down
            val tracked = withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
                do {
                    finger = titlePointer(down) ?: return@withTimeoutOrNull false
                } while (finger.pressed && (finger.position - down.position).getDistance() <= slop)
                true
            }
            if (tracked == null) {
                if (!finger.pressed) return@awaitEachGesture
                longClick()
                // A completed hold owns the rest of this gesture. Consume its
                // release so it cannot become a tap or an adjacent-tab swipe.
                while (finger.pressed) finger = titlePointer(down) ?: return@awaitEachGesture
                return@awaitEachGesture
            }
            if (!tracked) return@awaitEachGesture
            if (!finger.pressed && (finger.position - down.position).getDistance() <= slop) {
                click()
                return@awaitEachGesture
            }
            // Once outside tap slop, neither a pause nor a reversal is a tap.
            // Require a clear horizontal intent throughout and commit on UP.
            while (true) {
                val delta = finger.position - down.position
                if (abs(delta.x) <= abs(delta.y) * 1.5f) return@awaitEachGesture
                if (!finger.pressed) {
                    if (abs(delta.x) >= threshold) adjacent(if (delta.x > 0) -1 else 1)
                    return@awaitEachGesture
                }
                finger = titlePointer(down) ?: return@awaitEachGesture
            }
        }
    }
}

@Composable
internal fun TabActions(count: Int, onShow: () -> Unit, onHome: (() -> Unit)?) {
    Box(
        modifier = Modifier.size(48.dp).clip(CircleShape)
            .combinedClickable(
                role = Role.Button,
                onClick = onShow,
                onLongClickLabel = if (onHome != null) appString(R.string.back_home) else null,
                // Consume a hold on Home too, so release cannot open the sheet.
                onLongClick = { onHome?.invoke() },
            )
            .semantics { contentDescription = appString(R.string.show_tabs, count) },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier.size(24.dp)
                .border(1.8.dp, MaterialTheme.colorScheme.onSurface, RoundedCornerShape(7.dp)),
            contentAlignment = Alignment.Center,
        ) {
            Text(if (count > 99) "99+" else count.toString(), style = MaterialTheme.typography.labelLarge, maxLines = 1)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun TabSwitcherSheet(
    tabs: BrowserTabs,
    onSelect: (BrowserTab) -> Unit,
    onNewTab: () -> Unit,
    onCloseTab: (BrowserTab) -> Unit,
    onDismiss: () -> Unit,
) {
    // A narrower viewport can otherwise leave the selected row off screen.
    val listState = key(LocalWindowInfo.current.containerSize.width) {
        rememberLazyListState(initialFirstVisibleItemIndex = tabs.items.indexOf(tabs.active).coerceAtLeast(0))
    }
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surface,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(start = 24.dp, end = 16.dp, bottom = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(appString(R.string.tabs, tabs.items.size), style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
            TextButton(onClick = onNewTab) {
                Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text(appString(R.string.new_tab))
            }
        }
        if (tabs.items.isEmpty()) {
            Text(appString(R.string.no_tabs), style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.fillMaxWidth().padding(24.dp))
        } else LazyColumn(
            state = listState,
            modifier = Modifier.weight(1f, fill = false),
            contentPadding = PaddingValues(start = 12.dp, end = 12.dp, bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            items(tabs.items, key = { tab -> tab.id }) { tab ->
                val current = tab === tabs.active
                val colors = MaterialTheme.colorScheme
                val title = tab.waiting?.name ?: tab.displayTitle
                val dismiss = key(tab.restoreCount) { rememberSwipeToDismissBoxState() }
                LaunchedEffect(dismiss.currentValue) {
                    if (dismiss.currentValue == SwipeToDismissBoxValue.EndToStart) {
                        onCloseTab(tab)
                    }
                }
                SwipeToDismissBox(
                    state = dismiss, modifier = Modifier.animateItem(),
                    enableDismissFromStartToEnd = false, enableDismissFromEndToStart = true,
                    backgroundContent = {
                        Box(Modifier.fillMaxWidth().align(Alignment.CenterVertically).padding(end = 16.dp),
                            contentAlignment = Alignment.CenterEnd) { Text(appString(R.string.close), color = colors.error) }
                    },
                ) {
                    Surface(
                        onClick = { onSelect(tab) },
                        modifier = Modifier.fillMaxWidth().semantics { selected = current },
                        shape = RoundedCornerShape(18.dp),
                        color = if (current) colors.primaryContainer else colors.surfaceContainerLow,
                    ) {
                        Row(
                            modifier = Modifier.padding(start = 12.dp, end = 4.dp, top = 10.dp, bottom = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            SiteMark(title, tab.address)
                            Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                                Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleMedium)
                                val detail = if (tab.waiting != null) appString(R.string.waiting_connection) else tab.address.tabHost()
                                Text(
                                    if (current) appString(R.string.current_tab, detail) else detail,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = if (current) colors.primary else colors.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            IconButton(onClick = { onCloseTab(tab) }) {
                                Icon(Icons.Default.Close, contentDescription = appString(R.string.close_tab, title), modifier = Modifier.size(20.dp))
                            }
                        }
                    }
                }
            }
        }
        if (tabs.pendingClose != null) {
            Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(appString(R.string.closed_tab), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                TextButton(onClick = tabs::undoClose) { Text(appString(R.string.undo)) }
            }
        }
    }
}
