package com.tgmedia.app.ui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.tgmedia.app.ui.theme.AppLook
import com.tgmedia.app.ui.theme.LocalAppLook

/**
 * Glass or solid card surface, depending on the Surface setting.
 * Everything is painted in one draw pass: no elevation shadows and no clip layers,
 * so text and icons inside can never pick up stray boxes.
 */
@Composable
fun Modifier.glassSurface(cornerRadius: Dp, elevated: Boolean = true): Modifier =
    glassSurfaceGlow(cornerRadius, elevated, null)

/** Same surface, and it also paints the finger glow while glowKey owns it. */
@Composable
fun Modifier.glassSurfaceGlow(cornerRadius: Dp, elevated: Boolean = true, glowKey: Any?): Modifier {
    val look = LocalAppLook.current
    return this.drawBehind {
        val radiusPx = cornerRadius.toPx().coerceAtMost(size.minDimension / 2f)
        if (elevated) {
            // Glass in the Light theme needs only a faint shadow, or it looks grey and heavy.
            val shadowColor = Color.Black.copy(
                alpha = if (!look.isLight) 0.30f else if (look.solid) 0.10f else 0.05f
            )
            drawOutsideShadow(radiusPx, if (look.solid) 3.dp.toPx() else 6.dp.toPx(), shadowColor)
        }
        if (look.solid) {
            drawSolid(look, radiusPx)
        } else {
            drawGlass(look, radiusPx, glowKey)
        }
    }
}

@Composable
fun GlassCard(
    modifier: Modifier = Modifier,
    radiusOffset: Dp = 0.dp,
    content: @Composable () -> Unit
) {
    val look = LocalAppLook.current
    Box(modifier = modifier.glassPressable(look.radius + radiusOffset, TouchKind.Card)) {
        content()
    }
}

/** Soft shadow drawn only outside the shape, so it never shows through translucent glass. */
internal fun DrawScope.drawOutsideShadow(
    radiusPx: Float,
    blurPx: Float,
    color: Color,
    offsetYPx: Float = blurPx * 0.7f
) {
    if (color.alpha <= 0f || blurPx <= 0f) return
    val hole = Path().apply {
        addRoundRect(RoundRect(0f, 0f, size.width, size.height, CornerRadius(radiusPx, radiusPx)))
    }
    clipPath(hole, clipOp = ClipOp.Difference) {
        val steps = 8
        for (i in steps downTo 1) {
            val grow = blurPx * (i / steps.toFloat())
            drawRoundRect(
                color = color.copy(alpha = color.alpha / 4f),
                topLeft = Offset(-grow, -grow + offsetYPx),
                size = Size(size.width + grow * 2f, size.height + grow * 2f),
                cornerRadius = CornerRadius(radiusPx + grow, radiusPx + grow)
            )
        }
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

private fun DrawScope.drawSolid(look: AppLook, radiusPx: Float) {
    drawRoundRect(color = look.solidCard, cornerRadius = CornerRadius(radiusPx, radiusPx))
    insetStroke(SolidColor(look.text.copy(alpha = 0.08f)), 1.dp.toPx(), radiusPx)
}

private fun DrawScope.drawGlass(look: AppLook, radiusPx: Float, glowKey: Any?) {
    val cr = CornerRadius(radiusPx, radiusPx)
    val edgeBase = if (look.isLight) Color.Black else Color.White
    // Gradients fade to a transparent version of the same color, never to black.
    val clear = Color.White.copy(alpha = 0f)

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
            colors = listOf(Color.White.copy(alpha = 0.2f), clear),
            startY = 0f,
            endY = size.height * 0.4f
        ),
        cornerRadius = cr
    )

    // finger glow: one soft white light that follows the touch, only inside this surface
    if (glowKey != null && look.settings.glow && GlowState.owner === glowKey) {
        val a = GlowState.alpha.value
        if (a > 0.01f) {
            val clipShape = Path().apply {
                addRoundRect(RoundRect(0f, 0f, size.width, size.height, cr))
            }
            val center = Offset(GlowState.x, GlowState.y)
            val glowRadius = 130.dp.toPx()
            clipPath(clipShape) {
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(Color.White.copy(alpha = 0.34f * a), Color.White.copy(alpha = 0f)),
                        center = center,
                        radius = glowRadius
                    ),
                    radius = glowRadius,
                    center = center
                )
            }
        }
    }

    // thin edge
    insetStroke(SolidColor(edgeBase.copy(alpha = look.glassEdge)), 1.dp.toPx(), radiusPx)

    // highlight on the upper edge
    insetStroke(
        Brush.verticalGradient(
            colors = listOf(Color.White.copy(alpha = 0.55f), clear),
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
        val darkAlpha = if (look.isLight) 0.10f else 0.25f
        insetStroke(
            Brush.linearGradient(
                colors = listOf(
                    Color.White.copy(alpha = 0.35f),
                    clear,
                    Color.Black.copy(alpha = darkAlpha)
                ),
                start = Offset.Zero,
                end = Offset(size.width, size.height)
            ),
            2.dp.toPx(),
            radiusPx
        )
    }
}

/** Small chips and pills: glass in Glass mode, the given flat colour in Solid mode. */
@Composable
fun Modifier.glassChip(cornerRadius: Dp, solidColor: Color): Modifier {
    val look = LocalAppLook.current
    return if (look.solid) {
        this.drawBehind {
            val r = cornerRadius.toPx().coerceAtMost(size.minDimension / 2f)
            drawRoundRect(color = solidColor, cornerRadius = CornerRadius(r, r))
        }
    } else {
        this.glassSurface(cornerRadius, elevated = false)
    }
}

/** A glossy top light and thin rim over an accent-coloured button. Nothing in Solid mode. */
@Composable
fun Modifier.glassGloss(cornerRadius: Dp): Modifier {
    val look = LocalAppLook.current
    if (look.solid) return this
    return this.drawBehind {
        val r = cornerRadius.toPx().coerceAtMost(size.minDimension / 2f)
        val corner = CornerRadius(r, r)
        drawRoundRect(
            brush = Brush.verticalGradient(
                listOf(Color.White.copy(alpha = 0.38f), Color.White.copy(alpha = 0f)),
                startY = 0f,
                endY = size.height * 0.55f
            ),
            cornerRadius = corner
        )
        drawRoundRect(
            color = Color.White.copy(alpha = 0.35f),
            cornerRadius = corner,
            style = Stroke(width = 1.dp.toPx())
        )
    }
}
