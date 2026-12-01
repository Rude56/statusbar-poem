package io.github.rude56.poemstatus.ui.screen.home

import androidx.compose.runtime.Immutable
import io.github.rude56.poemstatus.PoemEngine
import io.github.rude56.poemstatus.R

@Immutable
data class HomeUiState(
    val playbackPhase: PoemEngine.State? = null,
    val enabled: Boolean = false,
    val totalPoems: Int = 0,

    val enabledPoems: Int = 0,
    val speedPx: Int = 120,
    val clockSeconds: Int = 30,
    val randomOrder: Boolean = false,
    val holeCount: Int = 0,
    val holeEnabledCount: Int = 0,
    val whitelistCount: Int = 0,
    val lockscreenPause: Boolean = false,
    val landscapePause: Boolean = false,
) {

    val pauseSummary: Int get() = when {
        lockscreenPause && landscapePause -> R.string.summary_pause_both
        lockscreenPause -> R.string.summary_pause_lock
        landscapePause -> R.string.summary_pause_landscape
        else -> R.string.summary_pause_none
    }

    val connected: Boolean get() = playbackPhase != null

    val tone: HomeTone
        get() = when {
            !enabled -> HomeTone.OFF
            !connected -> HomeTone.NOT_CONNECTED
            totalPoems == 0 -> HomeTone.EMPTY_LIBRARY
            enabledPoems == 0 -> HomeTone.NO_POEMS
            playbackPhase == PoemEngine.State.CRAWL -> HomeTone.PLAYING
            playbackPhase == PoemEngine.State.CLOCK -> HomeTone.CLOCK
            else -> HomeTone.WAITING
        }
}

enum class HomeTone(val title: Int, val description: Int? = null) {
    NOT_CONNECTED(R.string.status_not_connected, R.string.status_not_connected_desc),
    OFF(R.string.status_off, R.string.status_off_desc),
    EMPTY_LIBRARY(R.string.overview_empty, R.string.empty_library_hint),
    NO_POEMS(R.string.status_no_poems, R.string.status_no_poems_desc),
    PLAYING(R.string.status_ok),
    CLOCK(R.string.status_clock, R.string.status_clock_desc),
    WAITING(R.string.status_waiting),
}

@Immutable
data class HomeActions(

    val onOpenStatus: () -> Unit,

    val onOpenAbout: () -> Unit,
)
