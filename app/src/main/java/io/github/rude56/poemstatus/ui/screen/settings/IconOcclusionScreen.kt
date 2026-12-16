package io.github.rude56.poemstatus.ui.screen.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.ListItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.rude56.poemstatus.AppState
import io.github.rude56.poemstatus.ConfigProvider
import io.github.rude56.poemstatus.ConfigStore
import io.github.rude56.poemstatus.IconOcclusion
import io.github.rude56.poemstatus.R
import io.github.rude56.poemstatus.ui.LocalUiMode
import io.github.rude56.poemstatus.ui.UiMode
import io.github.rude56.poemstatus.ui.component.material.SwitchItem
import io.github.rude56.poemstatus.ui.component.material.TopBarBackButton
import io.github.rude56.poemstatus.ui.component.miuix.BackButton
import io.github.rude56.poemstatus.ui.navigation3.LocalNavigator
import top.yukonga.miuix.kmp.basic.Scaffold as MiuixScaffold
import top.yukonga.miuix.kmp.basic.SmallTopAppBar
import top.yukonga.miuix.kmp.basic.Text as MiuixText
import top.yukonga.miuix.kmp.preference.SwitchPreference

@Composable
fun IconOcclusionScreen() {
    val context = LocalContext.current
    val navigator = LocalNavigator.current
    val liveReport by ConfigProvider.scannedIcons().collectAsStateWithLifecycle()
    val liveIcons = liveReport?.keys
    val choices = AppState.config.value.iconOcclusion
    var savedCatalog by remember { mutableStateOf(ConfigStore.readIconCatalog(context)) }

    // 扫描到的类型立即并入持久目录：与 Provider 上报共用同一个原子合并入口
    // （两处各自「读-改-写」会互相覆盖丢条目）；返回值始终是磁盘上的最新目录，
    // 直接刷新本地状态，Provider 侧已保存的类型不会等到页面重建才出现。
    LaunchedEffect(liveIcons) {
        savedCatalog = ConfigStore.mergeIconCatalog(context, liveIcons.orEmpty())
    }

    val keys = remember(savedCatalog, liveIcons) {
        IconOcclusion.displayCatalog(savedCatalog, liveIcons.orEmpty())
    }
    val selection = remember(choices) { IconOcclusion.selection(choices) }
    val title = stringResource(R.string.icon_occlusion_title)
    val miuix = LocalUiMode.current == UiMode.Miuix
    val onBack: () -> Unit = { navigator.pop() }
    val body: @Composable (androidx.compose.foundation.layout.PaddingValues) -> Unit = { padding ->
        LazyColumn(modifier = Modifier.fillMaxSize(), contentPadding = padding) {
            items(keys, key = { it }) { key ->
                val label = iconName(key)
                if (IconOcclusion.controllable(key)) {
                    val checked = selection.test(key)
                    val change: (Boolean) -> Unit = { enabled ->
                        val next = AppState.config.value.copy()
                        next.iconOcclusion = IconOcclusion.withChoice(next.iconOcclusion, key, enabled)
                        AppState.persist(context, next)
                    }
                    if (miuix) SwitchPreference(title = label, checked = checked, onCheckedChange = change)
                    else SwitchItem(title = label, checked = checked, onCheckedChange = change)
                } else {
                    val note = stringResource(R.string.icon_occlusion_unsupported)
                    if (miuix) Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
                        MiuixText(label)
                        MiuixText(note)
                    } else ListItem(content = { Text(label) }, supportingContent = { Text(note) })
                }
            }
            val report = liveReport
            val inventoryNotice = when {
                report == null -> R.string.icon_occlusion_waiting
                !report.complete -> R.string.icon_occlusion_partial
                report.keys.isEmpty() -> R.string.icon_occlusion_empty
                else -> null
            }
            if (inventoryNotice != null) {
                item {
                    val notice = stringResource(inventoryNotice)
                    if (miuix) MiuixText(notice, Modifier.padding(16.dp))
                    else Text(notice, Modifier.padding(16.dp))
                }
            }
        }
    }
    if (miuix) {
        MiuixScaffold(
            topBar = { SmallTopAppBar(title = title, navigationIcon = { BackButton(onClick = onBack) }) },
            contentWindowInsets = WindowInsets.safeDrawing,
            popupHost = {},
            content = body,
        )
    } else {
        Scaffold(
            topBar = { TopAppBar(title = { Text(title) }, navigationIcon = { TopBarBackButton(onClick = onBack) }) },
            contentWindowInsets = WindowInsets.safeDrawing,
            content = body,
        )
    }
}

@Composable
private fun iconName(key: String): String {
    // 已知类型用显示名，厂商自定义类型保留原名。
    val id = when (key.removePrefix("unsupported:").removePrefix("status:")) {
        IconOcclusion.CLOCK -> R.string.icon_occlusion_clock
        IconOcclusion.BATTERY -> R.string.icon_occlusion_battery
        IconOcclusion.ISLAND -> R.string.icon_occlusion_island
        IconOcclusion.LYRIC -> R.string.icon_occlusion_lyric
        "wifi" -> R.string.icon_occlusion_wifi
        "mobile" -> R.string.icon_occlusion_mobile
        "alarm_clock" -> R.string.icon_occlusion_alarm
        "bluetooth" -> R.string.icon_occlusion_bluetooth
        "airplane" -> R.string.icon_occlusion_airplane
        "volume" -> R.string.icon_occlusion_volume
        "zen" -> R.string.icon_occlusion_zen
        "network_speed" -> R.string.icon_occlusion_network_speed
        "headset" -> R.string.icon_occlusion_headset
        "vpn" -> R.string.icon_occlusion_vpn
        "hotspot" -> R.string.icon_occlusion_hotspot
        "compose" -> R.string.icon_occlusion_compose
        "status" -> R.string.icon_occlusion_status_group
        "notification" -> R.string.icon_occlusion_notification_group
        "notifications" -> R.string.icon_occlusion_notifications
        else -> return key.substringAfterLast(':')
    }
    return stringResource(id)
}
