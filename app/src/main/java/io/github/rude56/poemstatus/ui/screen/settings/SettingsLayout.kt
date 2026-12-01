package io.github.rude56.poemstatus.ui.screen.settings

import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.rude56.poemstatus.R

internal val SettingsContentMaxWidth = 640.dp

internal enum class SettingsSection(@StringRes val title: Int) {
    PLAYBACK(R.string.settings_section_playback),
    PAUSE(R.string.settings_section_pause),
    DISPLAY(R.string.settings_section_display),
}

internal enum class PlaybackNumber(
    @StringRes val title: Int,
    @StringRes val summary: Int,
    @StringRes val unit: Int,
    val range: IntRange,
) {
    SPEED(R.string.speed_label, R.string.settings_speed_hint, R.string.px_per_second, 40..480),
    CLOCK(R.string.clock_label, R.string.settings_clock_hint, R.string.seconds, 0..600);

    val sliderRange = range.first.toFloat()..range.last.toFloat()

    fun value(state: SettingsUiState): Int = when (this) {
        SPEED -> state.speedPx
        CLOCK -> state.clockSeconds
    }

    fun update(actions: SettingsScreenActions, value: Int) = when (this) {
        SPEED -> actions.onSetSpeed(value)
        CLOCK -> actions.onSetClock(value)
    }

    @Composable
    fun displayValue(value: Int): String = when (this) {
        SPEED -> stringResource(R.string.summary_speed_value, value)
        CLOCK -> if (value == 0) stringResource(R.string.summary_clock_zero)
        else stringResource(R.string.summary_seconds_value, value)
    }
}

@Composable
internal fun settingsHolesValue(count: Int): String = if (count == 0) {
    stringResource(R.string.overview_not_set)
} else {
    stringResource(R.string.settings_holes_configured, count)
}
