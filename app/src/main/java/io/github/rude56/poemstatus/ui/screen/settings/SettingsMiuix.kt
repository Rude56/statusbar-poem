package io.github.rude56.poemstatus.ui.screen.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.add
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AccessTime
import androidx.compose.material.icons.rounded.CropFree
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.rude56.poemstatus.R
import io.github.rude56.poemstatus.ui.component.miuix.NumberInputDialog
import io.github.rude56.poemstatus.ui.theme.LocalEnableBlur
import io.github.rude56.poemstatus.ui.util.BlurredBar
import io.github.rude56.poemstatus.ui.util.rememberBlurBackdrop
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.MiuixScrollBehavior
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TopAppBar
import top.yukonga.miuix.kmp.blur.layerBackdrop
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.preference.SliderPreference
import top.yukonga.miuix.kmp.preference.SwitchPreference
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.theme.MiuixTheme.colorScheme
import top.yukonga.miuix.kmp.utils.overScrollVertical
import top.yukonga.miuix.kmp.utils.scrollEndHaptic

@Composable
fun SettingsMiuix(
    state: SettingsUiState,
    actions: SettingsScreenActions,
    bottomInnerPadding: Dp = 0.dp,
    listState: LazyListState = rememberLazyListState(),
) {
    val scrollBehavior = MiuixScrollBehavior()
    val backdrop = rememberBlurBackdrop(LocalEnableBlur.current)
    val barColor = if (backdrop != null) Color.Transparent else colorScheme.surface

    Scaffold(
        topBar = {
            BlurredBar(backdrop) {
                TopAppBar(
                    color = barColor,
                    title = stringResource(R.string.tab_settings),
                    scrollBehavior = scrollBehavior,
                )
            }
        },
        popupHost = { },
        contentWindowInsets = WindowInsets.systemBars.add(WindowInsets.displayCutout)
            .only(WindowInsetsSides.Horizontal),
    ) { innerPadding ->
        Box(
            modifier = Modifier.fillMaxSize().then(
                if (backdrop != null) Modifier.layerBackdrop(backdrop) else Modifier,
            ),
            contentAlignment = Alignment.TopCenter,
        ) {
            LazyColumn(
                state = listState,
                modifier = Modifier
                    .widthIn(max = SettingsContentMaxWidth)
                    .fillMaxWidth()
                    .fillMaxHeight()
                    .scrollEndHaptic()
                    .overScrollVertical()
                    .nestedScroll(scrollBehavior.nestedScrollConnection)
                    .padding(horizontal = 12.dp),
                contentPadding = innerPadding,
                overscrollEffect = null,
            ) {
                SettingsSection.entries.forEach { section ->
                    item(key = section.name) { MiuixSettingsSection(section, state, actions) }
                }
                item(key = "footer") {
                    Spacer(Modifier.height(24.dp + bottomInnerPadding))
                }
            }
        }
    }
}

@Composable
private fun MiuixSettingsSection(
    section: SettingsSection,
    state: SettingsUiState,
    actions: SettingsScreenActions,
) {
    Box(Modifier.semantics(mergeDescendants = true) { heading() }) {
        SmallTitle(
            text = stringResource(section.title),
            insideMargin = PaddingValues(start = 16.dp, top = 16.dp, end = 16.dp, bottom = 8.dp),
        )
    }
    Card(modifier = Modifier.fillMaxWidth()) {
        when (section) {
            SettingsSection.PLAYBACK -> {
                MiuixPlaybackSlider(PlaybackNumber.SPEED, Icons.Rounded.Speed, state, actions)
                MiuixPlaybackSlider(PlaybackNumber.CLOCK, Icons.Rounded.AccessTime, state, actions)
                MiuixPlaybackOrder(state.randomOrder, actions.onSetRandomOrder)
            }
            SettingsSection.PAUSE -> {
                SwitchPreference(
                    title = stringResource(R.string.lockscreen_pause),
                    checked = state.lockscreenPause,
                    onCheckedChange = actions.onSetLockscreenPause,
                )
                SwitchPreference(
                    title = stringResource(R.string.landscape_pause),
                    checked = state.landscapePause,
                    onCheckedChange = actions.onSetLandscapePause,
                )
                ArrowPreference(
                    title = stringResource(R.string.whitelist_title),
                    onClick = actions.onOpenWhitelist,
                )
            }
            SettingsSection.DISPLAY -> {
                SwitchPreference(
                    title = stringResource(R.string.bob_enabled),
                    summary = stringResource(R.string.bob_desc),
                    checked = state.bobEnabled,
                    onCheckedChange = actions.onSetBob,
                )
                MiuixSettingsLink(
                    icon = Icons.Rounded.CropFree,
                    title = stringResource(R.string.holes_title),
                    value = settingsHolesValue(state.holeCount),
                    onClick = actions.onOpenHoles,
                )
                MiuixSettingsLink(
                    icon = Icons.Rounded.Visibility,
                    title = stringResource(R.string.icon_occlusion_title),
                    onClick = actions.onOpenIconOcclusion,
                )
                MiuixSettingsLink(
                    icon = Icons.Rounded.Palette,
                    title = stringResource(R.string.settings_appearance_title),
                    summary = stringResource(R.string.settings_appearance_hint),
                    onClick = actions.onOpenAppearance,
                )
            }
        }
    }
}

@Composable
private fun MiuixPlaybackOrder(random: Boolean, onSelect: (Boolean) -> Unit) {
    Text(
        text = stringResource(R.string.order_label),
        modifier = Modifier.padding(start = 16.dp, top = 8.dp, end = 16.dp),
    )
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp).selectableGroup(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        MiuixOrderOption(
            label = stringResource(R.string.order_sequential),
            selected = !random,
            onClick = { onSelect(false) },
            modifier = Modifier.weight(1f),
        )
        MiuixOrderOption(
            label = stringResource(R.string.order_random),
            selected = random,
            onClick = { onSelect(true) },
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun MiuixOrderOption(label: String, selected: Boolean, onClick: () -> Unit, modifier: Modifier) {
    Box(
        modifier = modifier.heightIn(min = 48.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(if (selected) colorScheme.primary else Color.Transparent)
            .selectable(selected = selected, role = Role.RadioButton, onClick = { if (!selected) onClick() })
            .padding(horizontal = 8.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            textAlign = TextAlign.Center,
            color = if (selected) colorScheme.onPrimary else colorScheme.onSurfaceContainer,
            fontSize = MiuixTheme.textStyles.body2.fontSize,
        )
    }
}

@Composable
private fun MiuixSettingsLink(
    icon: ImageVector,
    title: String,
    summary: String? = null,
    value: String? = null,
    onClick: () -> Unit,
) {
    ArrowPreference(
        title = title,
        summary = summary,
        startAction = { SettingsIcon(icon) },
        endActions = {
            if (value != null) {
                Text(
                    text = value,
                    fontSize = MiuixTheme.textStyles.body2.fontSize,
                    color = colorScheme.onSurfaceVariantSummary,
                    modifier = Modifier.padding(end = 8.dp),
                )
            }
        },
        onClick = onClick,
    )
}

@Composable
private fun MiuixPlaybackSlider(
    setting: PlaybackNumber,
    icon: ImageVector,
    state: SettingsUiState,
    actions: SettingsScreenActions,
) {
    val value = setting.value(state)
    val title = stringResource(setting.title)
    var editing by rememberSaveable { mutableStateOf(false) }
    SliderPreference(
        title = title,
        summary = stringResource(setting.summary),
        value = value.toFloat(),
        valueRange = setting.sliderRange,
        valueText = setting.displayValue(value),
        holdDownState = editing,
        startAction = { SettingsIcon(icon) },
        onClick = { editing = true },
        onValueChange = {
            val next = it.toInt()
            if (next != value) setting.update(actions, next)
        },
    )
    NumberInputDialog(
        show = editing,
        title = title,
        value = value,
        range = setting.range,
        unit = stringResource(setting.unit),
        onDismissRequest = { editing = false },
        onConfirm = { if (it != value) setting.update(actions, it) },
    )
}

@Composable
private fun SettingsIcon(icon: ImageVector) {
    Icon(
        icon,
        modifier = Modifier.padding(end = 6.dp),
        contentDescription = null,
        tint = colorScheme.onBackground,
    )
}
