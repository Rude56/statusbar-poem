package io.github.rude56.poemstatus.ui.screen.appearance

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.compose.dropUnlessResumed
import androidx.lifecycle.viewmodel.compose.viewModel
import com.materialkolor.PaletteStyle
import com.materialkolor.dynamiccolor.ColorSpec
import io.github.rude56.poemstatus.R
import io.github.rude56.poemstatus.ui.LocalUiMode
import io.github.rude56.poemstatus.ui.UiMode
import io.github.rude56.poemstatus.ui.component.material.NumberInputDialog as MaterialNumberInputDialog
import io.github.rude56.poemstatus.ui.component.miuix.NumberInputDialog as MiuixNumberInputDialog
import io.github.rude56.poemstatus.ui.navigation3.LocalNavigator
import io.github.rude56.poemstatus.ui.theme.ColorMode
import io.github.rude56.poemstatus.ui.viewmodel.SettingsViewModel
import kotlin.math.roundToInt

@Composable
fun AppearanceScreen() {
    val navigator = LocalNavigator.current
    val viewModel = viewModel<SettingsViewModel>()
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val state = AppearanceUiState(
        uiMode = uiState.uiMode,
        colorMode = uiState.colorMode,
        miuixMonet = uiState.miuixMonet,
        keyColor = uiState.keyColor,
        paletteStyle = remember(uiState.colorStyle) { uiState.paletteStyle },
        colorSpec = remember(uiState.colorSpec) { uiState.specVersion },
        enableBlur = uiState.enableBlur,
        enableFloatingBottomBar = uiState.enableFloatingBottomBar,
        enableFloatingBottomBarBlur = uiState.enableFloatingBottomBarBlur,
        enablePredictiveBack = uiState.enablePredictiveBack,
        enableSwipeDismiss = uiState.enableSwipeDismiss,
        pageScale = uiState.pageScale,
    )

    var editingPageScale by rememberSaveable { mutableStateOf(false) }
    val actions = AppearanceActions(
        onBack = dropUnlessResumed { navigator.pop() },
        onSetUiMode = { index ->
            viewModel.setUiMode(if (index == 0) UiMode.Material.value else UiMode.Miuix.value)
        },
        onSetColorMode = viewModel::setColorMode,
        onSetMiuixMonet = viewModel::setMiuixMonet,
        onSetKeyColor = viewModel::setKeyColor,
        onSetColorStyle = viewModel::setColorStyle,
        onSetColorSpec = viewModel::setColorSpec,
        onSetEnableBlur = viewModel::setEnableBlur,
        onSetEnableFloatingBottomBar = viewModel::setEnableFloatingBottomBar,
        onSetEnableFloatingBottomBarBlur = viewModel::setEnableFloatingBottomBarBlur,
        onSetEnablePredictiveBack = viewModel::setEnablePredictiveBack,
        onSetEnableSwipeDismiss = viewModel::setEnableSwipeDismiss,
        onEditPageScale = { editingPageScale = true },
    )

    val dismissPageScale = { editingPageScale = false }
    val savePageScale: (Int) -> Unit = { percent ->
        if (percent != state.pageScalePercent) viewModel.setPageScale(percent / 100f)
    }
    when (LocalUiMode.current) {
        UiMode.Miuix -> {
            AppearanceMiuix(state, actions)
            MiuixNumberInputDialog(
                show = editingPageScale,
                title = stringResource(R.string.settings_page_scale),
                value = state.pageScalePercent,
                range = pageScaleRange,
                unit = "%",
                onDismissRequest = dismissPageScale,
                onConfirm = savePageScale,
            )
        }
        UiMode.Material -> {
            AppearanceMaterial(state, actions)
            if (editingPageScale) {
                MaterialNumberInputDialog(
                    title = stringResource(R.string.settings_page_scale),
                    value = state.pageScalePercent,
                    range = pageScaleRange,
                    unit = "%",
                    onDismissRequest = dismissPageScale,
                    onConfirm = savePageScale,
                )
            }
        }
    }
}

private val pageScaleRange = 80..110

internal val AppearanceUiState.pageScalePercent: Int
    get() = (pageScale * 100).roundToInt().coerceIn(pageScaleRange)

val UiModeLabels = listOf("Material", "Miuix")

@Immutable
data class AppearanceUiState(
    val uiMode: String,
    val colorMode: ColorMode,
    val miuixMonet: Boolean,
    val keyColor: Int,
    val paletteStyle: PaletteStyle,
    val colorSpec: ColorSpec.SpecVersion,
    val enableBlur: Boolean,
    val enableFloatingBottomBar: Boolean,
    val enableFloatingBottomBarBlur: Boolean,
    val enablePredictiveBack: Boolean,
    val enableSwipeDismiss: Boolean,
    val pageScale: Float,
)

@Immutable
data class AppearanceActions(
    val onBack: () -> Unit,
    val onSetUiMode: (Int) -> Unit,
    val onSetColorMode: (ColorMode) -> Unit,
    val onSetMiuixMonet: (Boolean) -> Unit,
    val onSetKeyColor: (Int) -> Unit,
    val onSetColorStyle: (String) -> Unit,
    val onSetColorSpec: (String) -> Unit,
    val onSetEnableBlur: (Boolean) -> Unit,
    val onSetEnableFloatingBottomBar: (Boolean) -> Unit,
    val onSetEnableFloatingBottomBarBlur: (Boolean) -> Unit,
    val onSetEnablePredictiveBack: (Boolean) -> Unit,
    val onSetEnableSwipeDismiss: (Boolean) -> Unit,
    val onEditPageScale: () -> Unit,
)
