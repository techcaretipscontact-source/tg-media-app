package com.tgmedia.app.ui.me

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
            .rubberBand()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp)
    ) {
        Spacer(Modifier.height(8.dp))
        ScreenTopBar(title = "Appearance", onBack = onBack)
        Spacer(Modifier.height(14.dp))

        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            SettingCard {
                Column {
                    Text("Mode", color = look.text, fontSize = 15.sp, fontWeight = FontWeight.Medium)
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
                    Text("Accent color", color = look.text, fontSize = 15.sp, fontWeight = FontWeight.Medium)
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
                    Text("Surface", color = look.text, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                    Spacer(Modifier.height(10.dp))
                    SegmentedControl(
                        options = listOf("Glass", "Solid"),
                        selectedIndex = settings.surface.ordinal,
                        onSelect = { i -> ThemeStore.update { it.copy(surface = SurfaceMode.values()[i]) } }
                    )
                }
            }
        }
        Spacer(Modifier.height(24.dp))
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
