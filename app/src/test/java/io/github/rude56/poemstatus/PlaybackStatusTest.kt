package io.github.rude56.poemstatus

import android.os.IBinder
import io.github.rude56.poemstatus.PoemEngine.State
import io.github.rude56.poemstatus.ui.screen.home.HomeTone
import io.github.rude56.poemstatus.ui.screen.home.HomeUiState
import java.lang.reflect.Proxy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackStatusTest {
    private val store = PlaybackStatusStore()

    private fun home() = HomeUiState(
        playbackPhase = store.state().value,
        enabled = true,
        totalPoems = 1,
        enabledPoems = 1,
    )

    @Test
    fun pauseSummaryReflectsTheTwoSwitchesIndependentlyOfSelectedApps() {
        val state = home().copy(whitelistCount = 3)
        assertEquals(R.string.summary_pause_none, state.pauseSummary)
        assertEquals(R.string.summary_pause_lock, state.copy(lockscreenPause = true).pauseSummary)
        assertEquals(R.string.summary_pause_landscape, state.copy(landscapePause = true).pauseSummary)
        assertEquals(R.string.summary_pause_both, state.copy(lockscreenPause = true, landscapePause = true).pauseSummary)
    }

    @Test
    fun systemUiRestartWithModuleDisabledClearsGreenWhileAppStaysOpen() {
        val old = Token()
        assertEquals(HomeTone.NOT_CONNECTED, home().tone)
        store.update(old.binder, State.CRAWL)
        assertTrue(store.logSource() === old.binder)
        assertEquals(HomeTone.PLAYING, home().tone)

        old.die()
        assertEquals(null, store.logSource())
        assertFalse(home().connected)
        assertEquals(HomeTone.NOT_CONNECTED, home().tone)

        store.update(old.binder, State.CRAWL)
        assertEquals(HomeTone.NOT_CONNECTED, home().tone)

        val restartedAndEnabled = Token()
        store.update(restartedAndEnabled.binder, State.IDLE)
        assertTrue(store.logSource() === restartedAndEnabled.binder)
        assertEquals(HomeTone.WAITING, home().tone)
        store.update(restartedAndEnabled.binder, State.CRAWL)
        assertEquals(HomeTone.PLAYING, home().tone)
    }

    @Test
    fun diagnosedMissingWindowIsNotPlaybackAndOnlySurvivesItsReportingProcess() {
        val first = Token(); val second = Token()
        store.windowUnavailable(first.binder)
        assertEquals(ConfigProvider.NO_WINDOW, store.diagnosticState()); assertFalse(home().connected)
        val late = checkNotNull(first.recipient)
        store.update(second.binder, State.CRAWL); late.binderDied()
        assertEquals("CRAWL", store.diagnosticState()); assertTrue(home().connected)
        second.die(); assertEquals("unavailable", store.diagnosticState()); assertFalse(home().connected)
        val third = Token(); store.windowUnavailable(third.binder); third.die()
        assertEquals("unavailable", store.diagnosticState())
    }

    @Test
    fun lateDeathCallbackCannotClearTheReplacementSession() {
        val old = Token()
        val next = Token()
        store.update(old.binder, State.CRAWL)
        val queuedDeath = checkNotNull(old.recipient)
        store.update(next.binder, State.CLOCK)
        old.die()
        queuedDeath.binderDied()
        assertEquals(HomeTone.CLOCK, home().tone)

        next.die()
        assertEquals(HomeTone.NOT_CONNECTED, home().tone)
    }

    @Test
    fun enginePauseAndNativeClockAreConnectedButNotPlaying() {
        val token = Token()
        val engine = PoemEngine(object : PoemEngine.Host {
            override fun startCrawl(poem: PoemItem, speedPx: Int) = true
            override fun suspendCrawl() = Unit
            override fun stopCrawl() = Unit
            override fun restoreModules() = Unit
            override fun requestPlaybackCheck() = Unit
            override fun scheduleClock(delayMs: Long) = Unit
            override fun cancelClock() = Unit
            override fun onStateChanged(state: State) = store.update(token.binder, state)
        }, { 0L })
        val config = PoemConfig().apply { enabled = true }
        engine.configure(config, listOf(PoemItem(null, "白日依山尽", true)))
        engine.tick(false, "")
        assertEquals(HomeTone.PLAYING, home().tone)

        for (reason in listOf("lockscreen", "fullscreen", "screen-off")) {
            engine.tick(true, reason)
            assertTrue(home().connected)
            assertEquals(HomeTone.WAITING, home().tone)
            engine.tick(false, "")
            assertEquals(HomeTone.PLAYING, home().tone)
        }
        engine.onCrawlFinished()
        assertTrue(home().connected)
        assertEquals(HomeTone.CLOCK, home().tone)
    }

    @Test
    fun localOffAndEmptyLibraryNeverShowPlayingDuringConfigSync() {
        val token = Token()
        store.update(token.binder, State.CRAWL)
        assertEquals(HomeTone.OFF, home().copy(enabled = false).tone)
        assertEquals(HomeTone.EMPTY_LIBRARY, home().copy(totalPoems = 0, enabledPoems = 0).tone)
        assertEquals(HomeTone.NO_POEMS, home().copy(totalPoems = 3, enabledPoems = 0).tone)
        org.junit.Assert.assertNull(HomeTone.PLAYING.description)
        org.junit.Assert.assertNull(HomeTone.WAITING.description)
    }

    private class Token {
        private var alive = true
        var recipient: IBinder.DeathRecipient? = null
            private set

        val binder = Proxy.newProxyInstance(
            IBinder::class.java.classLoader,
            arrayOf(IBinder::class.java),
        ) { _, method, args ->
            when (method.name) {
                "isBinderAlive" -> alive
                "linkToDeath" -> {
                    recipient = args[0] as IBinder.DeathRecipient
                    null
                }
                "unlinkToDeath" -> {
                    recipient = null
                    true
                }
                else -> error("Unexpected Binder call: ${method.name}")
            }
        } as IBinder

        fun die() {
            alive = false
            val callback = recipient
            recipient = null
            callback?.binderDied()
        }
    }
}
