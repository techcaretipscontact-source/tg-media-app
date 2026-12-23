package com.tgmedia.app.ui.components

import android.os.SystemClock
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.keyframes
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.tgmedia.app.ui.theme.BOUNCE_OVERSHOOT
import com.tgmedia.app.ui.theme.BOUNCE_PRESS_SCALE
import com.tgmedia.app.ui.theme.LocalAppLook
import kotlin.math.abs
import kotlin.math.hypot
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Card: shrinks, glows, jellies and can be dragged sideways.
 * Row: a plain card or list row. Shrinks and can be dragged sideways.
 * TopBar: glows and can be dragged in any direction.
 * Button: shrinks only.
 */
enum class TouchKind { Card, Row, TopBar, Button, Tile }

/** Lets the innermost pressable claim a touch so the card around it stays still. */
internal object TouchArbiter {
    private var claimedId = -1L
    private var claimedTime = -1L

    fun claim(id: PointerId, time: Long) {
        claimedId = id.value
        claimedTime = time
    }

    fun isClaimed(id: PointerId, time: Long): Boolean = claimedId == id.value && claimedTime == time
}

/** The one soft light that follows the finger. Only a single surface can own it at a time. */
object GlowState {
    var owner by mutableStateOf<Any?>(null)
    var x by mutableFloatStateOf(0f)
    var y by mutableFloatStateOf(0f)
    val alpha = Animatable(0f)

    suspend fun show(key: Any, px: Float, py: Float) {
        if (owner !== key) {
            alpha.snapTo(0f)
        }
        owner = key
        x = px
        y = py
        alpha.animateTo(1f, tween(120))
    }

    fun move(key: Any, px: Float, py: Float) {
        if (owner === key) {
            x = px
            y = py
        }
    }

    suspend fun release(key: Any) {
        if (owner !== key) return
        alpha.animateTo(0f, tween(400))
        if (owner === key) {
            owner = null
        }
    }
}

/** cubic-bezier easing that is allowed to overshoot past 1 (the springy release curve). */
internal class SpringBezier(
    private val x1: Float,
    private val y1: Float,
    private val x2: Float,
    private val y2: Float
) : Easing {
    private fun curve(t: Float, p1: Float, p2: Float): Float {
        val u = 1f - t
        return 3f * u * u * t * p1 + 3f * u * t * t * p2 + t * t * t
    }

    override fun transform(fraction: Float): Float {
        if (fraction <= 0f) return 0f
        if (fraction >= 1f) return 1f
        var lo = 0f
        var hi = 1f
        for (i in 0 until 18) {
            val mid = (lo + hi) / 2f
            if (curve(mid, x1, x2) < fraction) {
                lo = mid
            } else {
                hi = mid
            }
        }
        return curve((lo + hi) / 2f, y1, y2)
    }
}

private val EASE_OUT = CubicBezierEasing(0f, 0f, 0.58f, 1f)
private val JELLY_EASE = CubicBezierEasing(0.33f, 0f, 0.4f, 1f)

private class TouchAnim {
    val sx = Animatable(1f)
    val sy = Animatable(1f)
    val dx = Animatable(0f)
    val dy = Animatable(0f)

    suspend fun pressIn(scale: Float) {
        coroutineScope {
            launch { sx.animateTo(scale, tween(120, easing = EASE_OUT)) }
            launch { sy.animateTo(scale, tween(120, easing = EASE_OUT)) }
        }
    }

    suspend fun springBack(overshoot: Float) {
        val ease = SpringBezier(0.34f, overshoot, 0.5f, 1f)
        coroutineScope {
            launch { sx.animateTo(1f, tween(500, easing = ease)) }
            launch { sy.animateTo(1f, tween(500, easing = ease)) }
        }
    }

    /** After a drag: slide back to the original place and size over 750 ms. */
    suspend fun releaseDrag(overshoot: Float) {
        val ease = SpringBezier(0.34f, overshoot, 0.5f, 1f)
        coroutineScope {
            launch { dx.animateTo(0f, tween(750, easing = ease)) }
            launch { dy.animateTo(0f, tween(750, easing = ease)) }
            launch { sx.animateTo(1f, tween(750, easing = ease)) }
            launch { sy.animateTo(1f, tween(750, easing = ease)) }
        }
    }

    /** One 750 ms wobble after letting go: .94, then 1.045/.955, .975/1.03, 1.01/.994, then 1. */
    suspend fun jelly(w: Float) {
        coroutineScope {
            launch {
                sx.animateTo(
                    1f,
                    keyframes {
                        durationMillis = 750
                        (1f + 0.045f * w) at 225 using JELLY_EASE
                        (1f - 0.025f * w) at 412 using JELLY_EASE
                        (1f + 0.010f * w) at 585 using JELLY_EASE
                    }
                )
            }
            launch {
                sy.animateTo(
                    1f,
                    keyframes {
                        durationMillis = 750
                        (1f - 0.045f * w) at 225 using JELLY_EASE
                        (1f + 0.030f * w) at 412 using JELLY_EASE
                        (1f - 0.006f * w) at 585 using JELLY_EASE
                    }
                )
            }
        }
    }
}

private class PressState {
    var started = false
    var cancelled = false
    var x = 0f
    var y = 0f
}

private class ClickGuard {
    var until = 0L
}

/**
 * Touch feel shared by every touchable thing.
 * - Press: feedback starts 70 ms after the finger lands. If the finger scrolls first, nothing happens.
 *   A quick tap gets feedback at once.
 * - Drag: after 14 dp of sideways movement (any direction for top bars) the element follows the
 *   finger with resistance and springs back on release. Smaller movement is still a tap.
 */
@Composable
internal fun Modifier.touchFeel(
    surface: Modifier,
    kind: TouchKind,
    glowKey: Any?,
    enabled: Boolean,
    tap: (() -> Unit)?
): Modifier {
    val look = LocalAppLook.current
    val density = LocalDensity.current
    val reduceMotion = rememberReduceMotion()
    val scope = rememberCoroutineScope()
    val anim = remember { TouchAnim() }
    val guard = remember { ClickGuard() }
    val currentTap by rememberUpdatedState(tap)

    val settings = look.settings
    val level = settings.bounceLevel.coerceIn(0, 5)
    val bounceOn = settings.bounce && !reduceMotion
    val scales = kind != TouchKind.TopBar && bounceOn
    val pressScale = if (scales) BOUNCE_PRESS_SCALE[level] else 1f
    val overshoot = BOUNCE_OVERSHOOT[level]
    val jelly = (kind == TouchKind.Card || kind == TouchKind.Tile) && bounceOn && !look.solid && settings.liquid
    val glowOn = glowKey != null && !look.solid && settings.glow && !reduceMotion
    val wobble = look.wobble
    val dragCapable = kind != TouchKind.Button && kind != TouchKind.Tile
    val dragBoth = kind == TouchKind.TopBar
    val dragOn = dragCapable && bounceOn
    val gain = 0.28f * look.bounceMul
    val slopPx = with(density) { 8.dp.toPx() }
    val dragSlopPx = with(density) { 14.dp.toPx() }
    val maxX = with(density) { 30.dp.toPx() }
    val maxY = with(density) { 24.dp.toPx() }

    var chain: Modifier = this
        .graphicsLayer {
            translationX = anim.dx.value
            translationY = anim.dy.value
            scaleX = anim.sx.value
            scaleY = anim.sy.value
        }
        .then(surface)

    chain = chain.pointerInput(enabled, pressScale, overshoot, jelly, glowOn, wobble, dragOn, gain) {
        if (!enabled) return@pointerInput
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            val alreadyClaimed = TouchArbiter.isClaimed(down.id, down.uptimeMillis)
            TouchArbiter.claim(down.id, down.uptimeMillis)
            if (alreadyClaimed) {
                // A button inside this surface owns the touch: stay still.
                waitForUpOrCancellation()
                return@awaitEachGesture
            }

            val st = PressState()
            st.x = down.position.x
            st.y = down.position.y
            var rawX = 0f
            var rawY = 0f
            var dragging = false
            var scrollIntent = false
            var upSeen = false
            var childConsumed = false

            val startFeedback: () -> Unit = {
                st.started = true
                scope.launch { anim.pressIn(pressScale) }
                if (glowOn && glowKey != null) {
                    scope.launch { GlowState.show(glowKey, st.x, st.y) }
                }
            }
            val startJob = scope.launch {
                delay(70L)
                if (!st.cancelled && !st.started) {
                    startFeedback()
                }
            }

            val dropFeedback: () -> Unit = {
                st.cancelled = true
                startJob.cancel()
                if (st.started) {
                    scope.launch { anim.springBack(overshoot) }
                    if (glowKey != null) {
                        scope.launch { GlowState.release(glowKey) }
                    }
                }
            }
            val startDrag: () -> Unit = {
                dragging = true
                startJob.cancel()
                val wasStarted = st.started
                st.started = true
                scope.launch { anim.pressIn(1.015f) }
                if (glowOn && glowKey != null && !wasStarted) {
                    scope.launch { GlowState.show(glowKey, st.x, st.y) }
                }
            }

            var finger = true
            while (finger) {
                val event = awaitPointerEvent()
                val change = event.changes.firstOrNull { it.id == down.id }
                if (change == null) {
                    st.cancelled = true
                    finger = false
                } else {
                    st.x = change.position.x
                    st.y = change.position.y
                    val delta = change.positionChange()
                    rawX += delta.x
                    rawY += delta.y
                    if (!change.pressed) {
                        if (change.isConsumed) {
                            childConsumed = true
                        }
                        upSeen = true
                        finger = false
                        if (dragging) {
                            change.consume()
                        }
                    } else if (dragging) {
                        change.consume()
                        val tx = (rawX * gain).coerceIn(-maxX, maxX)
                        val ty = if (dragBoth) (rawY * gain).coerceIn(-maxY, maxY) else 0f
                        scope.launch {
                            anim.dx.snapTo(tx)
                            anim.dy.snapTo(ty)
                        }
                        if (glowOn && glowKey != null) {
                            GlowState.move(glowKey, st.x, st.y)
                        }
                    } else if (!st.cancelled && !scrollIntent) {
                        val ax = abs(rawX)
                        val ay = abs(rawY)
                        val dist = hypot(ax, ay)
                        if (!dragCapable) {
                            if (dist > slopPx) {
                                dropFeedback()
                            }
                        } else if (dragBoth) {
                            if (dist > dragSlopPx) {
                                if (dragOn) startDrag() else dropFeedback()
                            }
                        } else if (ay > slopPx && ay >= ax) {
                            // Mostly vertical: the list is scrolling, so drop the feedback.
                            scrollIntent = true
                            dropFeedback()
                        } else if (ax > dragSlopPx && ax > ay) {
                            if (dragOn) startDrag() else dropFeedback()
                        }
                        if (st.started && !st.cancelled && glowOn && glowKey != null) {
                            GlowState.move(glowKey, st.x, st.y)
                        }
                    }
                }
            }

            startJob.cancel()
            if (dragging) {
                guard.until = SystemClock.uptimeMillis() + 60L
                scope.launch { anim.releaseDrag(overshoot) }
                if (glowKey != null && glowOn) {
                    scope.launch { GlowState.release(glowKey) }
                }
            } else if (!st.cancelled) {
                val wasStarted = st.started
                st.started = true
                scope.launch {
                    if (!wasStarted) {
                        anim.pressIn(pressScale)
                    }
                    if (jelly) {
                        anim.jelly(wobble)
                    } else {
                        anim.springBack(overshoot)
                    }
                }
                if (glowKey != null && glowOn) {
                    scope.launch {
                        if (!wasStarted) {
                            GlowState.show(glowKey, st.x, st.y)
                        }
                        GlowState.release(glowKey)
                    }
                }
            }

            // Cards, rows and bars handle the tap here so a slightly shaky finger (up to 14 dp)
            // still counts as a tap.
            if (dragCapable && upSeen && !dragging && !scrollIntent && !childConsumed) {
                val total = hypot(rawX, rawY)
                if (total <= dragSlopPx && SystemClock.uptimeMillis() >= guard.until) {
                    currentTap?.invoke()
                }
            }
        }
    }

    if (tap != null) {
        if (dragCapable) {
            chain = chain.semantics(mergeDescendants = true) {
                role = Role.Button
                onClick(label = null) {
                    currentTap?.invoke()
                    true
                }
            }
        } else {
            chain = chain.clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                enabled = enabled
            ) {
                currentTap?.invoke()
            }
        }
    }
    return chain
}

/** A glass surface that reacts to touch: shrinks, glows, jellies and can be dragged like the demo. */
@Composable
fun Modifier.glassPressable(
    cornerRadius: Dp,
    kind: TouchKind = TouchKind.Card,
    enabled: Boolean = true,
    onClick: (() -> Unit)? = null,
    elevated: Boolean = true,
    // Draws this instead of the normal glass, for example the Liquid Glass lens.
    lens: Modifier? = null
): Modifier {
    val glowKey = remember { Any() }
    val surface = lens ?: Modifier.glassSurfaceGlow(cornerRadius, elevated, glowKey)
    return this.touchFeel(
        surface = surface,
        kind = kind,
        glowKey = glowKey,
        enabled = enabled,
        tap = onClick
    )
}

/** Makes a button-like element shrink a little while pressed and spring back, with a click action. */
@Composable
fun Modifier.pressable(enabled: Boolean = true, onClick: () -> Unit): Modifier =
    this.touchFeel(
        surface = Modifier,
        kind = TouchKind.Button,
        glowKey = null,
        enabled = enabled,
        tap = onClick
    )

/** Same for a plain card or list row: it also follows a sideways drag and springs back. */
@Composable
fun Modifier.pressableCard(enabled: Boolean = true, onClick: () -> Unit): Modifier =
    this.touchFeel(
        surface = Modifier,
        kind = TouchKind.Row,
        glowKey = null,
        enabled = enabled,
        tap = onClick
    )
