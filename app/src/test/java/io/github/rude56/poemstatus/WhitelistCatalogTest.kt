package io.github.rude56.poemstatus

import io.github.rude56.poemstatus.ui.screen.whitelist.WhitelistApp
import io.github.rude56.poemstatus.ui.screen.whitelist.WhitelistCatalog
import io.github.rude56.poemstatus.ui.screen.whitelist.updatedWhitelist
import org.junit.Assert.*
import org.junit.Test

class WhitelistCatalogTest {
    private val alpha = WhitelistApp("app.alpha", "Alpha")
    private val beta = WhitelistApp("app.beta", "Beta")
    private val catalog = WhitelistCatalog().loaded(listOf(beta, alpha, alpha))

    @Test fun selectedFirstAndSearchDoesNotChangeCount() {
        val selected = catalog.selectedPackages(listOf("APP.BETA", "missing"))
        assertEquals(setOf("app.beta"), selected)
        assertEquals(listOf(beta, alpha), catalog.filtered("", selected))
        assertEquals(listOf(alpha), catalog.filtered(" alpha ", selected))
        assertEquals(listOf(beta), catalog.filtered("APP.BETA", selected))
        assertTrue(catalog.filtered("missing", selected).isEmpty())
    }

    @Test fun failedRefreshRetainsLastListAndNextRefreshCanRecover() {
        assertNull(WhitelistCatalog().loaded(null).apps)
        val failed = catalog.loaded(null)
        assertTrue(failed.failed)
        assertEquals(catalog.apps, failed.apps)
        val retried = failed.loaded(emptyList())
        assertFalse(retried.failed)
        assertEquals(emptyList<WhitelistApp>(), retried.apps)
    }

    @Test fun uninstallStopsTrackingAndReinstallRestoresSelectionWithoutEditingStorage() {
        val saved = listOf(" APP.BETA ", "missing")
        for (visible in listOf(setOf("app.beta"), emptySet(), setOf("app.beta"))) {
            val active = effectivePackages(saved, visible)
            val page = WhitelistCatalog().loaded(visible.map { WhitelistApp(it, it) })
            assertEquals(page.selectedPackages(saved), active)
            assertEquals(visible.isNotEmpty(), ForegroundMonitor.shouldTrack(true, active.isNotEmpty(), true))
        }
        assertEquals(listOf(" APP.BETA ", "missing"), saved)
    }

    @Test fun togglesLeaveHiddenEntriesAndDoNotRewriteUnchangedConfig() {
        val old = listOf("missing", " APP.BETA ")
        assertNull(updatedWhitelist(old, "app.beta", true))
        val next = updatedWhitelist(old, "app.alpha", true)!!
        assertEquals(listOf("missing", " APP.BETA ", "app.alpha"), next)
        assertEquals(listOf("missing", "app.alpha"), updatedWhitelist(next, "app.beta", false))
        assertNull(updatedWhitelist(next, "other", false))
    }
}
