package com.tgmedia.app.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.tgmedia.app.ui.theme.AppLook
import com.tgmedia.app.ui.theme.LocalAppLook

/**
 * Glass or solid card surface, depending on the Surface setting.
 * Glass is drawn with layered translucent fills, edges and highlights (no backdrop blur).
 */
@Composable
fun Modifier.glassSurface(cornerRadius: Dp, elevated: Boolean = true): Modifier {
    val look = LocalAppLook.current
    val shape = RoundedCornerShape(cornerRadius)
    return if (look.solid) {
        this
            .shadow(if (elevated) 3.dp else 0.dp, shape, clip = false)
            .clip(shape)
            .background(look.solidCard)
            .border(1.dp, look.text.copy(alpha = 0.08f), shape)
    } else {
        this
            .shadow(if (elevated) 8.dp else 0.dp, shape, clip = false)
            .clip(shape)
            .drawBehind { drawGlass(look, cornerRadius.toPx()) }
    }
}

@Composable
fun GlassCard(
    modifier: Modifier = Modifier,
    radiusOffset: Dp = 0.dp,
    content: @Composable () -> Unit
) {
    val look = LocalAppLook.current
    Box(modifier = modifier.glassSurface(look.radius + radiusOffset)) {
        content()
    }
}

private fun DrawScope.insetStroke(brush: Brush, widthPx: Float, radiusPx: Float) {
    val half = widthPx / 2f
    val r = (radiusPx - half).coerceAtLeast(0f)
    drawRoundRect(
        brush = brush,
        topLeft = Offset(half, half),
        size = Size(size.width - widthPx, size.height - widthPx),
        cornerRadius = CornerRadius(r, r),
        style = Stroke(width = widthPx)
    )
}

private fun DrawScope.drawGlass(look: AppLook, radiusPx: Float) {
    val cr = CornerRadius(radiusPx, radiusPx)
    val edgeBase = if (look.isLight) Color.Black else Color.White

    // body
    if (look.settings.lite) {
        val top = (look.glassAlpha + 0.08f).coerceAtMost(1f)
        val bottom = (look.glassAlpha + 0.02f).coerceAtMost(1f)
        drawRoundRect(
            brush = Brush.verticalGradient(
                listOf(Color.White.copy(alpha = top), Color.White.copy(alpha = bottom))
            ),
            cornerRadius = cr
        )
    } else {
        drawRoundRect(color = Color.White.copy(alpha = look.glassAlpha), cornerRadius = cr)
    }

    // soft light over the top 40 percent
    drawRoundRect(
        brush = Brush.verticalGradient(
            colors = listOf(Color.White.copy(alpha = 0.2f), Color.Transparent),
            startY = 0f,
            endY = size.height * 0.4f
        ),
        cornerRadius = cr
    )

    // thin edge
    insetStroke(SolidColor(edgeBase.copy(alpha = look.glassEdge)), 1.dp.toPx(), radiusPx)

    // highlight on the upper edge
    insetStroke(
        Brush.verticalGradient(
            colors = listOf(Color.White.copy(alpha = 0.55f), Color.Transparent),
            startY = 0f,
            endY = size.height * 0.2f
        ),
        1.dp.toPx(),
        radiusPx
    )

    // gradient ring (OriginOS)
    if (look.ringStrength > 0f) {
        val rs = look.ringStrength
        insetStroke(
            Brush.linearGradient(
                colors = listOf(
                    Color.White.copy(alpha = 0.8f * rs),
                    Color.White.copy(alpha = 0.1f * rs),
                    Color.White.copy(alpha = 0.5f * rs)
                ),
                start = Offset.Zero,
                end = Offset(size.width, size.height)
            ),
            1.5.dp.toPx(),
            radiusPx
        )
    }

    // thick, rounded liquid edge
    if (look.settings.liquid) {
        insetStroke(
            Brush.linearGradient(
                colors = listOf(
                    Color.White.copy(alpha = 0.35f),
                    Color.Transparent,
                    Color.Black.copy(alpha = 0.25f)
                ),
                start = Offset.Zero,
                end = Offset(size.width, size.height)
            ),
            2.dp.toPx(),
            radiusPx
        )
    }
}
