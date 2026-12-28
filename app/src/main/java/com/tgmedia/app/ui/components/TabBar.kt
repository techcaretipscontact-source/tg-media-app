package com.tgmedia.app.ui.components

import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material.icons.outlined.Home
import androidx.compose.runtime.DisposableEffect
import android.os.Build
import androidx.compose.animation.animateColorAsState
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentWidth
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

enum class MainTab(val label: String, val icon: ImageVector, val outline: ImageVector) {
    Home("Home", Icons.Filled.Home, Icons.Outlined.Home),
    Download("Download", Icons.Filled.Download, Icons.Outlined.Download),
    Me("Me", Icons.Filled.Person, Icons.Outlined.Person)
}

private val BUTTON_W = 78.dp
private val BUTTON_H = 46.dp
private val BAR_H = 56.dp
// Three tabs side by side with a small edge, as in the HTML dock.
private val BAR_W = BUTTON_W * 3 + 10.dp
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
    backdrop: LiquidBackdrop? = null,
    // The tab under a sliding finger, for the page preview. null when the slide ends.
    onScrub: (MainTab?) -> Unit = {}
) {
    val look = LocalAppLook.current
    val density = LocalDensity.current
    val reduceMotion = rememberReduceMotion()
    val currentOnSelect by rememberUpdatedState(onSelect)
    val tabs = remember { MainTab.values().toList() }
    var held by remember { mutableStateOf(false) }
    val currentSelected by rememberUpdatedState(selected)
    val currentOnScrub by rememberUpdatedState(onScrub)
    var hovered by remember { mutableStateOf<MainTab?>(null) }
    var fingerX by remember { mutableStateOf(0f) }
    DisposableEffect(Unit) { onDispose { currentOnScrub(null) } }
    val liquid = backdrop != null && liquidGlassActive()
    val iconsLayer = rememberGraphicsLayer()

    val heldAmount by animateFloatAsState(
        targetValue = if (held) 1f else 0f,
        animationSpec = spring(dampingRatio = look.damping, stiffness = Spring.StiffnessMedium),
        label = "tabHeld"
    )

    BoxWithConstraints(modifier = modifier.fillMaxWidth().wrapContentWidth().width(BAR_W)) {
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
                launch { pillX.animateTo(target, spring(dampingRatio = 0.7f, stiffness = 340f)) }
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

        val minX = gapPx
        val maxX = gapPx * 3f + buttonPx * 2f
        val gestureScope = rememberCoroutineScope()

        fun homeOf(index: Int): Float = gapPx * (index + 1) + buttonPx * index

        fun nearest(x: Float): Int = (0..2).minByOrNull { abs(x - (homeOf(it) + buttonPx / 2f)) } ?: 0

        val surface = if (liquid && backdrop != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            Modifier
                .drawBehind {
                    drawOutsideShadow(size.height / 2f, 8.dp.toPx(), Color.Black.copy(alpha = 0.08f))
                }
                .liquidGlass(backdrop, BAR_H / 2)
        } else {
            Modifier.glassSurface(look.radius + 6.dp, true)
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(BAR_H)
                .graphicsLayer {
                    scaleX = 1f + 0.025f * heldAmount
                    scaleY = 1f + 0.05f * heldAmount
                }
                .then(surface)
                .pointerInput(barWidthPx) {
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        held = true

                        // Only the bubble follows the finger. The page changes once, on release,
                        // so sliding stays smooth.
                        fun follow(x: Float) {
                            val target = (x - buttonPx / 2f).coerceIn(minX, maxX)
                            gestureScope.launch {
                                pillX.animateTo(target, spring(dampingRatio = 0.8f, stiffness = 900f))
                            }
                        }

                        var lastX = down.position.x
                        var lastTime = down.uptimeMillis
                        follow(lastX)

                        var lastY = down.position.y
                        var sliding = false
                        var cancelled = false

                        var pressed = true
                        while (pressed) {
                            val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id }
                            if (change == null) {
                                pressed = false
                                cancelled = true
                            } else {
                                pressed = change.pressed
                                // The system takes a touch away by consuming it (a home swipe).
                                if (!pressed && change.isConsumed) cancelled = true
                                lastY = change.position.y
                                if (pressed) {
                                    val dt = (change.uptimeMillis - lastTime).coerceAtLeast(1L)
                                    val speed = abs(change.position.x - lastX) / dt * 1000f / density.density
                                    lastX = change.position.x
                                    lastTime = change.uptimeMillis
                                    follow(lastX)
                                    if (abs(lastX - down.position.x) > viewConfiguration.touchSlop) sliding = true
                                    if (sliding) {
                                        fingerX = lastX
                                        val over = tabs[nearest(lastX)]
                                        if (over != hovered) {
                                            hovered = over
                                            currentOnScrub(over)
                                        }
                                    }
                                    if (!reduceMotion) {
                                        val stretch = (speed * 0.00038f).coerceAtMost(0.28f)
                                        gestureScope.launch { pillScaleX.snapTo(1f + stretch) }
                                        gestureScope.launch { pillScaleY.snapTo(1f - stretch * 0.4f) }
                                    }
                                }
                            }
                        }

                        held = false
                        hovered = null
                        currentOnScrub(null)
                        // A swipe up out of the bar is not a choice of tab.
                        if (down.position.y - lastY > 48.dp.toPx()) cancelled = true
                        val index = if (cancelled) currentSelected.ordinal else nearest(lastX)
                        gestureScope.launch {
                            pillX.animateTo(homeOf(index), spring(dampingRatio = 0.7f, stiffness = 340f))
                        }
                        gestureScope.launch { pillScaleX.animateTo(1f, spring(dampingRatio = 0.5f)) }
                        gestureScope.launch { pillScaleY.animateTo(1f, spring(dampingRatio = 0.5f)) }
                        if (!cancelled) currentOnSelect(tabs[index])
                    }
                }
        ) {
            val pillPlace = Modifier
                .offset { IntOffset(pillX.value.roundToInt(), pillTopPx) }
                .size(BUTTON_W, BUTTON_H)
                .graphicsLayer {
                    scaleX = pillScaleX.value
                    scaleY = pillScaleY.value
                }

            if (!liquid) {
                Box(modifier = pillPlace.pillStyle(look, heldAmount))
            }
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .drawWithContent {
                        if (!liquid) {
                            drawContent()
                        } else {
                            iconsLayer.record { this@drawWithContent.drawContent() }
                            // Cut the icons out under the bubble; the bubble draws them itself.
                            val w = BUTTON_W.toPx() * pillScaleX.value
                            val h = BUTTON_H.toPx() * pillScaleY.value
                            val cx = pillX.value + BUTTON_W.toPx() / 2f
                            val cy = pillTopPx + BUTTON_H.toPx() / 2f
                            val hole = Path().apply {
                                addRoundRect(
                                    RoundRect(
                                        cx - w / 2f, cy - h / 2f, cx + w / 2f, cy + h / 2f,
                                        CornerRadius(h / 2f, h / 2f)
                                    )
                                )
                            }
                            clipPath(hole, clipOp = ClipOp.Difference) { drawLayer(iconsLayer) }
                        }
                    },
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically
            ) {
                tabs.forEach { tab ->
                    TabButton(
                        tab = tab,
                        isSelected = tab == (hovered ?: selected),
                        look = look,
                        sliding = hovered != null,
                        onTap = { currentOnSelect(tab) }
                    )
                }
            }
            if (liquid && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                Box(modifier = pillPlace.liquidBubble(iconsLayer, { pillX.value }, pillTopPx))
            }

            // The name of the tab, floating above the finger.
            val name = hovered
            if (name != null) {
                Box(
                    modifier = Modifier
                        .offset {
                            val x = (fingerX - BUTTON_W.toPx() / 2f).coerceIn(0f, barWidthPx - BUTTON_W.toPx())
                            IntOffset(x.roundToInt(), -44.dp.roundToPx())
                        }
                        .width(BUTTON_W)
                        .clip(RoundedCornerShape(50))
                        .background(look.text)
                        .padding(vertical = 6.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(name.label, color = look.bg.copy(alpha = 1f), fontSize = 12.sp, fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

@Composable
private fun TabButton(tab: MainTab, isSelected: Boolean, look: AppLook, sliding: Boolean, onTap: () -> Unit) {
    val color by animateColorAsState(
        targetValue = if (isSelected) {
            if (look.solid) look.onAccent else look.text
        } else {
            look.text.copy(alpha = 0.55f)
        },
        label = "tabColor"
    )
    val grow by animateFloatAsState(
        targetValue = if (sliding && isSelected) 1.25f else 1f,
        animationSpec = spring(dampingRatio = 0.5f, stiffness = Spring.StiffnessMedium),
        label = "tabGrow"
    )
    // The bar has a fixed height, so its label does not follow the phone's font size.
    val labelSize = with(LocalDensity.current) { 10.dp.toSp() }
    val labelLine = with(LocalDensity.current) { 12.dp.toSp() }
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
        Icon(
            if (!sliding || isSelected) tab.icon else tab.outline,
            contentDescription = null,
            tint = color,
            modifier = Modifier.size(22.dp).graphicsLayer {
                scaleX = grow
                scaleY = grow
            }
        )
        Text(
            text = tab.label,
            color = color,
            fontSize = labelSize,
            lineHeight = labelLine,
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
