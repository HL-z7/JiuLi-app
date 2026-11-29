package com.hlz7.jiuli.ui

import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color

internal fun neutralLight() = lightColorScheme(
    background = Color(0xFFF7F8FC), onBackground = Color(0xFF192237),
    surface = Color.White, onSurface = Color(0xFF192237),
    surfaceContainer = Color(0xFFF0F2F8), surfaceContainerLow = Color(0xFFF8F9FC),
    surfaceContainerHigh = Color(0xFFE8ECF5), surfaceContainerHighest = Color(0xFFDDE4F0),
    surfaceVariant = Color(0xFFE9EDF5), onSurfaceVariant = Color(0xFF5C677C),
    outline = Color(0xFF7A859A), outlineVariant = Color(0xFFDAE0EB),
)

internal fun neutralDark() = darkColorScheme(
    background = Color(0xFF0E1422), onBackground = Color(0xFFE8EDF8),
    surface = Color(0xFF171F30), onSurface = Color(0xFFE8EDF8),
    surfaceContainer = Color(0xFF202A3E), surfaceContainerLow = Color(0xFF131B2B),
    surfaceContainerHigh = Color(0xFF28334A), surfaceContainerHighest = Color(0xFF344059),
    surfaceVariant = Color(0xFF293247), onSurfaceVariant = Color(0xFFADB9D0),
    outline = Color(0xFF8794AF), outlineVariant = Color(0xFF3A465D),
)

internal fun warmColors(dark: Boolean) = if (dark) darkColorScheme(
    background = Color(0xFF211D1B), onBackground = Color(0xFFF0E7DE),
    surface = Color(0xFF2B2623), onSurface = Color(0xFFF0E7DE),
    surfaceContainer = Color(0xFF342D28), surfaceContainerLow = Color(0xFF28221F),
    surfaceContainerHigh = Color(0xFF40352D), surfaceContainerHighest = Color(0xFF4B3D33),
    onSurfaceVariant = Color(0xFFC6B9AC), outline = Color(0xFFA29486), outlineVariant = Color(0xFF594C41),
    tertiary = Color(0xFFF1B35E),
) else lightColorScheme(
    background = Color(0xFFF3EDE6), onBackground = Color(0xFF292A2D),
    surface = Color(0xFFFFFDFC), onSurface = Color(0xFF292A2D),
    surfaceContainer = Color(0xFFF4EEE7), surfaceContainerLow = Color(0xFFFAF7F3),
    surfaceContainerHigh = Color(0xFFEDE2D6), surfaceContainerHighest = Color(0xFFE5D7C8),
    onSurfaceVariant = Color(0xFF756D65), outline = Color(0xFFAD9E90), outlineVariant = Color(0xFFE2D7CC),
    tertiary = Color(0xFF95601A),
)
