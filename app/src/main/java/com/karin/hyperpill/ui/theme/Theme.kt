package com.karin.hyperpill.ui.theme

import android.content.res.Configuration
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalConfiguration
import top.yukonga.miuix.kmp.theme.ColorSchemeMode
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.theme.ThemeController

/**
 * Accent mode 0 keeps the fixed HyperOS palette, accent mode 1 derives the palette
 * from the wallpaper (Monet). The two are kept as separate axes so switching between
 * light/dark does not lose the Monet choice.
 */
const val ACCENT_DEFAULT = 0
const val ACCENT_MONET = 1

@Composable
fun HyperPILLTheme(
    colorSchemeMode: ColorSchemeMode = ColorSchemeMode.System,
    accentMode: Int = ACCENT_DEFAULT,
    content: @Composable () -> Unit
) {
    val actualMode = when (accentMode) {
        ACCENT_MONET -> when (colorSchemeMode) {
            ColorSchemeMode.Light -> ColorSchemeMode.MonetLight
            ColorSchemeMode.Dark -> ColorSchemeMode.MonetDark
            else -> ColorSchemeMode.MonetSystem
        }
        else -> colorSchemeMode
    }
    val controller = remember(actualMode) { ThemeController(actualMode) }

    when (actualMode) {
        ColorSchemeMode.Light, ColorSchemeMode.Dark -> {
            val nightMode = if (actualMode == ColorSchemeMode.Dark)
                Configuration.UI_MODE_NIGHT_YES else Configuration.UI_MODE_NIGHT_NO
            val currentConfig = LocalConfiguration.current
            val overrideConfig = remember(currentConfig, nightMode) {
                Configuration(currentConfig).apply {
                    uiMode = (uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or nightMode
                }
            }
            CompositionLocalProvider(LocalConfiguration provides overrideConfig) {
                MiuixTheme(controller = controller, content = content)
            }
        }
        else -> {
            MiuixTheme(controller = controller, content = content)
        }
    }
}
