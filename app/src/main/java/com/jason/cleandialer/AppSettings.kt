package com.jason.cleandialer

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

enum class ThemeMode(val label: String) { System("System"), Light("Light"), Dark("Dark") }

enum class FontSizeOption(val label: String, val scale: Float) {
    Small("Small", 0.9f),
    Medium("Medium", 1.0f),
    Large("Large", 1.15f),
    ExtraLarge("Extra Large", 1.3f),
}

enum class IncomingStyle(val label: String) { FullScreen("Full Screen"), Banner("Banner") }

enum class SlideMode(val label: String) {
    Always("Always"),
    OnlyLocked("Show only when locked"),
    Never("Never"),
}

/**
 * User choices from the Display options screen. Values are Compose state, so screens update instantly,
 * and they are saved in SharedPreferences so the call service can read them too.
 */
object AppSettings {

    private var prefs: SharedPreferences? = null

    var liquidGlass by mutableStateOf(true)
        private set
    var themeMode by mutableStateOf(ThemeMode.System)
        private set
    var fontSize by mutableStateOf(FontSizeOption.Medium)
        private set
    var boldText by mutableStateOf(true)
        private set
    var incomingStyle by mutableStateOf(IncomingStyle.FullScreen)
        private set
    var slideMode by mutableStateOf(SlideMode.OnlyLocked)
        private set

    /** Safe to call many times; only the first call loads from disk. */
    fun init(context: Context) {
        if (prefs != null) return
        val p = context.applicationContext.getSharedPreferences("display_options", Context.MODE_PRIVATE)
        prefs = p
        liquidGlass = p.getBoolean("glass", true)
        themeMode = p.getString("theme", null)?.let { runCatching { ThemeMode.valueOf(it) }.getOrNull() } ?: ThemeMode.System
        fontSize = p.getString("font", null)?.let { runCatching { FontSizeOption.valueOf(it) }.getOrNull() } ?: FontSizeOption.Medium
        boldText = p.getBoolean("bold", true)
        incomingStyle = p.getString("incoming", null)?.let { runCatching { IncomingStyle.valueOf(it) }.getOrNull() } ?: IncomingStyle.FullScreen
        slideMode = p.getString("slide", null)?.let { runCatching { SlideMode.valueOf(it) }.getOrNull() } ?: SlideMode.OnlyLocked
    }

    fun updateLiquidGlass(v: Boolean) { liquidGlass = v; prefs?.edit()?.putBoolean("glass", v)?.apply() }
    fun updateThemeMode(v: ThemeMode) { themeMode = v; prefs?.edit()?.putString("theme", v.name)?.apply() }
    fun updateFontSize(v: FontSizeOption) { fontSize = v; prefs?.edit()?.putString("font", v.name)?.apply() }
    fun updateBoldText(v: Boolean) { boldText = v; prefs?.edit()?.putBoolean("bold", v)?.apply() }
    fun updateIncomingStyle(v: IncomingStyle) { incomingStyle = v; prefs?.edit()?.putString("incoming", v.name)?.apply() }
    fun updateSlideMode(v: SlideMode) { slideMode = v; prefs?.edit()?.putString("slide", v.name)?.apply() }
}
