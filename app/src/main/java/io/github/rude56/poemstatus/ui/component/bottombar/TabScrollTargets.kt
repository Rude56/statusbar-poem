package io.github.rude56.poemstatus.ui.component.bottombar

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import kotlinx.coroutines.launch

/** Each pager owns its targets, including any pages composed just outside the viewport. */
internal class TabScrollTargets {
    private class Target(val scroll: () -> Unit)
    private val targets = mutableMapOf<BottomBarDestination, Target>()

    fun bind(tab: BottomBarDestination, scroll: () -> Unit): () -> Unit {
        val target = Target(scroll)
        targets[tab] = target
        // An outgoing layout can be disposed after its replacement has registered.
        return { targets.remove(tab, target) }
    }

    fun scrollToTop(tab: BottomBarDestination) {
        targets[tab]?.scroll()
    }
}

@Composable
internal fun TabScrollEffect(tab: BottomBarDestination, scrollToTop: suspend () -> Unit) {
    val targets = LocalMainPagerState.current.scrollTargets
    val scope = rememberCoroutineScope()
    val scroll by rememberUpdatedState(scrollToTop)
    DisposableEffect(targets, tab) {
        val unbind = targets.bind(tab) { scope.launch { scroll() } }
        onDispose(unbind)
    }
}
