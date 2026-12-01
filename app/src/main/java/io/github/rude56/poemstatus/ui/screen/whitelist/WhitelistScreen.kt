package io.github.rude56.poemstatus.ui.screen.whitelist

import android.content.Context
import android.content.pm.ApplicationInfo
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.rude56.poemstatus.PauseAppInventory
import io.github.rude56.poemstatus.AppState
import io.github.rude56.poemstatus.ui.LocalUiMode
import io.github.rude56.poemstatus.ui.UiMode
import io.github.rude56.poemstatus.ui.navigation3.LocalNavigator
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private var cachedCatalog = WhitelistCatalog()

@Composable
fun WhitelistScreen() {
    val context = LocalContext.current.applicationContext
    val navigator = LocalNavigator.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val whitelist = AppState.config.value.whitelist
    var query by rememberSaveable { mutableStateOf("") }
    var catalog by remember { mutableStateOf(cachedCatalog) }
    var retry by remember { mutableIntStateOf(0) }
    val changes by PauseAppInventory.changes.collectAsStateWithLifecycle()
    LaunchedEffect(context, lifecycle, retry, changes) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            val previous = catalog.copy(failed = false)
            catalog = previous
            val refreshed = withContext(Dispatchers.IO) { previous.loaded(loadApps(context)) }
            catalog = refreshed
            if (!refreshed.failed) cachedCatalog = refreshed
        }
    }

    val selected = remember(catalog.apps, whitelist) { catalog.selectedPackages(whitelist) }
    val filtered = remember(catalog.apps, query, selected) { catalog.filtered(query, selected) }
    val state = WhitelistUiState(
        apps = filtered,
        selected = selected,
        query = query,
        loading = catalog.apps == null && !catalog.failed,
        failed = catalog.failed,
        hasApps = catalog.apps?.isNotEmpty() == true,
    )
    val actions = WhitelistActions(
        onBack = { navigator.pop() },
        onQueryChange = { query = it },
        onRetry = { retry++ },
        onToggle = { pkg, checked ->
            val latest = AppState.config.value
            updatedWhitelist(latest.whitelist, pkg, checked)?.let { nextWhitelist ->
                AppState.persist(context, latest.copy().apply { this.whitelist = nextWhitelist })
            }
        },
    )
    when (LocalUiMode.current) {
        UiMode.Miuix -> WhitelistMiuix(state, actions)
        UiMode.Material -> WhitelistMaterial(state, actions)
    }
}

private fun loadApps(context: Context): List<WhitelistApp>? {
    val pm = context.packageManager
    val apps = PauseAppInventory.refreshList(context) ?: return null
    return apps.distinctBy { it.packageName }.map { info: ApplicationInfo ->
        val label = try {
            pm.getApplicationLabel(info).toString().ifBlank { info.packageName }
        } catch (_: RuntimeException) {
            info.packageName
        }
        WhitelistApp(info.packageName, label)
    }
}
