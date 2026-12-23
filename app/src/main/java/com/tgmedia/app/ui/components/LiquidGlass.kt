package com.tgmedia.app.ui.components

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
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.toIntSize
import com.tgmedia.app.ui.theme.LocalAppLook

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

/**
 * Liquid Glass lens behind a rounded surface. Needs Android 13+, the Glass surface setting,
 * the Liquid setting on and Lite off. Otherwise it does nothing and the normal glass stays.
 */
@Composable
fun Modifier.liquidGlass(backdrop: LiquidBackdrop, cornerRadius: Dp): Modifier {
    val look = LocalAppLook.current
    val active = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
        !look.solid && look.settings.liquid && !look.settings.lite
    if (!active) return this
    return liquidGlassLens(backdrop, cornerRadius)
}

@RequiresApi(Build.VERSION_CODES.TIRAMISU)
@Composable
private fun Modifier.liquidGlassLens(backdrop: LiquidBackdrop, cornerRadius: Dp): Modifier {
    val look = LocalAppLook.current
    val lensLayer = rememberGraphicsLayer()
    val lens = remember { LensEffect() }
    var position by remember { mutableStateOf(Offset.Zero) }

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
                bezel = 22.dpToPx(density),
                strength = 18.dpToPx(density),
                blur = 2.dpToPx(density)
            ).asComposeRenderEffect()
            drawLayer(lensLayer)
        }
}

private fun Int.dpToPx(density: Float): Float = this * density

/** Keeps the shader and only rebuilds the effect when the size or shape changes. */
@RequiresApi(Build.VERSION_CODES.TIRAMISU)
private class LensEffect {
    private val shader = RuntimeShader(LENS_SHADER)
    private var key: List<Float> = emptyList()
    private var cached: RenderEffect? = null

    fun effect(size: Size, radius: Float, bezel: Float, strength: Float, blur: Float): RenderEffect {
        val next = listOf(size.width, size.height, radius, bezel, strength, blur)
        cached?.let { if (next == key) return it }
        shader.setFloatUniform("size", size.width, size.height)
        shader.setFloatUniform("radius", radius)
        shader.setFloatUniform("bezel", bezel)
        shader.setFloatUniform("strength", strength)
        val result = RenderEffect.createChainEffect(
            RenderEffect.createRuntimeShaderEffect(shader, "content"),
            RenderEffect.createBlurEffect(blur, blur, Shader.TileMode.CLAMP)
        )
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

    float4 red = float4(content.eval(coord - bend * 1.12));
    float4 green = float4(content.eval(coord - bend));
    float4 blue = float4(content.eval(coord - bend * 0.88));
    float3 color = float3(red.r, green.g, blue.b);

    float facing = abs(dot(g, normalize(float2(-0.6, -0.8))));
    float rim = smoothstep(-5.0, 0.0, d);
    color += float3(pow(facing, 3.0) * rim * 0.45);

    float alpha = clamp(-d, 0.0, 1.0);
    return half4(float4(color * alpha, alpha));
}
"""
