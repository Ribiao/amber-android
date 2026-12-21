package com.amber.browser

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val Day = lightColorScheme(
    primary = Color(0xFF984900), onPrimary = Color.White,
    primaryContainer = Color(0xFFFFE8C7), onPrimaryContainer = Color(0xFF673700),
    secondary = Color(0xFF535F6F), secondaryContainer = Color(0xFFE2EAF3),
    onSecondaryContainer = Color(0xFF203043),
    surface = Color(0xFFF4F6F8), background = Color(0xFFF4F6F8),
    onSurface = Color(0xFF17222D), onSurfaceVariant = Color(0xFF536172),
    surfaceVariant = Color(0xFFE8ECF1), surfaceTint = Color(0xFF984900),
    surfaceContainerLowest = Color.White, surfaceContainerLow = Color.White,
    surfaceContainer = Color(0xFFEEF1F4), surfaceContainerHigh = Color(0xFFE7ECF1),
    surfaceContainerHighest = Color(0xFFE2E8F0),
    outline = Color(0xFF6B7784), outlineVariant = Color(0xFFDCE3E9),
)
private val Night = darkColorScheme(
    primary = Color(0xFFFFB451), onPrimary = Color(0xFF3C2000),
    primaryContainer = Color(0xFF4A3217), onPrimaryContainer = Color(0xFFFFD8A4),
    secondary = Color(0xFFBCCADB), secondaryContainer = Color(0xFF304051),
    onSecondaryContainer = Color(0xFFE1ECF8),
    surface = Color(0xFF121619), background = Color(0xFF121619),
    onSurface = Color(0xFFF1F5F8), onSurfaceVariant = Color(0xFFACB8C5),
    surfaceVariant = Color(0xFF323C46), surfaceTint = Color(0xFFFFB451),
    surfaceContainerLowest = Color(0xFF0D1116), surfaceContainerLow = Color(0xFF1B2229),
    surfaceContainer = Color(0xFF202931), surfaceContainerHigh = Color(0xFF26313B),
    surfaceContainerHighest = Color(0xFF303C47),
    outline = Color(0xFF909DAA), outlineVariant = Color(0xFF36424E),
)

@Composable
internal fun AmberTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = if (isSystemInDarkTheme()) Night else Day, content = content)
}
