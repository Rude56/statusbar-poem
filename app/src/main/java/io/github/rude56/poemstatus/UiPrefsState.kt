package io.github.rude56.poemstatus

import androidx.compose.runtime.Immutable
import io.github.rude56.poemstatus.ui.UiMode
import io.github.rude56.poemstatus.ui.theme.AppSettings

/** The only input to the activity's loading/content branch. */
@Immutable
internal data class UiState(val prefs: UiPrefsState, val ready: Boolean = false)

@Immutable
data class UiPrefsState(
    val appSettings: AppSettings,
    val uiMode: UiMode,
    val enableBlur: Boolean,
    val enableFloatingBottomBar: Boolean,
    val enableFloatingBottomBarBlur: Boolean,
    val enablePredictiveBack: Boolean,
    val enableSwipeDismiss: Boolean,
    val pageScale: Float,
)
