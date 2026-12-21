package com.amber.browser.browser

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

@Composable
internal fun AmberSectionTitle(text: String, modifier: Modifier = Modifier) {
    Text(text, modifier.padding(horizontal = 20.dp, vertical = 4.dp),
        style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary,
        fontWeight = FontWeight.SemiBold)
}

@Composable
internal fun AmberActionIcon(painter: Painter, highlighted: Boolean = false) {
    val colors = MaterialTheme.colorScheme
    Box(Modifier.size(38.dp).background(
        if (highlighted) colors.primaryContainer else colors.surfaceContainerHigh,
        RoundedCornerShape(12.dp)), contentAlignment = Alignment.Center) {
        Icon(painter, null, Modifier.size(21.dp),
            tint = if (highlighted) colors.onPrimaryContainer else colors.onSurfaceVariant)
    }
}

@Composable
internal fun AmberActionRow(
    title: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    leading: @Composable () -> Unit,
    trailing: (@Composable () -> Unit)? = null,
) {
    Surface(onClick = onClick, modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp), color = Color.Transparent) {
        Row(Modifier.fillMaxWidth().heightIn(min = 60.dp)
            .padding(horizontal = 12.dp, vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
            leading()
            Column(Modifier.weight(1f).padding(start = 12.dp)) {
                Text(title, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium,
                    maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (subtitle != null) Text(subtitle, Modifier.padding(top = 2.dp),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            if (trailing != null) Box(Modifier.padding(start = 8.dp)) { trailing() }
        }
    }
}

@Composable
internal fun AmberPanelDivider() {
    HorizontalDivider(Modifier.padding(start = 62.dp), color = MaterialTheme.colorScheme.outlineVariant)
}
