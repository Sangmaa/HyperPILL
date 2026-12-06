package com.karin.hyperpill.ui.pages

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.karin.hyperpill.R
import com.karin.hyperpill.ui.AppSettings
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.MiuixScrollBehavior
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.SmallTopAppBar
import top.yukonga.miuix.kmp.basic.rememberTopAppBarState
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.extended.Back
import top.yukonga.miuix.kmp.preference.OverlayDropdownPreference
import top.yukonga.miuix.kmp.theme.ColorSchemeMode

private val themeModes = listOf(
    ColorSchemeMode.System,
    ColorSchemeMode.Light,
    ColorSchemeMode.Dark
)
private val accentModes = listOf(0, 1)

@Composable
fun ThemeSettingsPage(onBack: () -> Unit) {
    val context = LocalContext.current
    var themeIndex by remember {
        mutableIntStateOf(themeModes.indexOf(AppSettings.themeMode(context)).coerceAtLeast(0))
    }
    var accentIndex by remember {
        mutableIntStateOf(accentModes.indexOf(AppSettings.accentMode(context)).coerceAtLeast(0))
    }

    val themeItems = listOf(
        stringResource(R.string.theme_follow_system),
        stringResource(R.string.theme_light),
        stringResource(R.string.theme_dark)
    )
    val accentItems = listOf(
        stringResource(R.string.color_default),
        stringResource(R.string.color_monet)
    )

    val scrollBehavior = MiuixScrollBehavior(rememberTopAppBarState())

    Scaffold(
        topBar = {
            SmallTopAppBar(
                title = stringResource(R.string.settings_theme),
                scrollBehavior = scrollBehavior,
                navigationIcon = {
                    IconButton(onClick = onBack, modifier = Modifier.padding(start = 16.dp)) {
                        Icon(
                            imageVector = MiuixIcons.Back,
                            contentDescription = stringResource(R.string.back)
                        )
                    }
                }
            )
        }
    ) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(
                start = 12.dp,
                top = padding.calculateTopPadding() + 12.dp,
                end = 12.dp,
                bottom = 12.dp
            ),
            verticalArrangement = Arrangement.spacedBy(0.dp)
        ) {
            item {
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column {
                        OverlayDropdownPreference(
                            title = stringResource(R.string.theme_title),
                            items = themeItems,
                            selectedIndex = themeIndex,
                            onSelectedIndexChange = { index ->
                                val mode = themeModes.getOrNull(index)
                                    ?: return@OverlayDropdownPreference
                                themeIndex = index
                                AppSettings.setThemeMode(context, mode)
                                (context as? android.app.Activity)?.recreate()
                            }
                        )
                        OverlayDropdownPreference(
                            title = stringResource(R.string.theme_color),
                            summary = stringResource(R.string.theme_color_summary),
                            items = accentItems,
                            selectedIndex = accentIndex,
                            onSelectedIndexChange = { index ->
                                val mode = accentModes.getOrNull(index)
                                    ?: return@OverlayDropdownPreference
                                accentIndex = index
                                AppSettings.setAccentMode(context, mode)
                                (context as? android.app.Activity)?.recreate()
                            }
                        )
                    }
                }
            }
        }
    }
}
