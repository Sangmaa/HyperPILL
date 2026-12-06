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
import com.karin.hyperpill.hook.ConfigManager
import com.karin.hyperpill.ui.AppSettings
import com.karin.hyperpill.ui.LauncherIconController
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.preference.OverlayDropdownPreference
import top.yukonga.miuix.kmp.preference.SwitchPreference

private val logLevelValues = listOf(
    ConfigManager.LOG_LEVEL_OFF,
    ConfigManager.LOG_LEVEL_BASIC,
    ConfigManager.LOG_LEVEL_DEBUG
)
private val islandModeValues = listOf(
    ConfigManager.ISLAND_MODE_NONE,
    ConfigManager.ISLAND_MODE_OFFICIAL,
    ConfigManager.ISLAND_MODE_MODULE
)

@Composable
fun SettingsPage(
    modifier: Modifier = Modifier,
    onOpenTheme: () -> Unit,
    onOpenDebug: () -> Unit,
    onOpenAbout: () -> Unit,
    contentPadding: PaddingValues = PaddingValues(0.dp),
    bottomContentPadding: PaddingValues = PaddingValues(0.dp)
) {
    val context = LocalContext.current
    var logLevel by remember { mutableIntStateOf(AppSettings.logLevel(context)) }
    var islandMode by remember { mutableIntStateOf(AppSettings.islandMode(context)) }
    var launcherVisible by remember { mutableStateOf(LauncherIconController.isVisible(context)) }

    val logLevelItems = listOf(
        stringResource(R.string.log_level_off),
        stringResource(R.string.log_level_basic),
        stringResource(R.string.log_level_debug)
    )
    val islandModeItems = listOf(
        stringResource(R.string.island_mode_none),
        stringResource(R.string.island_mode_official),
        stringResource(R.string.island_mode_module)
    )

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(
            start = 12.dp,
            top = contentPadding.calculateTopPadding() + 12.dp,
            end = 12.dp,
            bottom = bottomContentPadding.calculateBottomPadding() + 12.dp
        ),
        verticalArrangement = Arrangement.spacedBy(0.dp)
    ) {
        item {
            Card(modifier = Modifier.fillMaxWidth()) {
                Column {
                    BasicComponent(
                        title = stringResource(R.string.settings_theme),
                        summary = stringResource(R.string.settings_theme_summary),
                        onClick = onOpenTheme
                    )
                }
            }
        }

        item {
            Card(modifier = Modifier.fillMaxWidth().padding(top = 12.dp)) {
                Column {
                    OverlayDropdownPreference(
                        title = stringResource(R.string.settings_log_level),
                        items = logLevelItems,
                        selectedIndex = logLevelValues.indexOf(logLevel),
                        onSelectedIndexChange = { index ->
                            val value = logLevelValues.getOrNull(index) ?: return@OverlayDropdownPreference
                            logLevel = value
                            AppSettings.setLogLevel(context, value)
                        }
                    )
                    SwitchPreference(
                        title = stringResource(R.string.settings_hide_icon),
                        summary = stringResource(R.string.settings_hide_icon_summary),
                        checked = !launcherVisible,
                        onCheckedChange = { hide ->
                            launcherVisible = !hide
                            LauncherIconController.setVisible(context, !hide)
                        }
                    )
                }
            }
        }

        item {
            Card(modifier = Modifier.fillMaxWidth().padding(top = 12.dp)) {
                Column {
                    OverlayDropdownPreference(
                        title = stringResource(R.string.settings_island_mode),
                        items = islandModeItems,
                        selectedIndex = islandModeValues.indexOf(islandMode),
                        onSelectedIndexChange = { index ->
                            val value = islandModeValues.getOrNull(index) ?: return@OverlayDropdownPreference
                            islandMode = value
                            AppSettings.setIslandMode(context, value)
                        }
                    )
                }
            }
        }

        item {
            Card(modifier = Modifier.fillMaxWidth().padding(top = 12.dp)) {
                Column {
                    BasicComponent(
                        title = stringResource(R.string.settings_debug),
                        summary = stringResource(R.string.settings_debug_summary),
                        onClick = onOpenDebug
                    )
                    BasicComponent(
                        title = stringResource(R.string.settings_about),
                        summary = stringResource(R.string.settings_about_summary),
                        onClick = onOpenAbout
                    )
                }
            }
        }
    }
}
