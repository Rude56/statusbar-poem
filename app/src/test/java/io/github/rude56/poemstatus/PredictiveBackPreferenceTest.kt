package io.github.rude56.poemstatus

import androidx.navigationevent.NavigationEvent
import androidx.navigationevent.NavigationEventDispatcher
import androidx.navigationevent.NavigationEventHandler
import androidx.navigationevent.NavigationEventInfo
import androidx.navigationevent.NavigationEventInput
import io.github.rude56.poemstatus.ui.navigation3.CompletionOnlyBackDispatcher
import org.junit.Assert.assertEquals
import org.junit.Test

class PredictiveBackPreferenceTest {
    @Test
    fun turningOffPredictiveBackDoesNotPreviewOrCommitACancelledGesture() {
        val parent = NavigationEventDispatcher()
        val platform = TestInput()
        val page = PageHandler()
        val app = CompletionOnlyBackDispatcher(parent)
        parent.addInput(platform)
        app.attach()
        app.navigationEventDispatcher.addHandler(page)

        platform.start()
        platform.progress()
        platform.cancel()
        assertEquals(0, page.started)
        assertEquals(0, page.progressed)
        assertEquals(0, page.completed)

        platform.start()
        platform.progress()
        platform.complete()
        platform.complete() // A button press is also a completed event without progress.
        assertEquals(0, page.started)
        assertEquals(0, page.progressed)
        assertEquals(2, page.completed)
        app.dispose()
        parent.dispose()
    }

    @Test
    fun committedBackStillUsesTheCurrentHandlerAndLeavesRootFallbackAlone() {
        val parent = NavigationEventDispatcher()
        val platform = TestInput()
        val rootFallback = PageHandler()
        val page = PageHandler()
        val overlay = PageHandler()
        parent.addHandler(rootFallback)
        parent.addInput(platform)
        val app = CompletionOnlyBackDispatcher(parent)
        app.attach()
        app.navigationEventDispatcher.addHandler(page)
        app.navigationEventDispatcher.addHandler(overlay, NavigationEventDispatcher.PRIORITY_OVERLAY)
        platform.complete()
        assertEquals(1, overlay.completed)
        assertEquals(0, page.completed)
        assertEquals(0, rootFallback.completed)

        overlay.isBackEnabled = false
        platform.complete()
        assertEquals(1, page.completed)
        page.isBackEnabled = false
        platform.complete()
        assertEquals(1, rootFallback.completed)
        app.dispose()
        parent.dispose()
    }

    private class TestInput : NavigationEventInput() {
        fun start() = dispatchOnBackStarted(NavigationEvent(NavigationEvent.EDGE_LEFT, 0f))
        fun progress() = dispatchOnBackProgressed(NavigationEvent(NavigationEvent.EDGE_LEFT, 0.5f))
        fun cancel() = dispatchOnBackCancelled()
        fun complete() = dispatchOnBackCompleted()
    }

    private class PageHandler : NavigationEventHandler<NavigationEventInfo>(NavigationEventInfo.None, true, false) {
        var started = 0
        var progressed = 0
        var completed = 0
        override fun onBackStarted(event: NavigationEvent) { started++ }
        override fun onBackProgressed(event: NavigationEvent) { progressed++ }
        override fun onBackCompleted() { completed++ }
    }
}
