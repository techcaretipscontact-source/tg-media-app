package com.tgmedia.app.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.unit.Velocity
import com.tgmedia.app.ui.theme.BOUNCE_OVERSHOOT
import com.tgmedia.app.ui.theme.LocalAppLook
import kotlinx.coroutines.launch

private class RubberHolder {
    var raw = 0f
}

/**
 * Elastic edge for scroll lists. Pulling down at the very top or up at the very bottom moves the
 * whole list by 34 percent of the pull, and it springs back over 700 ms when released.
 * It never takes scrolling away: it only uses the part of a drag the list could not scroll.
 */
@Composable
fun Modifier.rubberBand(): Modifier {
    val look = LocalAppLook.current
    val reduceMotion = rememberReduceMotion()
    val enabled = look.settings.bounce && !reduceMotion
    val overshoot = BOUNCE_OVERSHOOT[look.settings.bounceLevel.coerceIn(0, 5)]
    val scope = rememberCoroutineScope()
    val offset = remember { Animatable(0f) }
    val holder = remember { RubberHolder() }

    val connection = remember(enabled, overshoot) {
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                if (!enabled || source != NestedScrollSource.UserInput) return Offset.Zero
                val r = holder.raw
                if (r != 0f && available.y != 0f && (r > 0f) != (available.y > 0f)) {
                    // The finger is coming back: unwind the stretch before the list scrolls.
                    val newRaw = r + available.y
                    val crossed = newRaw == 0f || (newRaw > 0f) != (r > 0f)
                    val used = if (crossed) -r else available.y
                    holder.raw = if (crossed) 0f else newRaw
                    val target = holder.raw * 0.34f
                    scope.launch { offset.snapTo(target) }
                    return Offset(0f, used)
                }
                return Offset.Zero
            }

            override fun onPostScroll(
                consumed: Offset,
                available: Offset,
                source: NestedScrollSource
            ): Offset {
                if (!enabled || source != NestedScrollSource.UserInput || available.y == 0f) {
                    return Offset.Zero
                }
                holder.raw += available.y
                val target = holder.raw * 0.34f
                scope.launch { offset.snapTo(target) }
                return Offset(0f, available.y)
            }

            override suspend fun onPreFling(available: Velocity): Velocity {
                if (holder.raw == 0f) return Velocity.Zero
                holder.raw = 0f
                scope.launch {
                    offset.animateTo(0f, tween(700, easing = SpringBezier(0.34f, overshoot, 0.5f, 1f)))
                }
                return available
            }
        }
    }

    return this
        .nestedScroll(connection)
        .graphicsLayer { translationY = offset.value }
}
