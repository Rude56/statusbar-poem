package io.github.rude56.poemstatus

import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerDefaults
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigationevent.NavigationEventInfo
import androidx.navigationevent.compose.NavigationBackHandler
import androidx.navigationevent.compose.rememberNavigationEventState
import io.github.rude56.poemstatus.ui.HoleDraftHolder
import io.github.rude56.poemstatus.ui.HoleFrameOverlay
import io.github.rude56.poemstatus.ui.LocalUiMode
import io.github.rude56.poemstatus.ui.UiMode
import io.github.rude56.poemstatus.ui.component.bottombar.BottomBar
import io.github.rude56.poemstatus.ui.component.bottombar.LocalMainPagerState
import io.github.rude56.poemstatus.ui.component.bottombar.MainPagerConfig
import io.github.rude56.poemstatus.ui.component.bottombar.MainPagerState
import io.github.rude56.poemstatus.ui.component.bottombar.SideRail
import io.github.rude56.poemstatus.ui.component.bottombar.rememberMainPagerState
import io.github.rude56.poemstatus.ui.component.bottombar.useNavigationRail
import io.github.rude56.poemstatus.ui.navigation3.LocalNavigator
import io.github.rude56.poemstatus.ui.navigation3.Navigator
import io.github.rude56.poemstatus.ui.navigation3.PredictiveBackPreference
import io.github.rude56.poemstatus.ui.navigation3.Route
import io.github.rude56.poemstatus.ui.navigation3.rememberNavigator
import io.github.rude56.poemstatus.ui.screen.about.AboutScreen
import io.github.rude56.poemstatus.ui.screen.appearance.AppearanceScreen
import io.github.rude56.poemstatus.ui.screen.edit.HoleEditScreen
import io.github.rude56.poemstatus.ui.screen.edit.PoemEditScreen
import io.github.rude56.poemstatus.ui.screen.holes.CutoutScreen
import io.github.rude56.poemstatus.ui.screen.settings.IconOcclusionScreen
import io.github.rude56.poemstatus.ui.screen.home.HomeScreen
import io.github.rude56.poemstatus.ui.screen.library.LibraryScreen
import io.github.rude56.poemstatus.ui.screen.settings.SettingsScreen
import io.github.rude56.poemstatus.ui.screen.status.StatusScreen
import io.github.rude56.poemstatus.ui.screen.whitelist.WhitelistScreen
import io.github.rude56.poemstatus.ui.theme.LocalColorMode
import io.github.rude56.poemstatus.ui.theme.LocalEnableBlur
import io.github.rude56.poemstatus.ui.theme.LocalEnableFloatingBottomBar
import io.github.rude56.poemstatus.ui.theme.LocalEnableFloatingBottomBarBlur
import io.github.rude56.poemstatus.ui.theme.TemplateTheme
import io.github.rude56.poemstatus.ui.util.rememberBlurBackdrop
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.blur.layerBackdrop
import top.yukonga.miuix.kmp.blur.rememberLayerBackdrop
import top.yukonga.miuix.kmp.nav.core.NavDisplay
import top.yukonga.miuix.kmp.nav.core.NavDisplayEffects
import top.yukonga.miuix.kmp.nav.core.rememberNavSystemCornerRadius
import top.yukonga.miuix.kmp.nav.transition.NavSwipeDirection
import top.yukonga.miuix.kmp.theme.MiuixTheme

internal val LocalShowToast = staticCompositionLocalOf<(String) -> Unit> {
    error("LocalShowToast not provided")
}

class MainActivity : ComponentActivity() {
    private val ui by viewModels<UiPrefsViewModel>()
    private var currentToast: Toast? = null

    private fun showToast(message: String) {
        if (!lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) return
        currentToast?.cancel()
        currentToast = Toast.makeText(applicationContext, message, Toast.LENGTH_SHORT).also { it.show() }
    }

    override fun onStop() {
        currentToast?.cancel()
        currentToast = null
        super.onStop()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.setBackgroundDrawableResource(ui.state.value.prefs.appSettings.colorMode.windowBackgroundRes)
        setContent {
            val state by ui.state.collectAsStateWithLifecycle()
            val prefs = state.prefs
            val darkMode = prefs.appSettings.colorMode.isDark ||
                (prefs.appSettings.colorMode.isSystem && isSystemInDarkTheme())
            DisposableEffect(darkMode) {
                enableEdgeToEdge(
                    statusBarStyle = SystemBarStyle.auto(
                        android.graphics.Color.TRANSPARENT,
                        android.graphics.Color.TRANSPARENT,
                    ) { darkMode },
                    navigationBarStyle = SystemBarStyle.auto(
                        android.graphics.Color.TRANSPARENT,
                        android.graphics.Color.TRANSPARENT,
                    ) { darkMode },
                )
                window.isNavigationBarContrastEnforced = false
                onDispose { }
            }

            AppContent(state)
        }
    }

    @Composable
    private fun AppContent(state: UiState) {
        if (state.ready) {
            val prefs = state.prefs
            val uiMode = prefs.uiMode
            val navigator = rememberNavigator()
            val systemDensity = LocalDensity.current
            val density = remember(systemDensity, prefs.pageScale) {
                Density(systemDensity.density * prefs.pageScale, systemDensity.fontScale)
            }

            CompositionLocalProvider(
                LocalNavigator provides navigator,
                LocalShowToast provides ::showToast,
                LocalDensity provides density,
                LocalColorMode provides prefs.appSettings.colorMode.value,
                LocalEnableBlur provides prefs.enableBlur,
                LocalEnableFloatingBottomBar provides prefs.enableFloatingBottomBar,
                LocalEnableFloatingBottomBarBlur provides prefs.enableFloatingBottomBarBlur,
                LocalUiMode provides uiMode,
            ) {
                TemplateTheme(appSettings = prefs.appSettings, uiMode = uiMode) {
                    val swipeDismiss = if (prefs.enableSwipeDismiss) {
                        NavSwipeDirection.LeftToRight
                    } else {
                        NavSwipeDirection.None
                    }

                    val mainScreenEntry = @Composable {
                        MainScreen()
                    }

                    val navDisplay = @Composable {
                        Box(Modifier.fillMaxSize()) {
                            NavDisplay(
                                backStack = navigator.backStack,
                                effects = NavDisplayEffects(cornerClipRadius = rememberNavSystemCornerRadius()),
                                onBack = { navigator.pop() },
                            ) {

                                entry<Route.Main>(swipeDismiss = NavSwipeDirection.None) { mainScreenEntry() }
                                entry<Route.Status>(swipeDismiss = swipeDismiss) { StatusScreen() }
                                entry<Route.Appearance>(swipeDismiss = swipeDismiss) { AppearanceScreen() }
                                entry<Route.Holes>(swipeDismiss = swipeDismiss) { CutoutScreen() }
                                entry<Route.IconOcclusion>(swipeDismiss = swipeDismiss) { IconOcclusionScreen() }
                                entry<Route.HoleEdit>(swipeDismiss = swipeDismiss) { key ->
                                    HoleEditScreen(slot = key.slot)
                                }

                                entry<Route.HoleNew>(swipeDismiss = swipeDismiss) {
                                    HoleEditScreen(slot = null)
                                }
                                entry<Route.Whitelist>(swipeDismiss = swipeDismiss) { WhitelistScreen() }
                                entry<Route.About>(swipeDismiss = swipeDismiss) { AboutScreen() }
                                entry<Route.PoemEdit>(swipeDismiss = swipeDismiss) { key ->
                                    PoemEditScreen(poemId = key.poemId)
                                }
                            }

                            val topRoute = navigator.backStack.lastOrNull()
                            if (topRoute == Route.Holes || topRoute is Route.HoleEdit ||
                                topRoute == Route.HoleNew
                            ) {
                                HoleFrameOverlay(
                                    holes = AppState.holes,
                                    draft = HoleDraftHolder.draft,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .align(Alignment.TopCenter),
                                )
                            }
                        }
                    }

                    PredictiveBackPreference(enabled = prefs.enablePredictiveBack) {
                        when (uiMode) {
                            UiMode.Material -> Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) { navDisplay() }
                            UiMode.Miuix -> Scaffold { navDisplay() }
                        }
                    }
                }
            }
        } else {
            val background = colorResource(state.prefs.appSettings.colorMode.windowBackgroundRes)
            Box(Modifier.fillMaxSize().background(background))
        }
    }
}

@Composable
fun MainScreen() {
    val navigator = LocalNavigator.current
    val enableBlur = LocalEnableBlur.current
    val enableFloatingBottomBar = LocalEnableFloatingBottomBar.current
    val enableFloatingBottomBarBlur = LocalEnableFloatingBottomBarBlur.current
    val useNavigationRail = useNavigationRail(enableFloatingBottomBar)
    val pagerState = rememberPagerState(initialPage = 0, pageCount = { MainPagerConfig.PAGE_COUNT })
    val mainPagerState = rememberMainPagerState(pagerState, animatePageChanges = !useNavigationRail)
    val uiMode = LocalUiMode.current
    val surfaceColor = when (uiMode) {
        UiMode.Material -> MaterialTheme.colorScheme.surface
        UiMode.Miuix -> MiuixTheme.colorScheme.surface
    }
    val blurBackdrop = rememberBlurBackdrop(enableBlur)
    val backdrop = rememberLayerBackdrop {
        drawRect(surfaceColor)
        drawContent()
    }

    val settledPage = mainPagerState.pagerState.settledPage
    LaunchedEffect(settledPage) {

        mainPagerState.syncPage()
    }

    val currentPage = mainPagerState.pagerState.currentPage
    LaunchedEffect(currentPage) {
        mainPagerState.syncPage()
    }

    MainScreenBackHandler(mainPagerState, navigator)
    CompositionLocalProvider(LocalMainPagerState provides mainPagerState) {
        val pagerContent = @Composable { bottomInnerPadding: Dp ->
            Box(modifier = if (blurBackdrop != null) Modifier.layerBackdrop(blurBackdrop) else Modifier) {
                HorizontalPager(
                    modifier = Modifier.then(
                        if (enableFloatingBottomBar && enableFloatingBottomBarBlur) {
                            Modifier.layerBackdrop(backdrop)
                        } else {
                            Modifier
                        },
                    ),
                    state = mainPagerState.pagerState,
                    beyondViewportPageCount = 1,
                    overscrollEffect = null,
                    flingBehavior = PagerDefaults.flingBehavior(state = mainPagerState.pagerState),
                ) { page ->
                    when (page) {
                        0 -> HomeScreen(bottomInnerPadding = bottomInnerPadding)
                        1 -> LibraryScreen(bottomInnerPadding = bottomInnerPadding)
                        2 -> SettingsScreen(bottomInnerPadding = bottomInnerPadding)
                    }
                }
            }
        }

        if (useNavigationRail) {
            val startInsets = WindowInsets.systemBars.union(WindowInsets.displayCutout)
                .only(WindowInsetsSides.Start)
            val navBarBottomPadding = WindowInsets.systemBars.asPaddingValues().calculateBottomPadding()

            when (uiMode) {
                UiMode.Material -> Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    Row {
                        SideRail()
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .consumeWindowInsets(startInsets),
                        ) {
                            pagerContent(navBarBottomPadding)
                        }
                    }
                }

                UiMode.Miuix -> Scaffold { _ ->
                    Row {
                        SideRail()
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .consumeWindowInsets(startInsets),
                        ) {
                            pagerContent(navBarBottomPadding)
                        }
                    }
                }
            }
        } else {
            val bottomBar = @Composable {
                Box(modifier = Modifier.fillMaxWidth()) {
                    BottomBar(
                        blurBackdrop = blurBackdrop,
                        backdrop = backdrop,
                        modifier = Modifier.align(Alignment.BottomCenter),
                    )
                }
            }

            when (uiMode) {
                UiMode.Material -> androidx.compose.material3.Scaffold(bottomBar = bottomBar) { innerPadding ->
                    pagerContent(innerPadding.calculateBottomPadding())
                }

                UiMode.Miuix -> Scaffold(bottomBar = bottomBar) { innerPadding ->
                    pagerContent(innerPadding.calculateBottomPadding())
                }
            }
        }
    }
}

@Composable
private fun MainScreenBackHandler(
    mainState: MainPagerState,
    navController: Navigator,
) {
    val isPagerBackHandlerEnabled by remember {
        derivedStateOf {
            navController.current() is Route.Main &&
                navController.backStackSize() == 1 &&
                mainState.selectedPage != 0
        }
    }

    val navEventState = rememberNavigationEventState(NavigationEventInfo.None)

    NavigationBackHandler(
        state = navEventState,
        isBackEnabled = isPagerBackHandlerEnabled,
        onBackCompleted = {
            mainState.animateToPage(0)
        },
    )
}
