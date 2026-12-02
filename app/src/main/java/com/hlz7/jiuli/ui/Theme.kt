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
enum class ThemeDesign(val label: String) { GLASS("液态玻璃"), WARM("暖纸工作台") }
enum class MotionLevel(val label: String, val speed: Float, val travel: Float) {
    OFF("关闭", 0f, 0f), SUBTLE("轻柔", .72f, .5f), STANDARD("标准", 1f, 1f), EXPRESSIVE("明显", 1.4f, 1.65f)
}
data class Appearance(val theme: ThemeMode = ThemeMode.SYSTEM, val reduceMotion: Boolean = false,
    val glassEnabled: Boolean = true, val accentArgb: Long = 0xFF5261C9,
    val glassOpacity: Float = 0.50f, val blurRadius: Float = 18f,
    val backgroundName: String? = null, val backgroundStrength: Float = 0.45f,
    val animateBackground: Boolean = false, val blurCards: Boolean = false,
    val compactLists: Boolean = true, val showAvatars: Boolean = true, val showPreviews: Boolean = true,
    val chatFontSize: Int = 14, val editorFontSize: Int = 14, val terminalFontSize: Int = 14,
    val editorWrap: Boolean = true, val editorTabSize: Int = 2,
    val splashEnabled: Boolean = true, val splashBackgroundName: String? = null, val design: ThemeDesign = ThemeDesign.GLASS,
    val motion: MotionLevel = MotionLevel.STANDARD)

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
        animateBackground = preferences.getBoolean("animateBackground", false),
        blurCards = preferences.getBoolean("blurCards", false),
        compactLists = preferences.getBoolean("compactLists", true),
        showAvatars = preferences.getBoolean("showAvatars", true),
        showPreviews = preferences.getBoolean("showPreviews", true),
        chatFontSize = preferences.getInt("chatFontSize", 14).coerceIn(12, 20),
        editorFontSize = preferences.getInt("editorFontSize", 14).coerceIn(8, 32),
        terminalFontSize = preferences.getInt("terminalFontSize", 14).coerceIn(8, 28),
        motion = runCatching { MotionLevel.valueOf(preferences.getString("motion", "STANDARD")!!) }.getOrDefault(MotionLevel.STANDARD),
        editorWrap = preferences.getBoolean("editorWrap", true),
        editorTabSize = preferences.getInt("editorTabSize", 2).coerceIn(2, 8),
        splashEnabled = preferences.getBoolean("splashEnabled", true),
        splashBackgroundName = preferences.getString("splashBackgroundName", null),
        design = runCatching { ThemeDesign.valueOf(preferences.getString("design", "GLASS")!!) }.getOrDefault(ThemeDesign.GLASS),
    )
    private val mutable = MutableStateFlow(read())
    val state: StateFlow<Appearance> = mutable
    private val listener = android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> mutable.value = read() }
    init { preferences.registerOnSharedPreferenceChangeListener(listener) }

    fun setEditorFontSize(size: Int) {
        preferences.edit().putInt("editorFontSize", size.coerceIn(8, 32)).apply()
    }

    fun update(value: Appearance) {
        preferences.edit().putString("theme", value.theme.name).putBoolean("reduceMotion", value.reduceMotion)
            .putBoolean("glassEnabled", value.glassEnabled).putLong("accentArgb", value.accentArgb)
            .putFloat("glassOpacity", value.glassOpacity).putFloat("blurRadius", value.blurRadius)
            .putString("backgroundName", value.backgroundName).putFloat("backgroundStrength", value.backgroundStrength).apply()
        preferences.edit().putBoolean("animateBackground", value.animateBackground).putBoolean("blurCards", value.blurCards)
            .putBoolean("compactLists", value.compactLists).putBoolean("showAvatars", value.showAvatars)
            .putBoolean("showPreviews", value.showPreviews).putInt("chatFontSize", value.chatFontSize)
            .putInt("editorFontSize", value.editorFontSize).putInt("terminalFontSize", value.terminalFontSize)
            .putBoolean("editorWrap", value.editorWrap).putInt("editorTabSize", value.editorTabSize)
            .putBoolean("splashEnabled", value.splashEnabled).putString("splashBackgroundName", value.splashBackgroundName)
            .putString("design", value.design.name).putString("motion", value.motion.name).apply()
        mutable.value = value
    }
}

val LocalMotionEnabled = staticCompositionLocalOf { true }
val LocalDarkTheme = staticCompositionLocalOf { false }
val LocalGlassEnabled = staticCompositionLocalOf { false }
val LocalBackdropEnabled = staticCompositionLocalOf { false }
val LocalAppearance = staticCompositionLocalOf { Appearance() }

@Composable
fun motionDuration(milliseconds: Int): Int = if (LocalMotionEnabled.current) (milliseconds * LocalAppearance.current.motion.speed).toInt() else 0

@Composable
fun JiuLiTheme(appearance: Appearance, content: @Composable () -> Unit) {
    val dark = when (appearance.theme) {
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
    }
    val typography = Typography()
    val rawAccent = Color(appearance.accentArgb.toInt())
    val accent = if (dark && rawAccent.luminance() < 0.25f) lerp(rawAccent, Color.White, 0.38f) else rawAccent
    val context = LocalContext.current
    val glass = appearance.glassEnabled && appearance.design == ThemeDesign.GLASS
    val backdrop = glass || appearance.backgroundName != null
    val tokens = remember(appearance.glassOpacity, appearance.blurRadius, appearance.glassEnabled, appearance.blurCards) {
        GlassTokens(glassOpacity = if (appearance.glassEnabled) appearance.glassOpacity else 0.96f,
            fallbackOpacity = 0.98f, blurRadius = appearance.blurRadius.dp, blurCards = appearance.blurCards,
            floatDistance = 0.dp, gap = 4.dp, outerMargin = 10.dp, iconSize = 20.dp)
    }
    val motionEnabled = !appearance.reduceMotion && appearance.motion != MotionLevel.OFF
    CompositionLocalProvider(LocalMotionEnabled provides motionEnabled, LocalDarkTheme provides dark,
        LocalGlassEnabled provides glass, LocalBackdropEnabled provides backdrop, LocalAppearance provides appearance) {
        MaterialTheme(
            colorScheme = (if (appearance.design == ThemeDesign.WARM) warmColors(dark) else if (dark) neutralDark() else neutralLight()).let { it.copy(primary = accent,
                onPrimary = if (accent.luminance() > 0.179f) Color.Black else Color.White,
                secondary = accent, tertiary = if (appearance.design == ThemeDesign.WARM) it.tertiary else accent,
                secondaryContainer = lerp(accent, it.background, 0.90f), onSecondaryContainer = it.onSurface,
                tertiaryContainer = lerp(accent, it.background, 0.90f), onTertiaryContainer = it.onSurface,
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
                if (backdrop && appearance.design == ThemeDesign.GLASS) LiquidGlassTheme(darkTheme = dark, accent = accent, tokens = tokens,
                    motionEnabled = motionEnabled && appearance.glassEnabled, animateBackground = appearance.animateBackground, blurEnabled = appearance.glassEnabled && appearance.blurRadius > 0f, backgroundLayer = {
                        val name = appearance.backgroundName
                        if (name != null && name.matches(Regex("[a-fA-F0-9-]+\\.jpg"))) {
                            AsyncImage(model = ImageRequest.Builder(context).data(File(context.filesDir, "backgrounds/$name")).size(1600, 3000).build(),
                                imageLoader = ChatMedia.get(context).imageLoader, contentDescription = null, contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize().alpha(appearance.backgroundStrength))
                            Box(Modifier.fillMaxSize().background((if (dark) Color(0xFF0F1428) else Color(0xFFF6F8FF)).copy(alpha = 0.35f)))
                        }
                    }) { content() }
                else if (appearance.backgroundName != null) Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
                    val name = appearance.backgroundName
                    if (name.matches(Regex("[a-fA-F0-9-]+\\.jpg"))) AsyncImage(
                        model = ImageRequest.Builder(context).data(File(context.filesDir, "backgrounds/$name")).size(1200, 2400).build(),
                        imageLoader = ChatMedia.get(context).imageLoader, contentDescription = null, contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize().alpha(appearance.backgroundStrength * .5f))
                    content()
                } else content()
            },
        )
    }
}
