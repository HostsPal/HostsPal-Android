package net.hostspal.android.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

/** Brand colours of the HostsPal mark: teal #14B8A6 → blue #2563EB. */
object Brand {
    val Teal = Color(0xFF14B8A6)
    val Blue = Color(0xFF2563EB)
    val DeepBlue = Color(0xFF1D4ED8)
    val Off = Color(0xFF64748B)
    val Warn = Color(0xFFB45309)
}

private val Light = lightColorScheme(
    primary = Brand.Blue,
    onPrimary = Color.White,
    primaryContainer = Color(0xFFDBE7FE),
    onPrimaryContainer = Color(0xFF0B2A6B),
    secondary = Color(0xFF0F766E),
    secondaryContainer = Color(0xFFCCF3EE),
    onSecondaryContainer = Color(0xFF053B36),
    background = Color(0xFFFFFFFF),
    surface = Color(0xFFFFFFFF),
    surfaceVariant = Color(0xFFF1F4F8),
    surfaceContainer = Color(0xFFF3F5F8),
    surfaceContainerHigh = Color(0xFFEDF0F4),
    onSurfaceVariant = Color(0xFF4B5563),
    outlineVariant = Color(0xFFE2E6EC),
)

private val Dark = darkColorScheme(
    primary = Color(0xFF7AA7F7),
    onPrimary = Color(0xFF0B2A6B),
    primaryContainer = Color(0xFF1E3A78),
    onPrimaryContainer = Color(0xFFDBE7FE),
    secondary = Color(0xFF5EDBCB),
    secondaryContainer = Color(0xFF0F4D47),
    onSecondaryContainer = Color(0xFFCCF3EE),
    background = Color(0xFF121417),
    surface = Color(0xFF121417),
    surfaceVariant = Color(0xFF1E2227),
    surfaceContainer = Color(0xFF1A1D21),
    surfaceContainerHigh = Color(0xFF22262B),
    onSurfaceVariant = Color(0xFFAAB2BD),
    outlineVariant = Color(0xFF2C3238),
)

@Composable
fun HostsPalTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = if (isSystemInDarkTheme()) Dark else Light, content = content)
}
