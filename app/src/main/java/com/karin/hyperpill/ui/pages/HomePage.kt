package com.karin.hyperpill.ui.pages

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.karin.hyperpill.BuildConfig
import com.karin.hyperpill.PillUiState
import com.karin.hyperpill.R
import com.karin.hyperpill.pods.GaiaProtocol
import com.karin.hyperpill.ui.components.AppIcons
import io.github.libxposed.service.XposedService
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.CardDefaults
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.utils.PressFeedbackType

/**
 * The status card colours are fixed brand colours rather than theme colours on purpose: the
 * three states must stay distinguishable in both light and dark themes, and a Monet-derived
 * palette can make "inactive" and "timeout" look identical.
 */
private val StatusOkColor = Color(0xFF36D167)
private val StatusOkBackground = Color(0xFFDFFAE4)
private val StatusWarnColor = Color(0xFFFF9F0A)
private val StatusWarnBackground = Color(0xFFFFF0D7)
private val StatusOffColor = Color(0xFFFF5A52)
private val StatusOffBackground = Color(0xFFFFE5E3)

@Composable
fun HomePage(
    modifier: Modifier = Modifier,
    state: PillUiState,
    xposedService: XposedService?,
    onRefreshDevices: () -> Unit,
    onRefreshBattery: () -> Unit,
    contentPadding: PaddingValues = PaddingValues(0.dp),
    bottomContentPadding: PaddingValues = PaddingValues(0.dp)
) {
    val context = LocalContext.current
    val connected = state.connected || state.spoofedDeviceName != null
    // The LSPosed service is optional: when it is not bound the scope list is simply
    // unknown, which must not be reported as "scopes missing" or the card would stay
    // orange on a perfectly working module.
    val scopesGranted = xposedService?.let { service ->
        service.scope.containsAll(REQUIRED_SCOPES)
    } ?: true
    val left = state.batteryLevels[GaiaProtocol.BATTERY_LEFT]
    val right = state.batteryLevels[GaiaProtocol.BATTERY_RIGHT]
    val deviceName = state.spoofedDeviceName
        ?: state.selectedDevice?.name
        ?: state.connectedDeviceName
        ?: state.connectedAddress

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(
            start = 12.dp,
            top = contentPadding.calculateTopPadding() + 12.dp,
            end = 12.dp,
            bottom = bottomContentPadding.calculateBottomPadding() + 12.dp
        ),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            StatusGrid(
                connected = connected,
                deviceName = deviceName,
                scopesGranted = scopesGranted,
                left = left,
                right = right,
                pairedCount = state.devices.size,
                onRefreshBattery = onRefreshBattery,
                onRefreshDevices = onRefreshDevices
            )
        }

        item {
            InfoCard(xposedService = xposedService)
        }
    }
}

private val REQUIRED_SCOPES = setOf("com.android.bluetooth", "com.xiaomi.bluetooth")

@Composable
private fun StatusGrid(
    connected: Boolean,
    deviceName: String?,
    scopesGranted: Boolean,
    left: Int?,
    right: Int?,
    pairedCount: Int,
    onRefreshBattery: () -> Unit,
    onRefreshDevices: () -> Unit
) {
    BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
        val wide = maxWidth >= 600.dp
        if (wide) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                StatusCard(
                    connected = connected,
                    deviceName = deviceName,
                    scopesGranted = scopesGranted,
                    onRefresh = onRefreshBattery,
                    modifier = Modifier
                        .weight(1f)
                        .height(112.dp)
                )
                StatCard(
                    title = stringResource(R.string.battery_title),
                    value = batterySummary(left, right),
                    onClick = onRefreshBattery,
                    modifier = Modifier
                        .weight(1f)
                        .height(112.dp)
                )
                StatCard(
                    title = stringResource(R.string.paired_devices),
                    value = pairedCount.toString(),
                    onClick = onRefreshDevices,
                    modifier = Modifier
                        .weight(1f)
                        .height(112.dp)
                )
            }
        } else {
            // The right column must be given an explicit height: a Row sizes itself to its
            // tallest child, so weighted children inside a wrap-content Column collapse to
            // zero and the two stat cards disappear entirely.
            val side = (maxWidth - 12.dp) / 2
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                StatusCard(
                    connected = connected,
                    deviceName = deviceName,
                    scopesGranted = scopesGranted,
                    onRefresh = onRefreshBattery,
                    modifier = Modifier.size(side)
                )
                Column(
                    modifier = Modifier
                        .width(side)
                        .height(side),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    StatCard(
                        title = stringResource(R.string.battery_title),
                        value = batterySummary(left, right),
                        onClick = onRefreshBattery,
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f)
                    )
                    StatCard(
                        title = stringResource(R.string.paired_devices),
                        value = pairedCount.toString(),
                        onClick = onRefreshDevices,
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f)
                    )
                }
            }
        }
    }
}

@Composable
private fun batterySummary(left: Int?, right: Int?): String {
    val unknown = stringResource(R.string.battery_unknown)
    return "${left?.let { "$it%" } ?: unknown} / ${right?.let { "$it%" } ?: unknown}"
}

@Composable
private fun StatusCard(
    connected: Boolean,
    deviceName: String?,
    scopesGranted: Boolean,
    onRefresh: () -> Unit,
    modifier: Modifier = Modifier
) {
    val statusColor = when {
        !scopesGranted -> StatusWarnColor
        connected -> StatusOkColor
        else -> StatusOffColor
    }
    val statusBackground = when {
        !scopesGranted -> StatusWarnBackground
        connected -> StatusOkBackground
        else -> StatusOffBackground
    }
    val title = when {
        !scopesGranted -> stringResource(R.string.module_status_no_scope)
        connected -> stringResource(R.string.module_status_active)
        else -> stringResource(R.string.module_status_inactive)
    }
    val summary = when {
        !scopesGranted -> stringResource(R.string.module_status_inactive_summary)
        connected -> deviceName ?: stringResource(R.string.connected_device)
        else -> stringResource(R.string.not_connected)
    }

    Card(
        modifier = modifier,
        colors = CardDefaults.defaultColors(
            color = statusBackground,
            contentColor = statusColor
        ),
        pressFeedbackType = PressFeedbackType.Tilt,
        showIndication = true,
        onClick = onRefresh
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .offset(x = 34.dp, y = 38.dp),
                contentAlignment = Alignment.BottomEnd
            ) {
                Icon(
                    imageVector = AppIcons.Headphones,
                    contentDescription = null,
                    modifier = Modifier.size(136.dp),
                    tint = statusColor.copy(alpha = 0.78f)
                )
            }
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text(
                    text = title,
                    fontSize = 20.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = Color(0xFF101010)
                )
                Text(
                    text = summary,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium,
                    color = Color(0xFF101010)
                )
            }
        }
    }
}

@Composable
private fun StatCard(
    title: String,
    value: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Card(
        modifier = modifier,
        pressFeedbackType = PressFeedbackType.Tilt,
        showIndication = true,
        onClick = onClick
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(14.dp),
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = title,
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary
            )
            Text(
                text = value,
                fontSize = 24.sp,
                fontWeight = FontWeight.SemiBold,
                color = MiuixTheme.colorScheme.onSurface
            )
        }
    }
}

@Composable
private fun InfoCard(xposedService: XposedService?) {
    val context = LocalContext.current
    val unknown = stringResource(R.string.info_unknown)
    val packageInfo = remember {
        runCatching { context.packageManager.getPackageInfo(context.packageName, 0) }.getOrNull()
    }

    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(vertical = 8.dp)) {
            Text(
                text = stringResource(R.string.info_card),
                fontSize = 14.sp,
                fontWeight = FontWeight.Medium,
                modifier = Modifier.padding(start = 16.dp, top = 4.dp, bottom = 4.dp)
            )
            InfoText(
                title = stringResource(R.string.info_system_version),
                content = android.os.Build.DISPLAY ?: unknown
            )
            InfoText(
                title = stringResource(R.string.info_app_version),
                content = packageInfo?.let {
                    "${it.versionName} (${it.longVersionCode})"
                } ?: unknown
            )
            InfoText(
                title = stringResource(R.string.info_android_version),
                content = "${android.os.Build.VERSION.RELEASE} (API ${android.os.Build.VERSION.SDK_INT})"
            )
            InfoText(
                title = stringResource(R.string.info_lsposed_version),
                content = xposedService?.let {
                    "${it.frameworkName} ${it.frameworkVersion} (${it.frameworkVersionCode}), API ${it.apiVersion}"
                } ?: unknown
            )
            InfoText(
                title = stringResource(R.string.info_device_model),
                content = "${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL}"
            )
        }
    }
}

@Composable
private fun InfoText(title: String, content: String, bottomPadding: androidx.compose.ui.unit.Dp = 12.dp) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .padding(bottom = bottomPadding),
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(
            text = title,
            fontSize = 15.sp,
            color = MiuixTheme.colorScheme.onSurfaceVariantSummary
        )
        Text(
            text = content,
            fontSize = 15.sp,
            color = MiuixTheme.colorScheme.onSurface
        )
    }
}
