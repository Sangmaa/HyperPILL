package com.karin.hyperpill.ui

import android.content.Context
import android.content.SharedPreferences
import com.karin.hyperpill.hook.ConfigManager
import top.yukonga.miuix.kmp.theme.ColorSchemeMode

/**
 * UI-side settings.
 *
 * Theme and accent only affect this app process, so they live in the app's own preferences.
 * Log level and the island switch are read by the hooks running inside the Bluetooth and SystemUI
 * processes; those hooks read them with getRemotePreferences(ConfigManager.PREFS_NAME), which
 * LSPosed backs with this app's own shared_prefs file. Writing the same file here therefore
 * reaches the hooks directly, without depending on the optional XposedService binding.
 */
object AppSettings {
    const val PREFS_NAME = "hyperpill_ui"
    private const val KEY_THEME = "theme_mode"
    private const val KEY_ACCENT = "accent_mode"

    @Volatile
    private var appContext: Context? = null

    fun attach(context: Context) {
        appContext = context.applicationContext
    }

    private fun prefs(context: Context): SharedPreferences =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun themeMode(context: Context): ColorSchemeMode =
        when (prefs(context).getInt(KEY_THEME, ColorSchemeMode.System.ordinal)) {
            ColorSchemeMode.Light.ordinal -> ColorSchemeMode.Light
            ColorSchemeMode.Dark.ordinal -> ColorSchemeMode.Dark
            else -> ColorSchemeMode.System
        }

    fun setThemeMode(context: Context, mode: ColorSchemeMode) {
        prefs(context).edit().putInt(KEY_THEME, mode.ordinal).apply()
    }

    fun accentMode(context: Context): Int = prefs(context).getInt(KEY_ACCENT, 0)

    fun setAccentMode(context: Context, mode: Int) {
        prefs(context).edit().putInt(KEY_ACCENT, mode).apply()
    }

    fun logLevel(context: Context): Int =
        hookPrefs(context).getInt(ConfigManager.PREF_KEY_LOG_LEVEL, ConfigManager.LOG_LEVEL_BASIC)

    fun setLogLevel(context: Context, level: Int) {
        hookPrefs(context).edit().putInt(ConfigManager.PREF_KEY_LOG_LEVEL, level).commit()
    }

    fun islandEnabled(context: Context): Boolean =
        hookPrefs(context).getBoolean(ConfigManager.PREF_KEY_ISLAND_ENABLED, true)

    fun setIslandEnabled(context: Context, enabled: Boolean) {
        hookPrefs(context).edit().putBoolean(ConfigManager.PREF_KEY_ISLAND_ENABLED, enabled).commit()
    }

    fun yieldToOfficialApp(context: Context): Boolean =
        hookPrefs(context).getBoolean(ConfigManager.PREF_KEY_YIELD_TO_OFFICIAL_APP, false)

    fun setYieldToOfficialApp(context: Context, enabled: Boolean) {
        hookPrefs(context).edit().putBoolean(ConfigManager.PREF_KEY_YIELD_TO_OFFICIAL_APP, enabled).commit()
    }

    /**
     * Same file the hooks open through getRemotePreferences(). commit() rather than apply()
     * so the value is on disk before the hooked process is told about the change.
     */
    private fun hookPrefs(context: Context): SharedPreferences =
        context.getSharedPreferences(ConfigManager.PREFS_NAME, Context.MODE_PRIVATE)
}
