package io.github.rude56.poemstatus.ui.screen.settings

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.rounded.AccessTime
import androidx.compose.material.icons.rounded.CropFree
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material3.ButtonGroupDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LargeFlexibleTopAppBar
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.ToggleButton
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberTopAppBarState
import androidx.compose.material3.surfaceColorAtElevation
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.rude56.poemstatus.R
import io.github.rude56.poemstatus.ui.component.material.LocalListItemShapes
import io.github.rude56.poemstatus.ui.component.material.NumberInputDialog
import io.github.rude56.poemstatus.ui.component.material.SectionTitle
import io.github.rude56.poemstatus.ui.component.material.SegmentedColumn
import io.github.rude56.poemstatus.ui.component.material.SegmentedListItem
import io.github.rude56.poemstatus.ui.component.material.SegmentedSliderItem
import io.github.rude56.poemstatus.ui.component.material.SegmentedSwitchItem

@Composable
fun SettingsMaterial(
    state: SettingsUiState,
    actions: SettingsScreenActions,
    bottomInnerPadding: Dp = 0.dp,
    scrollState: ScrollState = rememberScrollState(),
) {
    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior(rememberTopAppBarState())
    val insets = WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)

    Scaffold(
        topBar = {
            LargeFlexibleTopAppBar(
                title = { Text(stringResource(R.string.tab_settings)) },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface,
                    scrolledContainerColor = MaterialTheme.colorScheme.surface,
                ),
                windowInsets = insets,
                scrollBehavior = scrollBehavior,
            )
        },
        contentWindowInsets = insets,
    ) { paddingValues ->
        Column(
            modifier = Modifier
                .padding(paddingValues)
                .fillMaxWidth()
                .nestedScroll(scrollBehavior.nestedScrollConnection)
                .verticalScroll(scrollState),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Column(
                modifier = Modifier.widthIn(max = SettingsContentMaxWidth).fillMaxWidth()
                    .padding(start = 16.dp, top = 12.dp, end = 16.dp),
                verticalArrangement = Arrangement.spacedBy(20.dp),
            ) {
                SettingsSection.entries.forEach { section ->
                    MaterialSettingsSection(section, state, actions)
                }
            }
            Spacer(Modifier.height(16.dp + bottomInnerPadding))
        }
    }
}

@Composable
private fun MaterialSettingsSection(
    section: SettingsSection,
    state: SettingsUiState,
    actions: SettingsScreenActions,
) {
    val rows: List<@Composable () -> Unit> = when (section) {
        SettingsSection.PLAYBACK -> listOf(
            { MaterialPlaybackSlider(PlaybackNumber.SPEED, Icons.Rounded.Speed, state, actions) },
            { MaterialPlaybackSlider(PlaybackNumber.CLOCK, Icons.Rounded.AccessTime, state, actions) },
            { MaterialPlaybackOrder(state.randomOrder, actions.onSetRandomOrder) },
        )
        SettingsSection.PAUSE -> listOf(
            {
                SegmentedSwitchItem(
                    title = stringResource(R.string.lockscreen_pause),
                    checked = state.lockscreenPause,
                    onCheckedChange = actions.onSetLockscreenPause,
                )
            },
            {
                SegmentedSwitchItem(
                    title = stringResource(R.string.landscape_pause),
                    checked = state.landscapePause,
                    onCheckedChange = actions.onSetLandscapePause,
                )
            },
            {
                MaterialSettingsLink(
                    title = stringResource(R.string.whitelist_title),
                    onClick = actions.onOpenWhitelist,
                )
            },
        )
        SettingsSection.DISPLAY -> listOf(
            {
                SegmentedSwitchItem(
                    title = stringResource(R.string.bob_enabled),
                    summary = stringResource(R.string.bob_desc),
                    checked = state.bobEnabled,
                    onCheckedChange = actions.onSetBob,
                )
            },
            {
                MaterialSettingsLink(
                    icon = Icons.Rounded.CropFree,
                    title = stringResource(R.string.holes_title),
                    value = settingsHolesValue(state.holeCount),
                    onClick = actions.onOpenHoles,
                )
            },
            {
                MaterialSettingsLink(
                    icon = Icons.Rounded.Visibility,
                    title = stringResource(R.string.icon_occlusion_title),
                    onClick = actions.onOpenIconOcclusion,
                )
            },
            {
                MaterialSettingsLink(
                    icon = Icons.Rounded.Palette,
                    title = stringResource(R.string.settings_appearance_title),
                    summary = stringResource(R.string.settings_appearance_hint),
                    onClick = actions.onOpenAppearance,
                )
            },
        )
    }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Box(Modifier.padding(horizontal = 12.dp).semantics(mergeDescendants = true) { heading() }) {
            SectionTitle(text = stringResource(section.title), padded = false)
        }
        SegmentedColumn(content = rows)
    }
}

@Composable
private fun MaterialPlaybackOrder(random: Boolean, onSelect: (Boolean) -> Unit) {
    Surface(
        shape = LocalListItemShapes.current?.shape ?: MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceColorAtElevation(1.dp),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(stringResource(R.string.order_label), style = MaterialTheme.typography.bodyLarge)
            Row(
                modifier = Modifier.fillMaxWidth().selectableGroup(),
                horizontalArrangement = Arrangement.spacedBy(ButtonGroupDefaults.ConnectedSpaceBetween),
            ) {
                ToggleButton(
                    checked = !random,
                    onCheckedChange = { if (it) onSelect(false) },
                    shapes = ButtonGroupDefaults.connectedLeadingButtonShapes(),
                    modifier = Modifier.weight(1f).semantics { role = Role.RadioButton },
                ) { Text(stringResource(R.string.order_sequential)) }
                ToggleButton(
                    checked = random,
                    onCheckedChange = { if (it) onSelect(true) },
                    shapes = ButtonGroupDefaults.connectedTrailingButtonShapes(),
                    modifier = Modifier.weight(1f).semantics { role = Role.RadioButton },
                ) { Text(stringResource(R.string.order_random)) }
            }
        }
    }
}

@Composable
private fun MaterialSettingsLink(
    icon: ImageVector? = null,
    title: String,
    summary: String? = null,
    value: String? = null,
    onClick: () -> Unit,
) {
    SegmentedListItem(
        onClick = onClick,
        leadingContent = icon?.let { { Icon(it, contentDescription = null) } },
        headlineContent = { Text(title) },
        supportingContent = summary?.let { { Text(it) } },
        trailingContent = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (value != null) {
                    Text(value, style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Icon(
                    Icons.AutoMirrored.Filled.KeyboardArrowRight,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
    )
}

@Composable
private fun MaterialPlaybackSlider(
    setting: PlaybackNumber,
    icon: ImageVector,
    state: SettingsUiState,
    actions: SettingsScreenActions,
) {
    val value = setting.value(state)
    val title = stringResource(setting.title)
    val unit = stringResource(setting.unit)
    var editing by rememberSaveable { mutableStateOf(false) }
    val haptic = LocalHapticFeedback.current
    SegmentedSliderItem(
        icon = icon,
        title = title,
        summary = stringResource(setting.summary),
        value = value.toFloat(),
        valueRange = setting.sliderRange,
        valueText = setting.displayValue(value),
        onClick = {
            editing = true
        },
        onValueChange = {
            val next = it.toInt()
            if (next != value) {
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                setting.update(actions, next)
            }
        },
    )

    if (editing) {
        NumberInputDialog(
            title = title,
            value = value,
            range = setting.range,
            unit = unit,
            onDismissRequest = { editing = false },
            onConfirm = { next -> if (next != value) setting.update(actions, next) },
        )
    }
}
