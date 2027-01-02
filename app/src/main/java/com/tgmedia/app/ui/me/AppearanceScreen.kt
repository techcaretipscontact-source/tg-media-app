package com.tgmedia.app.ui.me

import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import com.tgmedia.app.ui.components.LocalBarSpace
import com.tgmedia.app.ui.components.glassSurface
import android.os.Build
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.Brush
import com.tgmedia.app.ui.components.BounceSlider
import com.tgmedia.app.ui.components.GlassCard
import com.tgmedia.app.ui.components.SwitchRow
import com.tgmedia.app.ui.components.glassGloss
import com.tgmedia.app.ui.components.plainClickable
import com.tgmedia.app.ui.theme.BOUNCE_NAMES
import com.tgmedia.app.ui.theme.CornerStyle
import com.tgmedia.app.ui.theme.Texture
import com.tgmedia.app.ui.theme.ThemeSettings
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.foundation.background
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.tgmedia.app.ui.components.ColorDot
import com.tgmedia.app.ui.components.RainbowDot
import com.tgmedia.app.ui.components.rubberBand
import com.tgmedia.app.ui.components.ScreenTopBar
import com.tgmedia.app.ui.components.SegmentedControl
import com.tgmedia.app.ui.components.SettingCard
import com.tgmedia.app.ui.theme.ACCENT_CHOICES
import com.tgmedia.app.ui.theme.LocalAppLook
import com.tgmedia.app.ui.theme.SurfaceMode
import com.tgmedia.app.ui.theme.ThemeMode
import com.tgmedia.app.ui.theme.ThemeStore

@Composable
fun AppearanceScreen(onBack: () -> Unit, modifier: Modifier = Modifier) {
    val look = LocalAppLook.current
    val settings by ThemeStore.settings.collectAsState()
    var showPicker by remember { mutableStateOf(false) }
    val isCustomAccent = !ACCENT_CHOICES.contains(settings.accent)

    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp)
    ) {
        Spacer(Modifier.height(8.dp))
        ScreenTopBar(title = "Appearance", onBack = onBack)
        Spacer(Modifier.height(14.dp))

        val glass = settings.surface == SurfaceMode.Glass
        val newPhone = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
        val liquidReason = when {
            !glass -> "Needs Glass surface."
            settings.lite -> "Turn off Lite mode to use this."
            !newPhone -> "Thicker edges on cards. The bending lens needs Android 13+."
            else -> "Thicker glass edges and a bending lens."
        }

        LivePreview()
        Spacer(Modifier.height(10.dp))

        val scroll = rememberScrollState()
        Column(
            modifier = Modifier
                .weight(1f)
                // Cards melt away under the preview instead of being cut off sharply.
                .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
                .drawWithContent {
                    drawContent()
                    val fade = minOf(scroll.value.toFloat(), 24.dp.toPx())
                    if (fade > 0f) {
                        drawRect(
                            brush = Brush.verticalGradient(
                                listOf(Color.Transparent, Color.Black),
                                startY = 0f,
                                endY = fade
                            ),
                            size = Size(size.width, fade),
                            blendMode = BlendMode.DstIn
                        )
                    }
                }
                .rubberBand()
                .verticalScroll(scroll),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            SettingCard {
                Column {
                    Title("Quick style")
                    // -1 when the settings match none of the ready-made styles.
                    val preset = PRESETS.indexOfFirst { it.apply(settings) == settings }
                    SegmentedControl(
                        options = PRESETS.map { it.name },
                        selectedIndex = preset,
                        onSelect = { i -> ThemeStore.update { PRESETS[i].apply(it) } }
                    )
                }
            }
            SettingCard {
                Column {
                    Text("Mode", color = look.text, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                    Spacer(Modifier.height(10.dp))
                    SegmentedControl(
                        options = listOf("Light", "Dark", "AMOLED"),
                        selectedIndex = settings.mode.ordinal,
                        onSelect = { i -> ThemeStore.update { it.copy(mode = ThemeMode.values()[i]) } }
                    )
                }
            }
            SettingCard {
                Column {
                    Text("Accent color", color = look.text, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                    Spacer(Modifier.height(10.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        ACCENT_CHOICES.forEach { argb ->
                            ColorDot(
                                color = Color(argb),
                                selected = settings.accent == argb,
                                onClick = { ThemeStore.update { it.copy(accent = argb) } }
                            )
                        }
                        RainbowDot(selected = isCustomAccent, onClick = { showPicker = true })
                    }
                }
            }
            SettingCard {
                Column {
                    Text("Surface", color = look.text, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                    Spacer(Modifier.height(10.dp))
                    SegmentedControl(
                        options = listOf("Glass", "Solid"),
                        selectedIndex = settings.surface.ordinal,
                        onSelect = { i -> ThemeStore.update { it.copy(surface = SurfaceMode.values()[i]) } }
                    )
                }
            }
            SettingCard(enabled = glass) {
                Column {
                    Title("Texture")
                    SegmentedControl(
                        options = listOf("Realistic", "Natural", "Soft"),
                        selectedIndex = settings.texture.ordinal,
                        enabled = glass,
                        onSelect = { i -> ThemeStore.update { it.copy(texture = Texture.values()[i]) } }
                    )
                    if (!glass) Note("Needs Glass surface.")
                }
            }
            SettingCard {
                Column {
                    Title("Corner radius")
                    SegmentedControl(
                        options = listOf("Sharp", "Medium", "Round"),
                        selectedIndex = settings.corner.ordinal,
                        onSelect = { i -> ThemeStore.update { it.copy(corner = CornerStyle.values()[i]) } }
                    )
                }
            }
            val canLiquid = glass && !settings.lite
            SettingCard(enabled = canLiquid) {
                SwitchRow(
                    title = "Liquid glass",
                    subtitle = liquidReason,
                    checked = settings.liquid && canLiquid,
                    enabled = canLiquid,
                    onChange = { v -> ThemeStore.update { it.copy(liquid = v) } }
                )
            }
            SettingCard(enabled = glass) {
                SwitchRow(
                    title = "Lite mode (no blur)",
                    subtitle = if (glass) "Saves battery by simplifying glass." else "Needs Glass surface.",
                    checked = settings.lite,
                    enabled = glass,
                    onChange = { v -> ThemeStore.update { it.copy(lite = v) } }
                )
            }
            SettingCard {
                Column {
                    SwitchRow(
                        title = "Bounce",
                        subtitle = "Springy press and wobble animations.",
                        checked = settings.bounce,
                        onChange = { v -> ThemeStore.update { it.copy(bounce = v) } }
                    )
                    if (settings.bounce) {
                        Note("Strength: " + BOUNCE_NAMES[settings.bounceLevel.coerceIn(0, 5)])
                        BounceSlider(
                            level = settings.bounceLevel,
                            onChange = { v -> ThemeStore.update { it.copy(bounceLevel = v) } }
                        )
                    }
                }
            }
            SettingCard {
                Box(
                    modifier = Modifier.fillMaxWidth().plainClickable { ThemeStore.update { ThemeSettings() } },
                    contentAlignment = Alignment.Center
                ) {
                    Text("Reset to default", color = look.text, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                }
            }
            Spacer(Modifier.height(24.dp + LocalBarSpace.current))
        }
    }

    if (showPicker) {
        CustomColorDialog(
            initial = Color(settings.accent),
            onDismiss = { showPicker = false },
            onPick = { picked ->
                ThemeStore.update { it.copy(accent = picked.toArgb()) }
                showPicker = false
            }
        )
    }
}

private class Preset(val name: String, val apply: (ThemeSettings) -> ThemeSettings)

private val PRESETS = listOf(
    Preset("Clear") { it.copy(surface = SurfaceMode.Glass, texture = Texture.Realistic, liquid = true, lite = false) },
    Preset("Balanced") { it.copy(surface = SurfaceMode.Glass, texture = Texture.Natural, liquid = true, lite = false) },
    Preset("Performance") {
        it.copy(surface = SurfaceMode.Solid, texture = Texture.Soft, liquid = false, lite = true, bounce = false)
    }
)

@Composable
private fun Title(text: String) {
    Column {
        Text(text, color = LocalAppLook.current.text, fontSize = 14.sp, fontWeight = FontWeight.Medium)
        Spacer(Modifier.height(10.dp))
    }
}

@Composable
private fun Note(text: String) {
    Text(text, color = LocalAppLook.current.textSecondary, fontSize = 12.sp, modifier = Modifier.padding(top = 6.dp))
}

/** A small sample that follows every setting on this page. */
@Composable
private fun LivePreview() {
    val look = LocalAppLook.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(look.radius))
            .background(
                Brush.linearGradient(
                    listOf(look.accent.copy(alpha = 0.55f), look.bg, Color(0xFFC82B52).copy(alpha = 0.45f))
                )
            )
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        GlassCard(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text("Live preview", color = look.text, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .background(look.accent)
                        .glassGloss(999.dp)
                        .padding(horizontal = 16.dp, vertical = 7.dp)
                ) {
                    Text("Play", color = look.onAccent, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                }
            }
        }
        // A small copy of the tab bar.
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .glassSurface(look.radius + 6.dp)
                .padding(6.dp),
            horizontalArrangement = Arrangement.SpaceEvenly
        ) {
            listOf("Home", "Download", "Me").forEachIndexed { i, name ->
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(look.radius))
                        .background(if (i == 0) look.accent.copy(alpha = 0.4f) else Color.Transparent)
                        .padding(horizontal = 18.dp, vertical = 6.dp)
                ) {
                    Text(name, color = look.text, fontSize = 12.sp)
                }
            }
        }
    }
}

@Composable
private fun CustomColorDialog(initial: Color, onDismiss: () -> Unit, onPick: (Color) -> Unit) {
    val hsv = FloatArray(3)
    android.graphics.Color.colorToHSV(initial.toArgb(), hsv)
    var hue by remember { mutableStateOf(hsv[0]) }
    var sat by remember { mutableStateOf(hsv[1]) }
    var value by remember { mutableStateOf(hsv[2]) }
    val preview = Color.hsv(hue, sat, value)

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Custom color") },
        text = {
            Column {
                Box(
                    modifier = Modifier
                        .size(48.dp)
                        .clip(CircleShape)
                        .background(preview)
                )
                Spacer(Modifier.height(12.dp))
                Text("Hue", fontSize = 12.sp)
                Slider(value = hue, onValueChange = { hue = it }, valueRange = 0f..360f)
                Text("Saturation", fontSize = 12.sp)
                Slider(value = sat, onValueChange = { sat = it }, valueRange = 0f..1f)
                Text("Brightness", fontSize = 12.sp)
                Slider(value = value, onValueChange = { value = it }, valueRange = 0.2f..1f)
            }
        },
        confirmButton = {
            TextButton(onClick = { onPick(preview) }) { Text("Apply") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}
