package com.tgmedia.app.ui.components

import androidx.compose.runtime.staticCompositionLocalOf
import android.graphics.RenderEffect
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toIntSize
import com.tgmedia.app.ui.theme.LocalAppLook
import com.tgmedia.app.ui.theme.ThemeMode
import com.tgmedia.app.ui.theme.AppLook
import androidx.compose.ui.graphics.Brush
import kotlin.math.roundToInt

/** The page recording, for glass that sits above it but is composed far from MainActivity. */
val LocalLiquidBackdrop = staticCompositionLocalOf<LiquidBackdrop?> { null }

/** A recording of the page, which glass surfaces drawn on top of it can bend and blur. */
@Stable
class LiquidBackdrop(val layer: GraphicsLayer) {
    var origin by mutableStateOf(Offset.Zero)
}

@Composable
fun rememberLiquidBackdrop(): LiquidBackdrop {
    val layer = rememberGraphicsLayer()
    return remember(layer) { LiquidBackdrop(layer) }
}

/**
 * Put this on the content BEHIND the glass. The glass itself must not be inside it,
 * otherwise it would draw itself endlessly and crash.
 */
fun Modifier.liquidBackdropSource(backdrop: LiquidBackdrop): Modifier = this
    .onGloballyPositioned { backdrop.origin = it.positionInRoot() }
    .drawWithContent {
        backdrop.layer.record { this@drawWithContent.drawContent() }
        drawLayer(backdrop.layer)
    }

/** Soft coloured light behind the pages, so glass cards have something to show. */
fun Modifier.ambientGlow(look: AppLook): Modifier {
    if (look.solid) return this
    val strength = when (look.settings.mode) {
        ThemeMode.Light -> 0.16f
        ThemeMode.Dark -> 0.20f
        ThemeMode.Amoled -> 0.12f
    }
    return this.drawBehind {
        fun spot(color: Color, x: Float, y: Float) {
            val center = Offset(size.width * x, size.height * y)
            val radius = size.width * 0.75f
            drawCircle(
                brush = Brush.radialGradient(
                    listOf(color.copy(alpha = strength), color.copy(alpha = 0f)),
                    center = center,
                    radius = radius
                ),
                radius = radius,
                center = center
            )
        }
        spot(look.accent, 0.1f, 0.36f)
        spot(Color(0xFFC82B52), 0.95f, 0.66f)
    }
}

/** True when the real lens can run: Android 13+, Glass surface, Liquid on, Lite off. */
@Composable
fun liquidGlassActive(): Boolean {
    val look = LocalAppLook.current
    return Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
        !look.solid && look.settings.liquid && !look.settings.lite
}

/** Clear glass that bends the page behind it. Call only when [liquidGlassActive] is true. */
@RequiresApi(Build.VERSION_CODES.TIRAMISU)
@Composable
fun Modifier.liquidGlass(
    backdrop: LiquidBackdrop,
    cornerRadius: Dp,
    tintOverride: Color? = null
): Modifier {
    val look = LocalAppLook.current
    val lensLayer = rememberGraphicsLayer()
    val lens = remember { LensEffect() }
    var position by remember { mutableStateOf(Offset.Zero) }
    // A light tint keeps icons readable over bright posters.
    // Each theme needs its own tint: black glass on a black page would disappear.
    val tint = tintOverride ?: when (look.settings.mode) {
        ThemeMode.Light -> Color.White.copy(alpha = 0.62f)
        ThemeMode.Dark -> Color.Black.copy(alpha = 0.38f)
        ThemeMode.Amoled -> Color.White.copy(alpha = 0.08f)
    }

    return this
        .onGloballyPositioned { position = it.positionInRoot() }
        .drawBehind {
            if (size.width < 1f || size.height < 1f) return@drawBehind
            val shift = backdrop.origin - position
            lensLayer.record(size = size.toIntSize()) {
                drawRect(look.bg)
                translate(shift.x, shift.y) { drawLayer(backdrop.layer) }
            }
            lensLayer.renderEffect = lens.effect(
                size = size,
                radius = cornerRadius.toPx(),
                bezel = look.bezel.toPx(),
                strength = look.bend.toPx(),
                ink = Color.Transparent,
                fill = tint.copy(alpha = (tint.alpha * look.tintStrength).coerceAtMost(0.9f)),
                blur = look.blur.toPx()
            )
            drawLayer(lensLayer)
        }
}

/**
 * The moving bubble of the tab bar: a lens that magnifies and recolours the icons under it.
 * [icons] is the recorded row of icons, [left] and [top] are the bubble's place inside the bar.
 */
@RequiresApi(Build.VERSION_CODES.TIRAMISU)
@Composable
fun Modifier.liquidBubble(icons: GraphicsLayer, left: () -> Float, top: Int): Modifier {
    val look = LocalAppLook.current
    val lensLayer = rememberGraphicsLayer()
    val lens = remember { LensEffect() }
    val fill = if (look.isLight) Color.Black.copy(alpha = 0.08f) else Color.White.copy(alpha = 0.14f)

    return this.drawBehind {
        if (size.width < 1f || size.height < 1f) return@drawBehind
        val x = left().roundToInt().toFloat()
        val y = top.toFloat()
        lensLayer.record(size = size.toIntSize()) {
            translate(-x, -y) {
                scale(1.06f, pivot = Offset(x + size.width / 2f, y + size.height / 2f)) {
                    drawLayer(icons)
                }
            }
        }
        lensLayer.renderEffect = lens.effect(
            size = size,
            radius = size.height / 2f,
            bezel = 6.dp.toPx(),
            strength = 2.dp.toPx(),
            ink = look.accent,
            fill = fill
        )
        drawLayer(lensLayer)
    }
}

/** Keeps the shader and only rebuilds the effect when something really changes. */
@RequiresApi(Build.VERSION_CODES.TIRAMISU)
private class LensEffect {
    private val shader = RuntimeShader(LENS_SHADER)
    private var key: List<Any> = emptyList()
    private var cached: androidx.compose.ui.graphics.RenderEffect? = null

    fun effect(
        size: Size,
        radius: Float,
        bezel: Float,
        strength: Float,
        ink: Color,
        fill: Color,
        blur: Float = 0f
    ): androidx.compose.ui.graphics.RenderEffect {
        val next = listOf<Any>(size.width, size.height, radius, bezel, strength, ink, fill, blur)
        cached?.let { if (next == key) return it }
        shader.setFloatUniform("size", size.width, size.height)
        shader.setFloatUniform("radius", radius)
        shader.setFloatUniform("bezel", bezel)
        shader.setFloatUniform("strength", strength)
        shader.setFloatUniform("ink", ink.red, ink.green, ink.blue, ink.alpha)
        shader.setFloatUniform("fill", fill.red, fill.green, fill.blue, fill.alpha)
        val bend = RenderEffect.createRuntimeShaderEffect(shader, "content")
        val result = if (blur > 0f) {
            RenderEffect.createChainEffect(bend, RenderEffect.createBlurEffect(blur, blur, Shader.TileMode.CLAMP))
        } else {
            bend
        }.asComposeRenderEffect()
        key = next
        cached = result
        return result
    }
}

private const val LENS_SHADER = """
uniform shader content;
uniform float2 size;
uniform float radius;
uniform float bezel;
uniform float strength;
uniform float4 ink;
uniform float4 fill;

float box(float2 p, float2 h, float r) {
    float2 q = abs(p) - h + r;
    return min(max(q.x, q.y), 0.0) + length(max(q, 0.0)) - r;
}

half4 main(float2 coord) {
    float2 h = size * 0.5;
    float2 p = coord - h;
    float r = min(radius, min(h.x, h.y));
    float d = box(p, h, r);
    if (d > 0.0) {
        return half4(0.0);
    }

    float2 g = float2(
        box(p + float2(1.0, 0.0), h, r) - box(p - float2(1.0, 0.0), h, r),
        box(p + float2(0.0, 1.0), h, r) - box(p - float2(0.0, 1.0), h, r)
    );
    float len = length(g);
    g = len > 0.0001 ? g / len : float2(0.0);

    float t = clamp(1.0 + d / bezel, 0.0, 1.0);
    float2 bend = g * (t * t * strength);

    float4 red = float4(content.eval(coord - bend * 1.03));
    float4 green = float4(content.eval(coord - bend));
    float4 blue = float4(content.eval(coord - bend * 0.97));
    float3 color;
    float alpha;
    if (ink.a > 0.5) {
        // Bubble: paint the icons in the accent colour over a faint fill.
        float3 cover = float3(red.a, green.a, blue.a);
        float shape = max(cover.r, max(cover.g, cover.b));
        color = ink.rgb * cover + fill.rgb * fill.a * (1.0 - shape);
        alpha = shape + fill.a * (1.0 - shape);
    } else {
        // Bar: the bent page with a light tint.
        color = mix(float3(red.r, green.g, blue.b), fill.rgb, fill.a);
        alpha = 1.0;
    }

    float facing = abs(dot(g, normalize(float2(-0.6, -0.8))));
    float rim = smoothstep(-bezel * 0.18, 0.0, d) * (0.10 + 0.35 * pow(facing, 3.0));
    color = color + float3(rim) * (1.0 - color);
    alpha = max(alpha, rim);

    float aa = clamp(-d, 0.0, 1.0);
    return half4(float4(color, alpha) * aa);
}
"""
