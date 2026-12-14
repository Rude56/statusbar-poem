package io.github.rude56.poemstatus.ui.screen.home

import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.platform.LocalContext
import io.github.rude56.poemstatus.PauseAppInventory
import io.github.rude56.poemstatus.effectivePackages
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import io.github.rude56.poemstatus.AppState
import io.github.rude56.poemstatus.ConfigProvider
import io.github.rude56.poemstatus.PoemLibrary
import io.github.rude56.poemstatus.ui.LocalUiMode
import io.github.rude56.poemstatus.ui.UiMode
import io.github.rude56.poemstatus.ui.component.bottombar.BottomBarDestination
import io.github.rude56.poemstatus.ui.component.bottombar.TabScrollEffect
import io.github.rude56.poemstatus.ui.navigation3.LocalNavigator
import io.github.rude56.poemstatus.ui.navigation3.Route

@Composable
fun HomeScreen(bottomInnerPadding: Dp = 0.dp) {
    val navigator = LocalNavigator.current
    val cfg = AppState.config.value
    val poems = AppState.poems.value
    val enabledPoems = remember(poems) { poems.count { it.enabled } }
    val holes = AppState.holes
    val phase by ConfigProvider.playbackState().collectAsStateWithLifecycle()

    val context = LocalContext.current.applicationContext
    val names by PauseAppInventory.visibleNames.collectAsStateWithLifecycle()
    val changes by PauseAppInventory.changes.collectAsStateWithLifecycle()
    LaunchedEffect(changes, cfg.whitelist.isEmpty()) {
        if (cfg.whitelist.isNotEmpty()) withContext(Dispatchers.IO) { PauseAppInventory.preload(context) }
    }
    val pauseCount = remember(cfg.whitelist, names) { effectivePackages(cfg.whitelist, names).size }

    val state = HomeUiState(
        playbackPhase = phase,
        enabled = cfg.enabled,
        totalPoems = poems.size,
        enabledPoems = enabledPoems,
        speedPx = cfg.speedPx,
        clockSeconds = cfg.clockSeconds,
        randomOrder = PoemLibrary.ORDER_RANDOM.equals(cfg.orderMode),
        holeCount = holes.size,
        holeEnabledCount = holes.count { it.enabled },
        whitelistCount = pauseCount,
        lockscreenPause = cfg.lockscreenPause,
        landscapePause = cfg.landscapePause,
    )

    val actions = HomeActions(
        onOpenStatus = { navigator.push(Route.Status) },
        onOpenAbout = { navigator.push(Route.About) },
    )

    when (LocalUiMode.current) {
        UiMode.Miuix -> {
            val listState = rememberLazyListState()
            TabScrollEffect(BottomBarDestination.Home) { listState.animateScrollToItem(0) }
            HomeMiuix(state, actions, bottomInnerPadding, listState)
        }
        UiMode.Material -> {
            val scrollState = rememberScrollState()
            TabScrollEffect(BottomBarDestination.Home) { scrollState.animateScrollTo(0) }
            HomeMaterial(state, actions, bottomInnerPadding, scrollState)
        }
    }
}
