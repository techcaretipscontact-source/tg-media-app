package com.tgmedia.app.ui.theme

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
    val ringStrength: Float,
    val wobble: Float,
    val bounceMul: Float,
    val damping: Float
)

private class StyleParams(val alpha: Float, val edge: Float, val ring: Boolean)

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

    val style = when (s.glassStyle) {
        GlassStyle.IOS -> StyleParams(0.18f, 0.35f, false)
        GlassStyle.OriginOS -> StyleParams(0.12f, 0.40f, true)
        GlassStyle.HyperOS -> StyleParams(0.26f, 0.22f, false)
    }
    val texture = when (s.texture) {
        Texture.Realistic -> 1f
        Texture.Natural -> 0.7f
        Texture.Soft -> 0.45f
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
    val glassAlpha = (style.alpha * alphaMul).coerceAtMost(1f)
    val glassEdge = (style.edge * (0.6f + 0.4f * texture) * edgeMul).coerceAtMost(0.9f)
    val ringStrength = if (style.ring) texture else 0f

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
        ringStrength = ringStrength,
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
        MaterialTheme(colorScheme = scheme, content = content)
    }
}
