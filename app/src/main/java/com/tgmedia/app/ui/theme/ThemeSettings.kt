package com.tgmedia.app.ui.theme

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class ThemeMode { Light, Dark, Amoled }
enum class SurfaceMode { Glass, Solid }
enum class GlassStyle { IOS, OriginOS, HyperOS }
enum class Texture { Realistic, Natural, Soft }
enum class CornerStyle { Sharp, Medium, Round }

val BOUNCE_NAMES = listOf("Very Low", "Low", "Mid", "High", "Very High", "Max")
val BOUNCE_WOBBLE = floatArrayOf(0.30f, 0.55f, 1.00f, 1.40f, 1.80f, 2.30f)
val BOUNCE_PRESS_SCALE = floatArrayOf(0.98f, 0.96f, 0.93f, 0.90f, 0.87f, 0.82f)
val BOUNCE_OVERSHOOT = floatArrayOf(1.05f, 1.30f, 2.00f, 2.60f, 3.20f, 4.00f)

val ACCENT_CHOICES: List<Int> = listOf(
    0xFF4F8BFF,
    0xFF8B5CF6,
    0xFF14B8A6,
    0xFFF43F78,
    0xFFF59E0B,
    0xFF22C55E
).map { it.toInt() }

data class ThemeSettings(
    val mode: ThemeMode = ThemeMode.Dark,
    val accent: Int = 0xFF4F8BFF.toInt(),
    val surface: SurfaceMode = SurfaceMode.Glass,
    val glassStyle: GlassStyle = GlassStyle.IOS,
    val texture: Texture = Texture.Realistic,
    val corner: CornerStyle = CornerStyle.Medium,
    val glow: Boolean = true,
    val liquid: Boolean = true,
    val lite: Boolean = false,
    val bounce: Boolean = true,
    val bounceLevel: Int = 2
)

/** How strongly springs overshoot: 1 means no overshoot at all. */
fun springDamping(s: ThemeSettings): Float {
    if (!s.bounce) return 1f
    return when (s.bounceLevel) {
        0 -> 0.9f
        1 -> 0.75f
        2 -> 0.6f
        3 -> 0.5f
        4 -> 0.42f
        else -> 0.35f
    }
}

object ThemeStore {
    private const val PREFS = "tg_theme_settings"

    private var prefs: SharedPreferences? = null
    private val _settings = MutableStateFlow(ThemeSettings())
    val settings: StateFlow<ThemeSettings> = _settings.asStateFlow()

    private inline fun <reified T : Enum<T>> enumOf(name: String?, fallback: T): T {
        if (name == null) return fallback
        return enumValues<T>().firstOrNull { it.name == name } ?: fallback
    }

    fun init(context: Context) {
        if (prefs != null) return
        val p = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        prefs = p
        val d = ThemeSettings()
        _settings.value = ThemeSettings(
            mode = enumOf(p.getString("mode", null), d.mode),
            accent = p.getInt("accent", d.accent),
            surface = enumOf(p.getString("surface", null), d.surface),
            glassStyle = enumOf(p.getString("glassStyle", null), d.glassStyle),
            texture = enumOf(p.getString("texture", null), d.texture),
            corner = enumOf(p.getString("corner", null), d.corner),
            glow = p.getBoolean("glow", d.glow),
            liquid = p.getBoolean("liquid", d.liquid),
            lite = p.getBoolean("lite", d.lite),
            bounce = p.getBoolean("bounce", d.bounce),
            bounceLevel = p.getInt("bounceLevel", d.bounceLevel).coerceIn(0, 5)
        )
    }

    fun update(change: (ThemeSettings) -> ThemeSettings) {
        val next = change(_settings.value)
        _settings.value = next
        val p = prefs ?: return
        p.edit()
            .putString("mode", next.mode.name)
            .putInt("accent", next.accent)
            .putString("surface", next.surface.name)
            .putString("glassStyle", next.glassStyle.name)
            .putString("texture", next.texture.name)
            .putString("corner", next.corner.name)
            .putBoolean("glow", next.glow)
            .putBoolean("liquid", next.liquid)
            .putBoolean("lite", next.lite)
            .putBoolean("bounce", next.bounce)
            .putInt("bounceLevel", next.bounceLevel)
            .apply()
    }
}
