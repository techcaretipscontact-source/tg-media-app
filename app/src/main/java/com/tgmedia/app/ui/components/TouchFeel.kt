package com.tgmedia.app.ui.components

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
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.tgmedia.app.ui.theme.BOUNCE_OVERSHOOT
import com.tgmedia.app.ui.theme.BOUNCE_PRESS_SCALE
import com.tgmedia.app.ui.theme.LocalAppLook
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Card: shrinks, glows and jellies. TopBar: glows only. Button: shrinks only. */
enum class TouchKind { Card, TopBar, Button }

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
private class SpringBezier(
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

/**
 * Press feedback shared by every touchable thing.
 * Feedback starts 70 ms after the finger lands; if the finger moves more than 8 dp before
 * that it is treated as a scroll and nothing happens. A quick tap gets feedback at once.
 */
@Composable
internal fun Modifier.touchFeel(
    surface: Modifier,
    kind: TouchKind,
    glowKey: Any?,
    enabled: Boolean,
    onClick: (() -> Unit)?
): Modifier {
    val look = LocalAppLook.current
    val density = LocalDensity.current
    val reduceMotion = rememberReduceMotion()
    val scope = rememberCoroutineScope()
    val anim = remember { TouchAnim() }
    val currentOnClick by rememberUpdatedState(onClick)

    val settings = look.settings
    val level = settings.bounceLevel.coerceIn(0, 5)
    val bounceOn = settings.bounce && !reduceMotion
    val scales = kind != TouchKind.TopBar && bounceOn
    val pressScale = if (scales) BOUNCE_PRESS_SCALE[level] else 1f
    val overshoot = BOUNCE_OVERSHOOT[level]
    val jelly = kind == TouchKind.Card && bounceOn && !look.solid && settings.liquid
    val glowOn = glowKey != null && !look.solid && settings.glow && !reduceMotion
    val wobble = look.wobble
    val slopPx = with(density) { 8.dp.toPx() }

    var chain: Modifier = this
        .graphicsLayer {
            scaleX = anim.sx.value
            scaleY = anim.sy.value
        }
        .then(surface)

    chain = chain.pointerInput(enabled, pressScale, overshoot, jelly, glowOn, wobble) {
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
            val startPos = down.position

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
                    if (!change.pressed) {
                        finger = false
                    } else if (!st.cancelled) {
                        val moved = (change.position - startPos).getDistance()
                        if (moved > slopPx) {
                            // The finger is scrolling or dragging: drop the feedback.
                            st.cancelled = true
                            startJob.cancel()
                            if (st.started) {
                                scope.launch { anim.springBack(overshoot) }
                                if (glowKey != null) {
                                    scope.launch { GlowState.release(glowKey) }
                                }
                            }
                        } else if (st.started && glowOn && glowKey != null) {
                            GlowState.move(glowKey, st.x, st.y)
                        }
                    }
                }
            }

            startJob.cancel()
            if (!st.cancelled) {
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
        }
    }

    if (onClick != null) {
        chain = chain.clickable(
            interactionSource = remember { MutableInteractionSource() },
            indication = null,
            enabled = enabled
        ) {
            currentOnClick?.invoke()
        }
    }
    return chain
}

/** A glass surface that reacts to touch: shrinks, glows and jellies like the demo. */
@Composable
fun Modifier.glassPressable(
    cornerRadius: Dp,
    kind: TouchKind = TouchKind.Card,
    enabled: Boolean = true,
    onClick: (() -> Unit)? = null,
    elevated: Boolean = true
): Modifier {
    val glowKey = remember { Any() }
    val surface = Modifier.glassSurfaceGlow(cornerRadius, elevated, glowKey)
    return this.touchFeel(
        surface = surface,
        kind = kind,
        glowKey = glowKey,
        enabled = enabled,
        onClick = onClick
    )
}

/** Makes any element shrink a little while pressed and spring back, with a click action. */
@Composable
fun Modifier.pressable(enabled: Boolean = true, onClick: () -> Unit): Modifier =
    this.touchFeel(
        surface = Modifier,
        kind = TouchKind.Button,
        glowKey = null,
        enabled = enabled,
        onClick = onClick
    )
