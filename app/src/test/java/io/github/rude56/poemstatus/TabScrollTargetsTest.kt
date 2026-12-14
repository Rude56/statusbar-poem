package io.github.rude56.poemstatus

import androidx.compose.foundation.pager.PagerState
import io.github.rude56.poemstatus.ui.component.bottombar.BottomBarDestination.Home
import io.github.rude56.poemstatus.ui.component.bottombar.BottomBarDestination.Library
import io.github.rude56.poemstatus.ui.component.bottombar.MainPagerState
import io.github.rude56.poemstatus.ui.component.bottombar.TabScrollTargets
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

class TabScrollTargetsTest {
    @Test fun selectionFeedbackDoesNotActLikeAnExplicitRepeatClick() = runBlocking {
        val pager = PagerState(currentPage = Library.ordinal, pageCount = { 3 })
        val state = MainPagerState(pager, this, animatePageChanges = false)
        var clicks = 0
        state.scrollTargets.bind(Library) { clicks++ }
        state.animateToPage(Library.ordinal)
        assertEquals(0, clicks)
        state.onTabClick(Library.ordinal)
        assertEquals(1, clicks)
    }

    @Test fun pagerFeedbackDoesNotReselectButExplicitTapDoes() = runBlocking {
        val pager = PagerState(currentPage = Library.ordinal, pageCount = { 3 })
        val state = MainPagerState(pager, this, animatePageChanges = false)
        val clicks = mutableListOf<String>()
        state.scrollTargets.bind(Library) { clicks.add("library") }

        // Following the already-selected pager page is state feedback, not a user click.
        state.syncPage()
        state.animateToPage(Library.ordinal)
        assertEquals(emptyList<String>(), clicks)

        state.onTabClick(Library.ordinal)
        assertEquals(listOf("library"), clicks)
        state.onTabClick(Library.ordinal)
        assertEquals(listOf("library", "library"), clicks)
    }

    @Test fun lateDisposalCannotUnbindTheReplacementEvenWithTheSameCallback() {
        val targets = TabScrollTargets()
        var calls = 0
        val scroll = { calls += 1 }
        val disposeFirst = targets.bind(Home, scroll)
        val disposeSecond = targets.bind(Home, scroll)
        disposeFirst()
        targets.scrollToTop(Home)
        assertEquals(1, calls)
        disposeSecond()
        targets.scrollToTop(Home)
        assertEquals(1, calls)
    }

    @Test fun returningPageAndOtherSessionsHaveIndependentTargets() {
        val first = TabScrollTargets()
        val second = TabScrollTargets()
        val calls = mutableListOf<String>()
        val leave = first.bind(Home) { calls.add("old") }
        first.bind(Library) { calls.add("library") }
        second.bind(Home) { calls.add("second") }
        first.scrollToTop(Home)
        leave()
        first.scrollToTop(Home)
        first.scrollToTop(Library)
        first.bind(Home) { calls.add("new") }
        second.scrollToTop(Home)
        first.scrollToTop(Home)
        assertEquals(listOf("old", "library", "second", "new"), calls)
    }
}
