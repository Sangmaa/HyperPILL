package com.karin.hyperpill.ui.pages

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.karin.hyperpill.BuildConfig
import com.karin.hyperpill.R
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

private data class Developer(val name: String, val url: String, val avatar: Int)

private val developers = listOf(
    Developer("Kar1nNya", "https://github.com/Kar1nNya", R.drawable.developer_karin),
    Developer("DeepSeek", "https://www.deepseek.com/", R.drawable.developer_deepseek)
)

private val openSourceProjects = listOf(
    "HyperOriG" to "https://github.com/KiriChen-Wind/HyperOriG",
    "OppoPods (by 1812z)" to "https://github.com/1812z/OppoPods",
    "OppoPods (by Leaf-lsgtky)" to "https://github.com/Leaf-lsgtky/OppoPods",
    "HyperPods" to "https://github.com/Art-Chen/HyperPods",
    "Miuix" to "https://github.com/compose-miuix-ui/miuix",
    "LibXposed API" to "https://github.com/LSPosed/LibXposed"
)

@Composable
fun AboutPage(onBack: () -> Unit) {
    val context = LocalContext.current
    val scrollBehavior = MiuixScrollBehavior(rememberTopAppBarState())

    Scaffold(
        topBar = {
            SmallTopAppBar(
                title = stringResource(R.string.settings_about),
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
                        BasicComponent(
                            title = stringResource(R.string.about_version),
                            summary = "${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})"
                        )
                        BasicComponent(
                            title = stringResource(R.string.about_project),
                            summary = "https://github.com/Sangmaa/HyperPILL",
                            onClick = {
                                openUrl(context, "https://github.com/Sangmaa/HyperPILL")
                            }
                        )
                        BasicComponent(
                            title = stringResource(R.string.about_license),
                            summary = "GPL-3.0",
                            onClick = {
                                openUrl(context, "https://www.gnu.org/licenses/gpl-3.0.html")
                            }
                        )
                    }
                }
            }

            item {
                Card(modifier = Modifier.fillMaxWidth().padding(top = 12.dp)) {
                    Column {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = stringResource(R.string.about_developers),
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Medium,
                                color = MiuixTheme.colorScheme.onSurfaceVariantSummary
                            )
                        }
                        developers.forEach { developer ->
                            BasicComponent(
                                title = developer.name,
                                summary = developer.url,
                                startAction = {
                                    Image(
                                        painter = painterResource(developer.avatar),
                                        contentDescription = developer.name,
                                        modifier = Modifier
                                            .size(40.dp)
                                            .clip(CircleShape)
                                    )
                                },
                                onClick = { openUrl(context, developer.url) }
                            )
                        }
                    }
                }
            }

            item {
                Card(modifier = Modifier.fillMaxWidth().padding(top = 12.dp)) {
                    Column {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = stringResource(R.string.about_credits),
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Medium,
                                color = MiuixTheme.colorScheme.onSurfaceVariantSummary
                            )
                        }
                        openSourceProjects.forEach { (name, url) ->
                            BasicComponent(
                                title = name,
                                summary = url,
                                onClick = { openUrl(context, url) }
                            )
                        }
                    }
                }
            }
        }
    }
}

internal fun openUrl(context: android.content.Context, url: String) {
    runCatching {
        context.startActivity(
            android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(url))
                .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    }
}
