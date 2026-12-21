package com.amber.browser.browser

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.amber.browser.AppLanguage

@Composable
internal fun PrivacyPolicy() {
    val assets = LocalContext.current.assets
    val file = if (AppLanguage.locale.language == "zh") "privacy_policy.txt" else "privacy_policy_en.txt"
    val lines = remember(assets, file) {
        assets.open(file).bufferedReader().useLines { lines ->
            lines.filter { it.isNotBlank() }.toList()
        }
    }
    val colors = MaterialTheme.colorScheme
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        SelectionContainer {
            Column(Modifier.widthIn(max = 680.dp).fillMaxWidth().verticalScroll(rememberScrollState())
                .padding(start = 22.dp, end = 22.dp, top = 20.dp, bottom = 36.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)) {
                lines.forEachIndexed { index, line ->
                    when {
                        line.startsWith("# ") -> Text(line.removePrefix("# "), Modifier.semantics { heading() },
                            style = MaterialTheme.typography.headlineSmall)
                        line.startsWith("## ") -> Text(line.removePrefix("## "),
                            Modifier.padding(top = 12.dp).semantics { heading() },
                            style = MaterialTheme.typography.titleMedium, color = colors.primary)
                        index == 1 -> Text(line, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                        else -> Text(line, style = MaterialTheme.typography.bodyLarge)
                    }
                }
            }
        }
    }
}
