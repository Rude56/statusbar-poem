package io.github.rude56.poemstatus.ui.screen.about

import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import io.github.rude56.poemstatus.AppState
import io.github.rude56.poemstatus.BuildConfig
import io.github.rude56.poemstatus.R
import io.github.rude56.poemstatus.ui.LocalUiMode
import io.github.rude56.poemstatus.ui.UiMode
import io.github.rude56.poemstatus.ui.navigation3.LocalNavigator
import io.github.rude56.poemstatus.ui.util.DebugLogRecording

const val REPO_URL = "https://github.com/Rude56/statusbar-poem"

@Composable
fun AboutScreen() {
    val navigator = LocalNavigator.current
    val uriHandler = LocalUriHandler.current
    val cfg = AppState.config.value
    val export = rememberLogExport()

    val state = AboutUiState(
        appName = stringResource(R.string.app_name),
        versionName = stringResource(R.string.app_version_value, BuildConfig.VERSION_NAME, BuildConfig.VERSION_CODE),
        recording = cfg.debugLog,
        exporting = export.busy,
        links = listOf(
            AboutLink(
                title = stringResource(R.string.about_repo_title),
                summary = REPO_URL,
                url = REPO_URL,
            ),
        ),
    )

    val actions = AboutActions(
        onBack = { navigator.pop() },

        onOpenLink = { url -> runCatching { uriHandler.openUri(url) } },
        onSetRecording = DebugLogRecording::setEnabled,
        onExportLog = export.save,
    )

    when (LocalUiMode.current) {
        UiMode.Miuix -> AboutMiuix(state, actions)
        UiMode.Material -> AboutMaterial(state, actions)
    }
}
