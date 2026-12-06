package com.karin.hyperpill.ui.pages

import android.bluetooth.BluetoothDevice
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.karin.hyperpill.PillUiState
import com.karin.hyperpill.R
import com.karin.hyperpill.ui.components.PodStatus
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.Button
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
fun DevicePickerPage(
    modifier: Modifier = Modifier,
    state: PillUiState,
    permissionGranted: Boolean,
    onRequestPermission: () -> Unit,
    onSelectDevice: (BluetoothDevice) -> Unit,
    onDisconnect: () -> Unit,
    onOpenDetail: () -> Unit,
    contentPadding: PaddingValues = PaddingValues(0.dp),
    bottomContentPadding: PaddingValues = PaddingValues(0.dp)
) {
    val connected = state.connected || state.spoofedDeviceName != null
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
        if (!permissionGranted) {
            item {
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = stringResource(R.string.earphones_permission_title),
                            fontSize = 18.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = stringResource(R.string.earphones_permission_summary),
                            fontSize = 14.sp,
                            color = MiuixTheme.colorScheme.onSurfaceVariantSummary
                        )
                        Button(onClick = onRequestPermission) {
                            Text(stringResource(R.string.earphones_permission_grant))
                        }
                    }
                }
            }
            return@LazyColumn
        }

        if (connected) {
            item {
                ConnectedCard(
                    deviceName = deviceName ?: stringResource(R.string.connected_device),
                    left = state.batteryLevels[com.karin.hyperpill.pods.GaiaProtocol.BATTERY_LEFT],
                    right = state.batteryLevels[com.karin.hyperpill.pods.GaiaProtocol.BATTERY_RIGHT],
                    onOpenDetail = onOpenDetail,
                    onDisconnect = onDisconnect
                )
            }
        }

        item {
            Text(
                text = stringResource(R.string.earphones_select),
                fontSize = 14.sp,
                fontWeight = FontWeight.Medium,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                modifier = Modifier.padding(start = 4.dp)
            )
        }

        if (state.devices.isEmpty()) {
            item {
                Text(
                    text = stringResource(R.string.earphones_no_device),
                    fontSize = 14.sp,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    modifier = Modifier.padding(horizontal = 4.dp)
                )
            }
        } else {
            item {
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column {
                        state.devices.forEach { device ->
                            val selected = state.selectedDevice?.address == device.address
                            BasicComponent(
                                title = device.name ?: stringResource(R.string.info_unknown),
                                summary = device.address,
                                enabled = !state.busy && !connected,
                                onClick = { onSelectDevice(device) },
                                endActions = {
                                    if (selected && connected) {
                                        TextButton(
                                            text = stringResource(R.string.earphones_disconnect),
                                            onClick = onDisconnect,
                                            minWidth = 0.dp,
                                            minHeight = 0.dp
                                        )
                                    } else if (selected) {
                                        Text(
                                            text = stringResource(R.string.earphones_connected),
                                            fontSize = 12.sp
                                        )
                                    }
                                }
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ConnectedCard(
    deviceName: String,
    left: Int?,
    right: Int?,
    onOpenDetail: () -> Unit,
    onDisconnect: () -> Unit
) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(vertical = 8.dp)) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = deviceName,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    text = stringResource(R.string.earphones_connected),
                    fontSize = 13.sp,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary
                )
            }
            PodStatus(
                left = left,
                right = right,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
            )
            BasicComponent(
                title = stringResource(R.string.earphones_configure),
                onClick = onOpenDetail
            )
        }
    }
}
