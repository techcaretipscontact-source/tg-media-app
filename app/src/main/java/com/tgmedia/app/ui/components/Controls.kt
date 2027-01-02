package com.tgmedia.app.ui.components

import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.runtime.staticCompositionLocalOf
import android.provider.Settings
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.scale
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.tgmedia.app.ui.theme.LocalAppLook
import kotlin.math.roundToInt

/** Clickable without the default grey ripple. */
@Composable
fun Modifier.plainClickable(enabled: Boolean = true, onClick: () -> Unit): Modifier =
    this.pressable(enabled = enabled, onClick = onClick)

/** True when the system animation scale is turned off. */
@Composable
fun rememberReduceMotion(): Boolean {
    val context = LocalContext.current
    return remember {
        Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
    }
}

@Composable
fun GlassIconButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    size: Dp = 44.dp,
    content: @Composable () -> Unit
) {
    Box(
        modifier = modifier
            .size(size)
            .plainClickable(onClick = onClick)
            .glassSurface(size / 2),
        contentAlignment = Alignment.Center
    ) {
        content()
    }
}

@Composable
fun ScreenTopBar(title: String, onBack: (() -> Unit)?, modifier: Modifier = Modifier) {
    val look = LocalAppLook.current
    Row(
        modifier = modifier
            .fillMaxWidth()
            .glassPressable(look.radius + 4.dp, TouchKind.TopBar)
            .padding(horizontal = 6.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (onBack != null) {
            Box(
                modifier = Modifier.size(48.dp).plainClickable(onClick = onBack),
                contentAlignment = Alignment.Center
            ) {
                Box(
                    modifier = Modifier.size(38.dp).clip(CircleShape).glassChip(19.dp, look.text.copy(alpha = 0.12f)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", tint = look.text)
                }
            }
            Spacer(Modifier.width(6.dp))
        } else {
            Spacer(Modifier.width(12.dp))
            Spacer(Modifier.height(48.dp))
        }
        Text(
            text = title,
            color = look.text,
            fontSize = 18.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.weight(1f)
        )
    }
}

/** Room a page leaves at its end, for pages that scroll underneath the tab bar. */
val LocalBarSpace = staticCompositionLocalOf { 0.dp }

/** Card with the standard inner padding used by the settings screens. */
@Composable
fun SettingCard(
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    content: @Composable () -> Unit
) {
    val look = LocalAppLook.current
    Box(
        modifier = modifier
            .fillMaxWidth()
            .alpha(if (enabled) 1f else 0.4f)
            .glassPressable(look.radius, TouchKind.Card, enabled = enabled)
            .padding(14.dp)
    ) {
        content()
    }
}

@Composable
fun SegmentedControl(
    options: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true
) {
    val look = LocalAppLook.current
    val outer = RoundedCornerShape((look.radius - 4.dp).coerceAtLeast(8.dp))
    val inner = RoundedCornerShape((look.radius - 6.dp).coerceAtLeast(6.dp))
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(outer)
            .background(look.text.copy(alpha = 0.08f))
            .padding(3.dp),
        horizontalArrangement = Arrangement.spacedBy(3.dp)
    ) {
        options.forEachIndexed { index, label ->
            val selected = index == selectedIndex
            Box(
                modifier = Modifier
                    .weight(1f)
                    .height(40.dp)
                    .plainClickable(enabled = enabled) { onSelect(index) }
                    .clip(inner)
                    .background(if (selected) look.accent else Color.Transparent)
                    .then(if (selected) Modifier.glassGloss(look.radius - 6.dp) else Modifier),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = label,
                    color = if (selected) look.onAccent else look.textSecondary,
                    fontSize = 14.sp,
                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal
                )
            }
        }
    }
}

@Composable
fun SpringSwitch(checked: Boolean, modifier: Modifier = Modifier) {
    val look = LocalAppLook.current
    val knobX by animateDpAsState(
        targetValue = if (checked) 23.dp else 3.dp,
        animationSpec = spring(dampingRatio = look.damping, stiffness = Spring.StiffnessMediumLow),
        label = "switch"
    )
    Box(
        modifier = modifier
            .size(width = 48.dp, height = 28.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(if (checked) look.accent else look.text.copy(alpha = 0.25f))
    ) {
        Box(
            modifier = Modifier
                .offset(x = knobX, y = 3.dp)
                .size(22.dp)
                .clip(CircleShape)
                .background(Color.White)
        )
    }
}

@Composable
fun SwitchRow(
    title: String,
    checked: Boolean,
    onChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    enabled: Boolean = true
) {
    val look = LocalAppLook.current
    Row(
        modifier = modifier
            .fillMaxWidth()
            .plainClickable(enabled = enabled) { onChange(!checked) }
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(title, color = look.text, fontSize = 14.sp, fontWeight = FontWeight.Medium)
            if (subtitle != null) {
                Text(subtitle, color = look.textSecondary, fontSize = 12.sp)
            }
        }
        Spacer(Modifier.width(12.dp))
        SpringSwitch(checked)
    }
}

@Composable
fun RadioOption(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true
) {
    val look = LocalAppLook.current
    val dot by animateFloatAsState(
        targetValue = if (selected) 1f else 0f,
        animationSpec = spring(dampingRatio = look.damping, stiffness = Spring.StiffnessMedium),
        label = "radio"
    )
    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(44.dp)
            .plainClickable(enabled = enabled, onClick = onClick),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(22.dp)
                .border(2.dp, if (selected) look.accent else look.text.copy(alpha = 0.4f), CircleShape),
            contentAlignment = Alignment.Center
        ) {
            Box(
                modifier = Modifier
                    .size(10.dp)
                    .scale(dot)
                    .clip(CircleShape)
                    .background(look.accent)
            )
        }
        Spacer(Modifier.width(12.dp))
        Text(label, color = look.text, fontSize = 14.sp)
    }
}

private fun stepFor(x: Float, knob: Float, usable: Float): Int =
    (((x - knob / 2f) / usable) * 5f).roundToInt().coerceIn(0, 5)

/** Six-step slider. Level 0..5. */
@Composable
fun BounceSlider(level: Int, onChange: (Int) -> Unit, modifier: Modifier = Modifier) {
    val look = LocalAppLook.current
    val density = LocalDensity.current
    val currentOnChange by rememberUpdatedState(onChange)

    BoxWithConstraints(modifier = modifier.fillMaxWidth().height(40.dp)) {
        val widthPx = with(density) { maxWidth.toPx() }
        val knobPx = with(density) { 24.dp.toPx() }
        val usable = (widthPx - knobPx).coerceAtLeast(1f)
        val fraction = level / 5f

        Box(
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(widthPx) {
                    awaitEachGesture {
                        val down = awaitFirstDown()
                        TouchArbiter.claim(down.id, down.uptimeMillis)
                        currentOnChange(stepFor(down.position.x, knobPx, usable))
                        var pressed = true
                        while (pressed) {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull()
                            if (change == null) {
                                pressed = false
                            } else {
                                pressed = change.pressed
                                if (pressed) {
                                    currentOnChange(stepFor(change.position.x, knobPx, usable))
                                }
                            }
                        }
                    }
                }
        ) {
            Box(
                modifier = Modifier
                    .align(Alignment.CenterStart)
                    .fillMaxWidth()
                    .height(6.dp)
                    .clip(CircleShape)
                    .background(look.text.copy(alpha = 0.2f))
            )
            Box(
                modifier = Modifier
                    .align(Alignment.CenterStart)
                    .width(with(density) { (usable * fraction + knobPx / 2f).toDp() })
                    .height(6.dp)
                    .clip(CircleShape)
                    .background(look.accent)
            )
            Box(
                modifier = Modifier
                    .align(Alignment.CenterStart)
                    .offset { IntOffset((usable * fraction).roundToInt(), 0) }
                    .size(24.dp)
                    .drawBehind { drawCircle(Color.Black.copy(alpha = 0.25f), radius = size.minDimension / 2f + 1.dp.toPx(), center = center.copy(y = center.y + 1.5.dp.toPx())) }
                    .clip(CircleShape)
                    .background(Color.White)
            )
        }
    }
}

@Composable
fun ColorDot(color: Color, selected: Boolean, onClick: () -> Unit) {
    val look = LocalAppLook.current
    Box(
        modifier = Modifier.size(40.dp).plainClickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .size(36.dp)
                .then(if (selected) Modifier.border(2.dp, look.text, CircleShape) else Modifier),
            contentAlignment = Alignment.Center
        ) {
            Box(
                modifier = Modifier
                    .size(if (selected) 28.dp else 32.dp)
                    .clip(CircleShape)
                    .background(color)
            )
        }
    }
}

@Composable
fun RainbowDot(selected: Boolean, onClick: () -> Unit) {
    val look = LocalAppLook.current
    val rainbow = Brush.sweepGradient(
        listOf(Color.Red, Color.Yellow, Color.Green, Color.Cyan, Color.Blue, Color.Magenta, Color.Red)
    )
    Box(
        modifier = Modifier.size(40.dp).plainClickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .size(36.dp)
                .then(if (selected) Modifier.border(2.dp, look.text, CircleShape) else Modifier),
            contentAlignment = Alignment.Center
        ) {
            Box(
                modifier = Modifier
                    .size(if (selected) 28.dp else 32.dp)
                    .clip(CircleShape)
                    .background(brush = rainbow)
            )
        }
    }
}

/** What a page shows when it has nothing to list, or something went wrong. */
@Composable
fun EmptyState(
    icon: ImageVector,
    message: String,
    modifier: Modifier = Modifier,
    action: String? = null,
    onAction: () -> Unit = {}
) {
    val look = LocalAppLook.current
    Column(
        modifier = modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 32.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Icon(icon, contentDescription = null, tint = look.textSecondary, modifier = Modifier.size(48.dp))
        Spacer(Modifier.height(12.dp))
        Text(message, color = look.textSecondary, fontSize = 14.sp, textAlign = TextAlign.Center)
        if (action != null) {
            Spacer(Modifier.height(16.dp))
            Box(
                modifier = Modifier
                    .plainClickable(onClick = onAction)
                    .clip(CircleShape)
                    .background(look.accent)
                    .glassGloss(999.dp)
                    .padding(horizontal = 24.dp, vertical = 10.dp)
            ) {
                Text(action, color = look.onAccent, fontSize = 14.sp, fontWeight = FontWeight.Bold)
            }
        }
    }
}
