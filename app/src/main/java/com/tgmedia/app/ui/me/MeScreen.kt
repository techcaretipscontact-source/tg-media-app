package com.tgmedia.app.ui.me

import com.tgmedia.app.ui.components.glassChip
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.tgmedia.app.config.AdminToolsCard
import com.tgmedia.app.telegram.TelegramAuth
import com.tgmedia.app.ui.components.BounceSlider
import com.tgmedia.app.ui.components.GlassCard
import com.tgmedia.app.ui.components.GlassIconButton
import com.tgmedia.app.ui.components.RadioOption
import com.tgmedia.app.ui.components.SegmentedControl
import com.tgmedia.app.ui.components.SettingCard
import com.tgmedia.app.ui.components.SwitchRow
import com.tgmedia.app.ui.components.plainClickable
import com.tgmedia.app.ui.components.rubberBand
import com.tgmedia.app.ui.theme.BOUNCE_NAMES
import com.tgmedia.app.ui.theme.CornerStyle
import com.tgmedia.app.ui.theme.GlassStyle
import com.tgmedia.app.ui.theme.LocalAppLook
import com.tgmedia.app.ui.theme.SurfaceMode
import com.tgmedia.app.ui.theme.Texture
import com.tgmedia.app.ui.theme.ThemeStore
import org.drinkless.tdlib.TdApi

@Composable
fun MeScreen(
    onOpenAppearance: () -> Unit,
    modifier: Modifier = Modifier,
    onOpenAdminVideos: () -> Unit = {},
    onOpenFinder: () -> Unit = {}
) {
    val look = LocalAppLook.current
    val settings by ThemeStore.settings.collectAsState()
    var more by remember { mutableStateOf(false) }
    var userName by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(Unit) {
        TelegramAuth.request(TdApi.GetMe()) { r ->
            if (r is TdApi.User) {
                userName = (r.firstName + " " + r.lastName).trim()
            }
        }
    }

    val chevron by animateFloatAsState(
        targetValue = if (more) 90f else 0f,
        animationSpec = spring(dampingRatio = look.damping, stiffness = Spring.StiffnessMedium),
        label = "chevron"
    )
    val glassOnly = settings.surface == SurfaceMode.Glass

    Column(
        modifier = modifier
            .fillMaxSize()
            .rubberBand()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
            horizontalArrangement = Arrangement.End
        ) {
            GlassIconButton(onClick = onOpenAppearance) {
                Icon(Icons.Filled.Settings, contentDescription = "Appearance", tint = look.text)
            }
        }
        Spacer(Modifier.height(12.dp))

        GlassCard(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier.padding(16.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                val initial = (userName?.firstOrNull() ?: 'A').uppercaseChar().toString()
                Box(
                    modifier = Modifier
                        .size(56.dp)
                        .clip(CircleShape)
                        .background(
                            Brush.linearGradient(listOf(look.accent, look.accent.copy(alpha = 0.6f)))
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    Text(initial, color = look.onAccent, fontSize = 22.sp, fontWeight = FontWeight.Bold)
                }
                Spacer(Modifier.width(14.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = userName?.ifBlank { "Account" } ?: "Account",
                        color = look.text,
                        fontSize = 17.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text("Signed in", color = look.textSecondary, fontSize = 12.sp)
                }
                Spacer(Modifier.width(10.dp))
                Box(
                    modifier = Modifier
                        .height(40.dp)
                        .plainClickable { TelegramAuth.logout() }
                        .clip(CircleShape)
                        .glassChip(999.dp, look.text.copy(alpha = 0.12f))
                        .padding(horizontal = 16.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text("Log out", color = look.text, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                }
            }
        }

        Spacer(Modifier.height(12.dp))
        AdminToolsCard(onOpenVideos = onOpenAdminVideos, onOpenFinder = onOpenFinder)

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .plainClickable { more = !more }
                .padding(vertical = 16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("More settings", color = look.textSecondary, fontSize = 13.sp)
            Icon(
                Icons.AutoMirrored.Filled.KeyboardArrowRight,
                contentDescription = null,
                tint = look.textSecondary,
                modifier = Modifier.graphicsLayer { rotationZ = chevron }
            )
        }

        AnimatedVisibility(
            visible = more,
            enter = expandVertically(tween(500, easing = CubicBezierEasing(0.3f, 0.9f, 0.3f, 1f))) + fadeIn(tween(500)),
            exit = shrinkVertically(tween(400)) + fadeOut(tween(300))
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                SettingCard(enabled = glassOnly) {
                    Column {
                        Text("Glass style", color = look.text, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                        Spacer(Modifier.height(10.dp))
                        SegmentedControl(
                            options = listOf("iOS", "OriginOS", "HyperOS"),
                            selectedIndex = settings.glassStyle.ordinal,
                            enabled = glassOnly,
                            onSelect = { i -> ThemeStore.update { it.copy(glassStyle = GlassStyle.values()[i]) } }
                        )
                    }
                }
                SettingCard(enabled = glassOnly) {
                    Column {
                        Text("Texture", color = look.text, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                        val names = listOf("Realistic", "Natural", "Soft")
                        Texture.values().forEachIndexed { i, t ->
                            RadioOption(
                                label = names[i],
                                selected = settings.texture == t,
                                enabled = glassOnly,
                                onClick = { ThemeStore.update { it.copy(texture = t) } }
                            )
                        }
                    }
                }
                SettingCard {
                    Column {
                        Text("Corner radius", color = look.text, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                        Spacer(Modifier.height(10.dp))
                        SegmentedControl(
                            options = listOf("Sharp", "Medium", "Round"),
                            selectedIndex = settings.corner.ordinal,
                            onSelect = { i -> ThemeStore.update { it.copy(corner = CornerStyle.values()[i]) } }
                        )
                    }
                }
                SettingCard(enabled = glassOnly) {
                    SwitchRow(
                        title = "Glow on touch",
                        subtitle = "Soft light follows your finger on glass.",
                        checked = settings.glow,
                        enabled = glassOnly,
                        onChange = { v -> ThemeStore.update { it.copy(glow = v) } }
                    )
                }
                SettingCard(enabled = glassOnly) {
                    SwitchRow(
                        title = "Liquid glass",
                        subtitle = "Thicker glass edges and a jelly release.",
                        checked = settings.liquid,
                        enabled = glassOnly,
                        onChange = { v -> ThemeStore.update { it.copy(liquid = v) } }
                    )
                }
                SettingCard(enabled = glassOnly) {
                    SwitchRow(
                        title = "Lite mode (no blur)",
                        subtitle = "Saves battery by simplifying glass.",
                        checked = settings.lite,
                        enabled = glassOnly,
                        onChange = { v -> ThemeStore.update { it.copy(lite = v) } }
                    )
                }
                SettingCard {
                    SwitchRow(
                        title = "Bounce",
                        subtitle = "Springy press and wobble animations.",
                        checked = settings.bounce,
                        onChange = { v -> ThemeStore.update { it.copy(bounce = v) } }
                    )
                }
                AnimatedVisibility(
                    visible = settings.bounce,
                    enter = expandVertically(tween(300)) + fadeIn(tween(300)),
                    exit = shrinkVertically(tween(250)) + fadeOut(tween(200))
                ) {
                    SettingCard {
                        Column {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    "Bounce control",
                                    color = look.text,
                                    fontSize = 15.sp,
                                    fontWeight = FontWeight.Medium,
                                    modifier = Modifier.weight(1f)
                                )
                                Text(
                                    BOUNCE_NAMES[settings.bounceLevel.coerceIn(0, 5)],
                                    color = look.accent,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                            Spacer(Modifier.height(6.dp))
                            BounceSlider(
                                level = settings.bounceLevel,
                                onChange = { v -> ThemeStore.update { it.copy(bounceLevel = v) } }
                            )
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text("Very Low", color = look.textSecondary, fontSize = 11.sp)
                                Text("Max", color = look.textSecondary, fontSize = 11.sp)
                            }
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(24.dp))
    }
}
