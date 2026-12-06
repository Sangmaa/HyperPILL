package com.karin.hyperpill.ui.pages

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.karin.hyperpill.PillUiState
import com.karin.hyperpill.R
import com.karin.hyperpill.pods.PillProducts
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.MiuixScrollBehavior
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.SmallTopAppBar
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.rememberTopAppBarState
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.extended.Back
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
fun DebugPage(
    state: PillUiState,
    onBack: () -> Unit,
    onSpoofDevice: (String?) -> Unit
) {
    val scrollBehavior = MiuixScrollBehavior(rememberTopAppBarState())

    Scaffold(
        topBar = {
            SmallTopAppBar(
                title = stringResource(R.string.settings_debug),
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
                Text(
                    text = stringResource(R.string.settings_debug_summary),
                    fontSize = 13.sp,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp)
                )
            }
            item {
                Card(modifier = Modifier.fillMaxWidth().padding(top = 8.dp)) {
                    Column {
                        PillProducts.all.forEach { product ->
                            BasicComponent(
                                title = product.name,
                                summary = product.model,
                                endActions = {
                                    if (state.spoofedDeviceName == product.name) {
                                        Text(
                                            text = stringResource(R.string.earphones_connected),
                                            fontSize = 12.sp
                                        )
                                    }
                                },
                                onClick = { onSpoofDevice(product.name) }
                            )
                        }
                    }
                }
            }
            item {
                Card(modifier = Modifier.fillMaxWidth().padding(top = 12.dp)) {
                    Column {
                        BasicComponent(
                            title = stringResource(R.string.settings_general),
                            summary = stringResource(R.string.settings_debug_summary),
                            onClick = { onSpoofDevice(null) }
                        )
                    }
                }
            }
        }
    }
}
