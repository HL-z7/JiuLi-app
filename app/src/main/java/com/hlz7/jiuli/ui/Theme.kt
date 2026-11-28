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
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.Modifier
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.platform.LocalContext
import androidx.compose.runtime.remember
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import com.hlz7.jiuli.protocol.ChatMedia
import com.hlz7.jiuli.ui.glass.GlassTokens
import com.hlz7.jiuli.ui.glass.LiquidGlassTheme
import java.io.File
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

enum class ThemeMode(val label: String) { SYSTEM("跟随系统"), LIGHT("浅色"), DARK("深色") }
data class Appearance(val theme: ThemeMode = ThemeMode.SYSTEM, val reduceMotion: Boolean = false,
    val glassEnabled: Boolean = true, val accentArgb: Long = 0xFF5261C9,
    val glassOpacity: Float = 0.50f, val blurRadius: Float = 18f,
    val backgroundName: String? = null, val backgroundStrength: Float = 0.45f)

class AppearancePreferences(context: Context) {
    private val preferences = context.applicationContext.getSharedPreferences("appearance", Context.MODE_PRIVATE)
    private fun read() = Appearance(
        theme = runCatching { ThemeMode.valueOf(preferences.getString("theme", "SYSTEM")!!) }.getOrDefault(ThemeMode.SYSTEM),
        reduceMotion = preferences.getBoolean("reduceMotion", false),
        glassEnabled = preferences.getBoolean("glassEnabled", true),
        accentArgb = preferences.getLong("accentArgb", 0xFF5261C9),
        glassOpacity = preferences.getFloat("glassOpacity", 0.50f).coerceIn(0.25f, 0.90f),
        blurRadius = preferences.getFloat("blurRadius", 18f).coerceIn(0f, 32f),
        backgroundName = preferences.getString("backgroundName", null),
        backgroundStrength = preferences.getFloat("backgroundStrength", 0.45f).coerceIn(0f, 0.6f),
    )
    private val mutable = MutableStateFlow(read())
    val state: StateFlow<Appearance> = mutable
    private val listener = android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> mutable.value = read() }
    init { preferences.registerOnSharedPreferenceChangeListener(listener) }

    fun update(value: Appearance) {
        preferences.edit().putString("theme", value.theme.name).putBoolean("reduceMotion", value.reduceMotion)
            .putBoolean("glassEnabled", value.glassEnabled).putLong("accentArgb", value.accentArgb)
            .putFloat("glassOpacity", value.glassOpacity).putFloat("blurRadius", value.blurRadius)
            .putString("backgroundName", value.backgroundName).putFloat("backgroundStrength", value.backgroundStrength).apply()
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
val LocalGlassEnabled = staticCompositionLocalOf { false }
val LocalBackdropEnabled = staticCompositionLocalOf { false }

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
    val accent = Color(appearance.accentArgb.toInt())
    val context = LocalContext.current
    val backdrop = appearance.glassEnabled || appearance.backgroundName != null
    val tokens = remember(appearance.glassOpacity, appearance.blurRadius, appearance.glassEnabled) {
        GlassTokens(glassOpacity = if (appearance.glassEnabled) appearance.glassOpacity else 0.96f,
            fallbackOpacity = 0.98f, blurRadius = appearance.blurRadius.dp)
    }
    CompositionLocalProvider(LocalMotionEnabled provides !appearance.reduceMotion, LocalDarkTheme provides dark,
        LocalGlassEnabled provides appearance.glassEnabled, LocalBackdropEnabled provides backdrop) {
        MaterialTheme(
            colorScheme = (if (dark) DarkColors else LightColors).let { it.copy(primary = accent,
                onPrimary = if (accent.luminance() > 0.179f) Color.Black else Color.White,
                primaryContainer = lerp(accent, it.background, 0.84f), onPrimaryContainer = it.onSurface) },
            typography = typography.copy(
                headlineLarge = typography.headlineLarge.copy(fontSize = 30.sp, fontWeight = FontWeight.Bold, letterSpacing = (-.6).sp),
                headlineSmall = typography.headlineSmall.copy(fontSize = 24.sp, fontWeight = FontWeight.SemiBold),
                titleLarge = typography.titleLarge.copy(fontSize = 21.sp, fontWeight = FontWeight.SemiBold),
                titleMedium = typography.titleMedium.copy(fontSize = 16.sp, fontWeight = FontWeight.SemiBold),
                bodyMedium = typography.bodyMedium.copy(fontSize = 14.sp, lineHeight = 21.sp),
                bodySmall = typography.bodySmall.copy(fontSize = 12.sp, lineHeight = 18.sp),
            ),
            content = {
                if (backdrop) LiquidGlassTheme(darkTheme = dark, accent = accent, tokens = tokens,
                    motionEnabled = !appearance.reduceMotion && appearance.glassEnabled, blurEnabled = appearance.glassEnabled && appearance.blurRadius > 0f, backgroundLayer = {
                        val name = appearance.backgroundName
                        if (name != null && name.matches(Regex("[a-fA-F0-9-]+\\.jpg"))) {
                            AsyncImage(model = ImageRequest.Builder(context).data(File(context.filesDir, "backgrounds/$name")).size(1600, 3000).build(),
                                imageLoader = ChatMedia.get(context).imageLoader, contentDescription = null, contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize().alpha(appearance.backgroundStrength))
                            Box(Modifier.fillMaxSize().background((if (dark) Color(0xFF0F1428) else Color(0xFFF6F8FF)).copy(alpha = 0.35f)))
                        }
                    }) { content() }
                else content()
            },
        )
    }
}
