package com.hlz7.jiuli.ui

import android.content.Context
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

enum class ThemeMode(val label: String) { SYSTEM("跟随系统"), LIGHT("浅色"), DARK("深色") }
data class Appearance(val theme: ThemeMode = ThemeMode.SYSTEM, val reduceMotion: Boolean = false)

class AppearancePreferences(context: Context) {
    private val preferences = context.applicationContext.getSharedPreferences("appearance", Context.MODE_PRIVATE)
    private val mutable = MutableStateFlow(Appearance(
        theme = runCatching { ThemeMode.valueOf(preferences.getString("theme", "SYSTEM")!!) }.getOrDefault(ThemeMode.SYSTEM),
        reduceMotion = preferences.getBoolean("reduceMotion", false),
    ))
    val state: StateFlow<Appearance> = mutable

    fun update(value: Appearance) {
        preferences.edit().putString("theme", value.theme.name).putBoolean("reduceMotion", value.reduceMotion).apply()
        mutable.value = value
    }
}

private val LightColors = lightColorScheme(
    primary = Color(0xFF286B52), onPrimary = Color.White,
    primaryContainer = Color(0xFFDCEEE3), onPrimaryContainer = Color(0xFF164C37),
    secondary = Color(0xFF53665C), secondaryContainer = Color(0xFFE5EDE6), onSecondaryContainer = Color(0xFF344D3C),
    tertiary = Color(0xFF826532), tertiaryContainer = Color(0xFFF9ECCC), onTertiaryContainer = Color(0xFF634B20),
    background = Color(0xFFF5F7F3), onBackground = Color(0xFF202B25),
    surface = Color(0xFFFFFFFF), onSurface = Color(0xFF202B25),
    surfaceVariant = Color(0xFFEAF0E9), onSurfaceVariant = Color(0xFF68756C),
    surfaceContainer = Color(0xFFEEF2EC), surfaceContainerLow = Color(0xFFF9FBF7),
    surfaceContainerHigh = Color(0xFFE6ECE4), surfaceContainerHighest = Color(0xFFDDE5DB),
    outline = Color(0xFF8B978C), outlineVariant = Color(0xFFDCE4D9),
    error = Color(0xFFB3453B), errorContainer = Color(0xFFFFE8E3), onErrorContainer = Color(0xFF87382F),
)

private val DarkColors = darkColorScheme(
    primary = Color(0xFFA2D6B7), onPrimary = Color(0xFF103B27),
    primaryContainer = Color(0xFF244E38), onPrimaryContainer = Color(0xFFD0F1DA),
    secondary = Color(0xFFB6CBB9), secondaryContainer = Color(0xFF34483B), onSecondaryContainer = Color(0xFFD4E7D5),
    tertiary = Color(0xFFE6C783), tertiaryContainer = Color(0xFF544322), onTertiaryContainer = Color(0xFFF9E8BE),
    background = Color(0xFF111813), onBackground = Color(0xFFE0E9DE),
    surface = Color(0xFF1B241D), onSurface = Color(0xFFE0E9DE),
    surfaceVariant = Color(0xFF303E32), onSurfaceVariant = Color(0xFFACB9AA),
    surfaceContainer = Color(0xFF202C23), surfaceContainerLow = Color(0xFF18211A),
    surfaceContainerHigh = Color(0xFF29362C), surfaceContainerHighest = Color(0xFF334237),
    outline = Color(0xFF8D9B8C), outlineVariant = Color(0xFF36483A),
    error = Color(0xFFFFB4A8), errorContainer = Color(0xFF56322C), onErrorContainer = Color(0xFFFFDAD3),
)

val LocalMotionEnabled = staticCompositionLocalOf { true }
val LocalDarkTheme = staticCompositionLocalOf { false }

@Composable
fun motionDuration(milliseconds: Int): Int = if (LocalMotionEnabled.current) milliseconds else 0

@Composable
fun JiuLiTheme(appearance: Appearance, content: @Composable () -> Unit) {
    val dark = when (appearance.theme) {
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
    }
    val typography = Typography()
    CompositionLocalProvider(LocalMotionEnabled provides !appearance.reduceMotion, LocalDarkTheme provides dark) {
        MaterialTheme(
            colorScheme = if (dark) DarkColors else LightColors,
            typography = typography.copy(
                headlineLarge = typography.headlineLarge.copy(fontSize = 30.sp, fontWeight = FontWeight.Bold, letterSpacing = (-.6).sp),
                headlineSmall = typography.headlineSmall.copy(fontSize = 24.sp, fontWeight = FontWeight.SemiBold),
                titleLarge = typography.titleLarge.copy(fontSize = 21.sp, fontWeight = FontWeight.SemiBold),
                titleMedium = typography.titleMedium.copy(fontSize = 16.sp, fontWeight = FontWeight.SemiBold),
                bodyMedium = typography.bodyMedium.copy(fontSize = 14.sp, lineHeight = 21.sp),
                bodySmall = typography.bodySmall.copy(fontSize = 12.sp, lineHeight = 18.sp),
            ),
            content = content,
        )
    }
}
