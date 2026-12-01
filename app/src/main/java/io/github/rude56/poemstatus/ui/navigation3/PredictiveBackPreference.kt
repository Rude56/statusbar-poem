package io.github.rude56.poemstatus.ui.navigation3

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.navigationevent.NavigationEventDispatcher
import androidx.navigationevent.NavigationEventDispatcherOwner
import androidx.navigationevent.NavigationEventHandler
import androidx.navigationevent.NavigationEventInfo
import androidx.navigationevent.NavigationEventInput
import androidx.navigationevent.compose.LocalNavigationEventDispatcherOwner

@Composable
internal fun PredictiveBackPreference(enabled: Boolean, content: @Composable () -> Unit) {
    val platformOwner = checkNotNull(LocalNavigationEventDispatcherOwner.current)
    val completionOnly = remember(platformOwner) {
        CompletionOnlyBackDispatcher(platformOwner.navigationEventDispatcher)
    }
    DisposableEffect(completionOnly) {
        completionOnly.attach()
        onDispose { completionOnly.dispose() }
    }
    CompositionLocalProvider(
        LocalNavigationEventDispatcherOwner provides if (enabled) platformOwner else completionOnly,
        content = content,
    )
}

/** Keep normal back dispatch and handler priority, without sending gesture progress to pages. */
internal class CompletionOnlyBackDispatcher(
    private val parent: NavigationEventDispatcher,
) : NavigationEventDispatcherOwner {
    override val navigationEventDispatcher = NavigationEventDispatcher()

    private val handler: NavigationEventHandler<NavigationEventInfo> =
        object : NavigationEventHandler<NavigationEventInfo>(NavigationEventInfo.None, false, false) {
            override fun onBackCompleted() {
                input.completeBack()
            }
        }
    private val input = object : NavigationEventInput() {
        override fun onHasEnabledHandlersChanged(hasEnabledHandlers: Boolean) {
            handler.isBackEnabled = hasEnabledHandlers
        }

        fun completeBack() = dispatchOnBackCompleted()
    }

    fun attach() {
        navigationEventDispatcher.addInput(input)
        parent.addHandler(handler)
    }

    fun dispose() {
        handler.remove()
        navigationEventDispatcher.dispose()
    }
}
