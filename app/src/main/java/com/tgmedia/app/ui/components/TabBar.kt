package com.tgmedia.app.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.keyframes
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Person
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.tgmedia.app.ui.theme.AppLook
import com.tgmedia.app.ui.theme.LocalAppLook
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.launch

enum class MainTab(val label: String, val icon: ImageVector) {
    Home("Home", Icons.Filled.Home),
    Download("Download", Icons.Filled.Download),
    Me("Me", Icons.Filled.Person)
}

private val BUTTON_W = 78.dp
private val BUTTON_H = 50.dp
private val BAR_H = 66.dp
private val TAB_EASE = CubicBezierEasing(0.45f, 0f, 0.25f, 1f)

/**
 * Floating bottom bar with three tabs. The highlight pill wobbles like jelly when it moves,
 * and dragging a finger across the bar switches tabs while it is held.
 */
@Composable
fun TabBar(
    selected: MainTab,
    onSelect: (MainTab) -> Unit,
    modifier: Modifier = Modifier,
    backdrop: LiquidBackdrop? = null
) {
    val look = LocalAppLook.current
    val density = LocalDensity.current
    val reduceMotion = rememberReduceMotion()
    val currentOnSelect by rememberUpdatedState(onSelect)
    val tabs = remember { MainTab.values().toList() }
    var held by remember { mutableStateOf(false) }
    val glowKey = remember { Any() }
    val glowScope = rememberCoroutineScope()
    val glowOn = look.settings.glow && !look.solid && !reduceMotion

    val heldAmount by animateFloatAsState(
        targetValue = if (held) 1f else 0f,
        animationSpec = spring(dampingRatio = look.damping, stiffness = Spring.StiffnessMedium),
        label = "tabHeld"
    )

    BoxWithConstraints(modifier = modifier.fillMaxWidth().padding(horizontal = 14.dp)) {
        val barWidthPx = with(density) { maxWidth.toPx() }
        val buttonPx = with(density) { BUTTON_W.toPx() }
        val gapPx = (barWidthPx - 3f * buttonPx) / 4f
        val pillTopPx = with(density) { ((BAR_H - BUTTON_H) / 2).roundToPx() }

        val pillX = remember { Animatable(0f) }
        val pillScaleX = remember { Animatable(1f) }
        val pillScaleY = remember { Animatable(1f) }
        var firstLayout by remember { mutableStateOf(true) }

        LaunchedEffect(selected, barWidthPx) {
            val index = selected.ordinal
            val target = gapPx * (index + 1) + buttonPx * index
            if (firstLayout || reduceMotion) {
                pillX.snapTo(target)
                firstLayout = false
            } else {
                val w = look.wobble
                launch { pillX.animateTo(target, tween(270, easing = TAB_EASE)) }
                launch {
                    pillScaleX.animateTo(
                        1f,
                        keyframes {
                            durationMillis = 900
                            (1f + 0.2f * w) at 270 using TAB_EASE
                            (1f - 0.1f * w) at 450 using TAB_EASE
                            (1f + 0.05f * w) at 650 using TAB_EASE
                        }
                    )
                }
                launch {
                    pillScaleY.animateTo(
                        1f,
                        keyframes {
                            durationMillis = 900
                            (1f - 0.16f * w) at 270 using TAB_EASE
                            (1f + 0.12f * w) at 450 using TAB_EASE
                            (1f - 0.03f * w) at 650 using TAB_EASE
                        }
                    )
                }
            }
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(BAR_H)
                .graphicsLayer {
                    scaleX = 1f + 0.025f * heldAmount
                    scaleY = 1f + 0.05f * heldAmount
                }
                .then(
                    if (backdrop != null) Modifier.liquidGlass(backdrop, look.radius + 6.dp) else Modifier
                )
                .glassSurfaceGlow(look.radius + 6.dp, true, glowKey)
                .pointerInput(barWidthPx) {
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        held = true
                        if (glowOn) {
                            glowScope.launch { GlowState.show(glowKey, down.position.x, down.position.y) }
                        }

                        fun pick(x: Float) {
                            var best = 0
                            var bestDistance = Float.MAX_VALUE
                            for (i in 0..2) {
                                val center = gapPx * (i + 1) + buttonPx * i + buttonPx / 2f
                                val distance = abs(x - center)
                                if (distance < bestDistance) {
                                    bestDistance = distance
                                    best = i
                                }
                            }
                            currentOnSelect(tabs[best])
                        }

                        pick(down.position.x)
                        var pressed = true
                        while (pressed) {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull()
                            if (change == null) {
                                pressed = false
                            } else {
                                pressed = change.pressed
                                if (pressed) {
                                    pick(change.position.x)
                                    GlowState.move(glowKey, change.position.x, change.position.y)
                                }
                            }
                        }
                        held = false
                        if (glowOn) {
                            glowScope.launch { GlowState.release(glowKey) }
                        }
                    }
                }
        ) {
            Box(
                modifier = Modifier
                    .offset { IntOffset(pillX.value.roundToInt(), pillTopPx) }
                    .size(BUTTON_W, BUTTON_H)
                    .graphicsLayer {
                        scaleX = pillScaleX.value
                        scaleY = pillScaleY.value
                    }
                    .pillStyle(look, heldAmount)
            )
            Row(
                modifier = Modifier.fillMaxSize(),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically
            ) {
                tabs.forEach { tab ->
                    TabButton(
                        tab = tab,
                        isSelected = tab == selected,
                        look = look,
                        onTap = { currentOnSelect(tab) }
                    )
                }
            }
        }
    }
}

@Composable
private fun TabButton(tab: MainTab, isSelected: Boolean, look: AppLook, onTap: () -> Unit) {
    val color by animateColorAsState(
        targetValue = if (isSelected) {
            if (look.solid) look.onAccent else look.text
        } else {
            look.text.copy(alpha = 0.55f)
        },
        label = "tabColor"
    )
    Column(
        modifier = Modifier
            .size(BUTTON_W, BUTTON_H)
            .semantics {
                role = Role.Tab
                selected = isSelected
                contentDescription = tab.label
                onClick {
                    onTap()
                    true
                }
            },
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Icon(tab.icon, contentDescription = null, tint = color, modifier = Modifier.size(24.dp))
        Text(
            text = tab.label,
            color = color,
            fontSize = 11.sp,
            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal
        )
    }
}

private fun Modifier.pillStyle(look: AppLook, held: Float): Modifier {
    val radius = (look.radius - 2.dp).coerceAtLeast(8.dp)
    return this.drawBehind {
        val rpx = radius.toPx()
        val cr = CornerRadius(rpx, rpx)
        if (look.solid) {
            drawRoundRect(color = look.accent, cornerRadius = cr)
        } else {
            val clear = Color.White.copy(alpha = 0f)
            val topAlpha = 0.52f - 0.18f * held
            val bottomAlpha = 0.26f - 0.14f * held
            val domeAlpha = 0.35f + 0.15f * held
            val borderAlpha = 0.35f + 0.25f * held
            drawRoundRect(
                brush = Brush.verticalGradient(
                    listOf(look.accent.copy(alpha = topAlpha), look.accent.copy(alpha = bottomAlpha))
                ),
                cornerRadius = cr
            )
            drawRoundRect(
                brush = Brush.verticalGradient(
                    colors = listOf(Color.White.copy(alpha = domeAlpha), clear),
                    startY = 0f,
                    endY = size.height * 0.48f
                ),
                cornerRadius = cr
            )
            drawRoundRect(
                color = Color.White.copy(alpha = borderAlpha),
                cornerRadius = cr,
                style = Stroke(width = 1.dp.toPx())
            )
        }
    }
}
