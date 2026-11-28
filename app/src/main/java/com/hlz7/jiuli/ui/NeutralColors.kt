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
