package com.karin.hyperpill.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.karin.hyperpill.PillUiState
import com.karin.hyperpill.R
import com.karin.hyperpill.ui.pages.AboutPage
import com.karin.hyperpill.ui.pages.DebugPage
import com.karin.hyperpill.ui.pages.DeviceConfigPage
import com.karin.hyperpill.ui.pages.DevicePickerPage
import com.karin.hyperpill.ui.pages.HomePage
import com.karin.hyperpill.ui.pages.SettingsPage
import com.karin.hyperpill.ui.pages.ThemeSettingsPage
import io.github.libxposed.service.XposedService
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.MiuixScrollBehavior
import top.yukonga.miuix.kmp.basic.ScrollBehavior
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.SmallTopAppBar
import top.yukonga.miuix.kmp.basic.TopAppBar
import top.yukonga.miuix.kmp.basic.rememberTopAppBarState
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.extended.Back
import top.yukonga.miuix.kmp.utils.overScrollVertical

/**
 * Three-tab shell: module status, earphones, settings.
 *
 * The earphones tab holds its own detail page instead of pushing a navigation route, so the
 * back gesture returns to the tab the user came from rather than to the first tab.
 */
@Composable
fun MainTabs(
    state: PillUiState,
    permissionGranted: Boolean,
    xposedService: XposedService?,
    onRequestPermission: () -> Unit,
    onSelectDevice: (android.bluetooth.BluetoothDevice) -> Unit,
    onDisconnect: () -> Unit,
    onRefreshDevices: () -> Unit,
    onRefreshBattery: () -> Unit,
    onSetGain: (Int) -> Unit,
    onSelectEq: (Int) -> Unit,
    onSetOneBringTwo: (Boolean) -> Unit,
    onSetOneBringTwoTimeout: (Int) -> Unit,
    onSetVoiceEnabled: (Boolean) -> Unit,
    onSetVoiceVolume: (Int) -> Unit,
    onSpoofDevice: (String?) -> Unit
) {
    val tabs = remember { MainTab.entries.toList() }
    var selectedTab by rememberSaveable { mutableIntStateOf(MainTab.Module.ordinal) }
    var showDetail by rememberSaveable { mutableIntStateOf(0) }
    var showTheme by rememberSaveable { mutableIntStateOf(0) }
    var showDebug by rememberSaveable { mutableIntStateOf(0) }
    var showAbout by rememberSaveable { mutableIntStateOf(0) }

    val pagerState = rememberPagerState(
        initialPage = selectedTab,
        pageCount = { tabs.size }
    )
    val scope = rememberCoroutineScope()
    val mainTabsPagerState = remember(pagerState, scope) {
        MainTabsPagerState(pagerState, scope)
    }

    LaunchedEffect(selectedTab) {
        mainTabsPagerState.animateToPage(selectedTab)
    }
    LaunchedEffect(pagerState.currentPage) {
        mainTabsPagerState.syncPage()
    }
    LaunchedEffect(mainTabsPagerState.selectedPage) {
        if (selectedTab != mainTabsPagerState.selectedPage) {
            selectedTab = mainTabsPagerState.selectedPage
        }
    }

    val context = LocalContext.current
    val onFirstTab = selectedTab == MainTab.Module.ordinal
    BackHandler(enabled = onFirstTab || showDetail == 1 || showTheme == 1 || showDebug == 1 || showAbout == 1) {
        when {
            showDetail == 1 -> showDetail = 0
            showTheme == 1 -> showTheme = 0
            showDebug == 1 -> showDebug = 0
            showAbout == 1 -> showAbout = 0
            !onFirstTab -> selectedTab = MainTab.Module.ordinal
            else -> (context as? android.app.Activity)?.finish()
        }
    }

    val moduleScrollBehavior = MiuixScrollBehavior(rememberTopAppBarState())

    Scaffold(
        bottomBar = {
            MainBottomNavigation(
                tabs = tabs,
                selectedTab = tabs.getOrElse(mainTabsPagerState.selectedPage) { MainTab.Module },
                onTabClick = { tab ->
                    selectedTab = tab.ordinal
                    mainTabsPagerState.animateToPage(tab.ordinal)
                }
            )
        }
    ) { padding ->
        Box(modifier = Modifier.fillMaxSize().padding(bottom = padding.calculateBottomPadding())) {
            HorizontalPager(
                state = pagerState,
                beyondViewportPageCount = 1,
                key = { tabs[it] },
                modifier = Modifier.fillMaxSize()
            ) { page ->
                when (tabs[page]) {
                    MainTab.Module -> ModuleTabPage(
                        state = state,
                        xposedService = xposedService,
                        scrollBehavior = moduleScrollBehavior,
                        onRefreshDevices = onRefreshDevices,
                        onRefreshBattery = onRefreshBattery
                    )

                    MainTab.Earphones -> EarphonesTabPage(
                        state = state,
                        permissionGranted = permissionGranted,
                        showDetail = showDetail == 1,
                        onRequestPermission = onRequestPermission,
                        onSelectDevice = onSelectDevice,
                        onDisconnect = onDisconnect,
                        onOpenDetail = { showDetail = 1 },
                        onCloseDetail = { showDetail = 0 },
                        onSetGain = onSetGain,
                        onSelectEq = onSelectEq,
                        onSetOneBringTwo = onSetOneBringTwo,
                        onSetOneBringTwoTimeout = onSetOneBringTwoTimeout,
                        onSetVoiceEnabled = onSetVoiceEnabled,
                        onSetVoiceVolume = onSetVoiceVolume
                    )

                    MainTab.Settings -> SettingsTabPage(
                        showTheme = showTheme == 1,
                        showDebug = showDebug == 1,
                        showAbout = showAbout == 1,
                        state = state,
                        onOpenTheme = { showTheme = 1 },
                        onCloseTheme = { showTheme = 0 },
                        onOpenDebug = { showDebug = 1 },
                        onCloseDebug = { showDebug = 0 },
                        onOpenAbout = { showAbout = 1 },
                        onCloseAbout = { showAbout = 0 },
                        onSpoofDevice = onSpoofDevice
                    )
                }
            }
        }
    }
}

@Composable
private fun ModuleTabPage(
    state: PillUiState,
    xposedService: XposedService?,
    scrollBehavior: ScrollBehavior,
    onRefreshDevices: () -> Unit,
    onRefreshBattery: () -> Unit
) {
    val title = stringResource(R.string.app_name)
    Scaffold(
        topBar = {
            TopAppBar(
                title = title,
                largeTitle = title,
                scrollBehavior = scrollBehavior
            )
        }
    ) { padding ->
        HomePage(
            modifier = Modifier
                .fillMaxSize()
                .overScrollVertical()
                .nestedScroll(scrollBehavior.nestedScrollConnection),
            state = state,
            xposedService = xposedService,
            onRefreshDevices = onRefreshDevices,
            onRefreshBattery = onRefreshBattery,
            contentPadding = padding
        )
    }
}

@Composable
private fun EarphonesTabPage(
    state: PillUiState,
    permissionGranted: Boolean,
    showDetail: Boolean,
    onRequestPermission: () -> Unit,
    onSelectDevice: (android.bluetooth.BluetoothDevice) -> Unit,
    onDisconnect: () -> Unit,
    onOpenDetail: () -> Unit,
    onCloseDetail: () -> Unit,
    onSetGain: (Int) -> Unit,
    onSelectEq: (Int) -> Unit,
    onSetOneBringTwo: (Boolean) -> Unit,
    onSetOneBringTwoTimeout: (Int) -> Unit,
    onSetVoiceEnabled: (Boolean) -> Unit,
    onSetVoiceVolume: (Int) -> Unit
) {
    if (showDetail) {
        DeviceConfigPage(
            state = state,
            onBack = onCloseDetail,
            onSetGain = onSetGain,
            onSelectEq = onSelectEq,
            onSetOneBringTwo = onSetOneBringTwo,
            onSetOneBringTwoTimeout = onSetOneBringTwoTimeout,
            onSetVoiceEnabled = onSetVoiceEnabled,
            onSetVoiceVolume = onSetVoiceVolume
        )
        return
    }

    val scrollBehavior = MiuixScrollBehavior(rememberTopAppBarState())
    Scaffold(
        topBar = {
            SmallTopAppBar(
                title = stringResource(R.string.tab_earphones),
                scrollBehavior = scrollBehavior
            )
        }
    ) { padding ->
        DevicePickerPage(
            modifier = Modifier
                .fillMaxSize()
                .overScrollVertical()
                .nestedScroll(scrollBehavior.nestedScrollConnection),
            state = state,
            permissionGranted = permissionGranted,
            onRequestPermission = onRequestPermission,
            onSelectDevice = onSelectDevice,
            onDisconnect = onDisconnect,
            onOpenDetail = onOpenDetail,
            contentPadding = padding
        )
    }
}

@Composable
private fun SettingsTabPage(
    showTheme: Boolean,
    showDebug: Boolean,
    showAbout: Boolean,
    state: PillUiState,
    onOpenTheme: () -> Unit,
    onCloseTheme: () -> Unit,
    onOpenDebug: () -> Unit,
    onCloseDebug: () -> Unit,
    onOpenAbout: () -> Unit,
    onCloseAbout: () -> Unit,
    onSpoofDevice: (String?) -> Unit
) {
    when {
        showTheme -> {
            ThemeSettingsPage(onBack = onCloseTheme)
            return
        }
        showDebug -> {
            DebugPage(state = state, onBack = onCloseDebug, onSpoofDevice = onSpoofDevice)
            return
        }
        showAbout -> {
            AboutPage(onBack = onCloseAbout)
            return
        }
    }

    val scrollBehavior = MiuixScrollBehavior(rememberTopAppBarState())
    Scaffold(
        topBar = {
            SmallTopAppBar(
                title = stringResource(R.string.tab_settings),
                scrollBehavior = scrollBehavior
            )
        }
    ) { padding ->
        SettingsPage(
            modifier = Modifier
                .fillMaxSize()
                .overScrollVertical()
                .nestedScroll(scrollBehavior.nestedScrollConnection),
            onOpenTheme = onOpenTheme,
            onOpenDebug = onOpenDebug,
            onOpenAbout = onOpenAbout,
            contentPadding = padding
        )
    }
}
