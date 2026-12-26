package com.tgmedia.app.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Shapes
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** Everything the screens need to draw the current look. Built from ThemeSettings. */
@Immutable
class AppLook(
    val settings: ThemeSettings,
    val isLight: Boolean,
    val solid: Boolean,
    val bg: Color,
    val text: Color,
    val textSecondary: Color,
    val solidCard: Color,
    val accent: Color,
    val onAccent: Color,
    val radius: Dp,
    val glassAlpha: Float,
    val glassEdge: Float,
    // Set by the texture: how the lens blurs and bends, and how strong the shine is.
    val blur: Dp,
    val bend: Dp,
    val bezel: Dp,
    val shine: Float,
    val tintStrength: Float,
    val wobble: Float,
    val bounceMul: Float,
    val damping: Float
) {
    /** A fixed corner size, following the Corner radius setting. Medium leaves it as it is. */
    fun scaled(base: Dp): Dp = base * (radius.value / 20f)
}

private class TextureParams(
    val alpha: Float,
    val edge: Float,
    val shine: Float,
    val blur: Dp,
    val bend: Dp,
    val bezel: Dp,
    val tint: Float
)

fun buildLook(s: ThemeSettings): AppLook {
    val light = s.mode == ThemeMode.Light
    val bg = when (s.mode) {
        ThemeMode.Light -> Color(0xFFFFFFFF)
        ThemeMode.Dark -> Color(0xFF101013)
        ThemeMode.Amoled -> Color(0xFF000000)
    }
    val text = if (light) Color(0xFF111318) else Color(0xFFFFFFFF)
    val textSecondary = if (light) Color(0xFF111318).copy(alpha = 0.62f) else Color(0xFFFFFFFF).copy(alpha = 0.7f)
    val solidCard = when (s.mode) {
        ThemeMode.Light -> Color(0xFFF2F3F6)
        ThemeMode.Dark -> Color(0xFF1A1A1F)
        ThemeMode.Amoled -> Color(0xFF0C0C0E)
    }
    val accent = Color(s.accent)
    val luminance = (0.299f * accent.red + 0.587f * accent.green + 0.114f * accent.blue) * 255f
    val onAccent = if (luminance > 165f) Color(0xFF111111) else Color(0xFFFFFFFF)

    val radius = when (s.corner) {
        CornerStyle.Sharp -> 10.dp
        CornerStyle.Medium -> 20.dp
        CornerStyle.Round -> 30.dp
    }

    val texture = when (s.texture) {
        // Clear glass: little blur, strong bending, bright shine.
        Texture.Realistic -> TextureParams(0.85f, 1.15f, 1.3f, 2.dp, 12.dp, 14.dp, 0.85f)
        // In between.
        Texture.Natural -> TextureParams(1.15f, 0.8f, 0.75f, 9.dp, 6.dp, 12.dp, 1.05f)
        // Frosted glass: heavy blur, almost no bending or shine.
        Texture.Soft -> TextureParams(1.6f, 0.4f, 0.25f, 20.dp, 1.dp, 8.dp, 1.25f)
    }
    val alphaMul = when (s.mode) {
        ThemeMode.Light -> 2.6f
        ThemeMode.Dark -> 0.7f
        ThemeMode.Amoled -> 0.6f
    }
    val edgeMul = when (s.mode) {
        ThemeMode.Light -> 0.45f
        ThemeMode.Dark -> 0.55f
        ThemeMode.Amoled -> 0.75f
    }
    val glassAlpha = (0.18f * texture.alpha * alphaMul).coerceAtMost(1f)
    val glassEdge = (0.35f * texture.edge * edgeMul).coerceAtMost(0.9f)

    val level = s.bounceLevel.coerceIn(0, 5)
    val bounceMul = BOUNCE_WOBBLE[level]
    val wobble = if (s.bounce) minOf(bounceMul, 1.8f) else 0.3f

    return AppLook(
        settings = s,
        isLight = light,
        solid = s.surface == SurfaceMode.Solid,
        bg = bg,
        text = text,
        textSecondary = textSecondary,
        solidCard = solidCard,
        accent = accent,
        onAccent = onAccent,
        radius = radius,
        glassAlpha = glassAlpha,
        glassEdge = glassEdge,
        blur = texture.blur,
        bend = texture.bend,
        bezel = texture.bezel,
        shine = texture.shine,
        tintStrength = texture.tint,
        wobble = wobble,
        bounceMul = bounceMul,
        damping = springDamping(s)
    )
}

val LocalAppLook = staticCompositionLocalOf { buildLook(ThemeSettings()) }

@Composable
fun TGMediaTheme(content: @Composable () -> Unit) {
    val settings by ThemeStore.settings.collectAsState()
    val look = remember(settings) { buildLook(settings) }
    val context = LocalContext.current

    LaunchedEffect(look.isLight) {
        val activity = context as? ComponentActivity
        if (activity != null) {
            val transparent = android.graphics.Color.TRANSPARENT
            val barStyle = if (look.isLight) {
                SystemBarStyle.light(transparent, transparent)
            } else {
                SystemBarStyle.dark(transparent)
            }
            activity.enableEdgeToEdge(statusBarStyle = barStyle, navigationBarStyle = barStyle)
        }
    }

    // Dialogs and menus are slightly see-through in Glass mode.
    val popup = if (look.solid) look.solidCard else look.solidCard.copy(alpha = 0.92f)

    val scheme = if (look.isLight) {
        lightColorScheme(
            primary = look.accent,
            onPrimary = look.onAccent,
            background = look.bg,
            onBackground = look.text,
            surface = look.bg,
            onSurface = look.text,
            surfaceVariant = look.solidCard,
            onSurfaceVariant = look.textSecondary,
            surfaceContainerLowest = look.bg,
            surfaceContainerLow = look.solidCard,
            surfaceContainer = popup,
            surfaceContainerHigh = popup,
            surfaceContainerHighest = look.solidCard,
            outline = look.textSecondary,
            outlineVariant = look.text.copy(alpha = 0.12f)
        )
    } else {
        darkColorScheme(
            primary = look.accent,
            onPrimary = look.onAccent,
            background = look.bg,
            onBackground = look.text,
            surface = look.bg,
            onSurface = look.text,
            surfaceVariant = look.solidCard,
            onSurfaceVariant = look.textSecondary,
            surfaceContainerLowest = look.bg,
            surfaceContainerLow = look.solidCard,
            surfaceContainer = popup,
            surfaceContainerHigh = popup,
            surfaceContainerHighest = look.solidCard,
            outline = look.textSecondary,
            outlineVariant = look.text.copy(alpha = 0.12f)
        )
    }

    CompositionLocalProvider(LocalAppLook provides look) {
        // Menus and dialogs follow the Corner radius setting too.
        val shapes = Shapes(
            extraSmall = RoundedCornerShape(look.scaled(8.dp)),
            extraLarge = RoundedCornerShape(look.scaled(28.dp))
        )
        MaterialTheme(colorScheme = scheme, shapes = shapes, content = content)
    }
}
