// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.v0idspace.jioinstaller.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val DarkColors = darkColorScheme(
    primary = Color(0xFF66BB6A),
    onPrimary = Color(0xFF0A2E0D),
    primaryContainer = Color(0xFF1F4E23),
    onPrimaryContainer = Color(0xFFC8E6C9),
    secondary = Color(0xFF81C784),
    surface = Color(0xFF1B1F1C),
    onSurface = Color(0xFFE8ECE9),
    surfaceVariant = Color(0xFF282E29),
    onSurfaceVariant = Color(0xFFBDC5BF),
    error = Color(0xFFEF9A9A),
    errorContainer = Color(0xFF5D1F1F),
    onErrorContainer = Color(0xFFFFDAD6),
)

private val LightColors = lightColorScheme(
    primary = Color(0xFF2E7D32),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFC8E6C9),
    onPrimaryContainer = Color(0xFF0A2E0D),
    secondary = Color(0xFF388E3C),
    surface = Color(0xFFFBFDFB),
    onSurface = Color(0xFF191C19),
    surfaceVariant = Color(0xFFE2E8E3),
    onSurfaceVariant = Color(0xFF424943),
)

@Composable
fun JioInstallerTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    MaterialTheme(
        colorScheme = if (darkTheme) DarkColors else LightColors,
        content = content,
    )
}
