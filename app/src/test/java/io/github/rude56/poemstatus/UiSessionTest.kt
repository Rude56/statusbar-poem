package io.github.rude56.poemstatus

import com.materialkolor.PaletteStyle
import com.materialkolor.dynamiccolor.ColorSpec
import io.github.rude56.poemstatus.ui.UiMode
import io.github.rude56.poemstatus.ui.theme.AppSettings
import io.github.rude56.poemstatus.ui.theme.ColorMode
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class UiSessionTest {
    private val prefs = UiPrefsState(
        appSettings = AppSettings(ColorMode.DARK, 0, PaletteStyle.TonalSpot, ColorSpec.SpecVersion.Default),
        uiMode = UiMode.Material,
        enableBlur = true,
        enableFloatingBottomBar = true,
        enableFloatingBottomBarBlur = false,
        enablePredictiveBack = true,
        enableSwipeDismiss = false,
        pageScale = 1f,
    )

    @Test fun twoOwnersShareOneLoadAndPublishTheLatestAppearance() = runBlocking {
        val session = UiSession(prefs)
        val release = CompletableDeferred<Unit>()
        val loaded = PoemConfig().apply { speedPx = 190 }
        val poems = listOf(PoemItem("a", "江上月", false))
        val first = launch(start = CoroutineStart.UNDISPATCHED) {
            session.initialize { release.await(); loaded to poems }
        }
        val second = launch(start = CoroutineStart.UNDISPATCHED) {
            session.initialize { error("Duplicate library read") }
        }
        val latest = prefs.copy(uiMode = UiMode.Miuix, pageScale = 1.2f)
        session.preferencesChanged(latest)
        assertEquals(UiState(latest), session.state.value)
        release.complete(Unit)
        first.join()
        second.join()
        assertEquals(UiState(latest, ready = true), session.state.value)
        assertEquals(190, session.config.value.speedPx)
        assertSame(poems, session.poems.value)
    }

    @Test fun warmStartKeepsPendingEditsAndDoesNotShowLoadingAgain() = runBlocking {
        val session = UiSession(prefs)
        session.initialize { PoemConfig() to emptyList() }
        val edited = listOf(PoemItem("b", "明月", true))
        session.updatePoems(edited)
        session.updateConfig(PoemConfig().apply { clockSeconds = 21 })
        session.preferencesChanged(prefs.copy(enableBlur = false))
        session.initialize { error("Resume must not reload storage") }
        assertTrue(session.state.value.ready)
        assertFalse(session.state.value.prefs.enableBlur)
        assertSame(edited, session.poems.value)
        assertEquals(21, session.config.value.clockSeconds)
    }

    @Test fun holeReadersShareTheParsedListUntilTheEncodedValueChanges() = runBlocking {
        val session = UiSession(prefs)
        val saved = PoemConfig().apply { holesJson = "10:30:tunnel:2:0" }
        session.initialize { saved to emptyList() }
        val original = session.holes
        assertEquals(2, original.single().slot)
        assertFalse(original.single().enabled)
        session.updateConfig(saved.copy().apply { speedPx = 210 })
        session.preferencesChanged(prefs.copy(uiMode = UiMode.Miuix))
        assertSame(original, session.holes)
        val changed = saved.copy().apply { holesJson = """[{"l":12,"r":32,"s":2,"m":"wormhole"}]""" }
        session.updateConfig(changed)
        assertEquals(12, session.holes.single().left)
        assertTrue(session.holes.single().isWormhole)
        session.updateConfig(changed.copy().apply { holesJson = "" })
        assertTrue(session.holes.isEmpty())
        session.updateConfig(saved)
        assertEquals(10, session.holes.single().left)
        assertFalse(session.holes.single().enabled)
    }

    @Test fun cancelledLoadAllowsTheNextOwnerToRetryWithAnEmptyLibrary() = runBlocking {
        val session = UiSession(prefs)
        val first = launch(start = CoroutineStart.UNDISPATCHED) {
            session.initialize { awaitCancellation() }
        }
        first.cancelAndJoin()
        assertFalse(session.state.value.ready)
        session.initialize { PoemConfig().apply { poemsSeeded = true } to emptyList() }
        assertTrue(session.state.value.ready)
        assertTrue(session.config.value.poemsSeeded)
        assertTrue(session.poems.value.isEmpty())
    }
}
