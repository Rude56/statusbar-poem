package io.github.rude56.poemstatus

import io.github.rude56.poemstatus.ui.screen.edit.PoemSaveResult
import io.github.rude56.poemstatus.ui.screen.edit.savePoemEdit
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.*
import org.junit.Test

class PoemEditSaveTest {
    private fun completeWrite(): Job = Job().also { it.complete() }

    @Test fun budgetFailureDoesNotPersistAndNextValidAttemptRecovers() = runBlocking {
        var rows = emptyList<PoemItem>()
        var writes = 0
        val persist: (List<PoemItem>) -> Job = { rows = it; writes++; completeWrite() }
        assertEquals(PoemSaveResult.LimitExceeded, savePoemEdit("too large", null, { rows }, persist, { false }))
        assertTrue(rows.isEmpty())
        assertEquals(0, writes)
        assertEquals(PoemSaveResult.Saved, savePoemEdit("  合法  ", null, { rows }, persist))
        assertEquals("  合法  ", rows.single().text)
        assertEquals(1, writes)
    }

    @Test fun pureSpacesAndTwentyThousandCharactersAreAcceptedButEmptyIsNot() = runBlocking {
        var rows = emptyList<PoemItem>()
        val persist: (List<PoemItem>) -> Job = { rows = it; completeWrite() }
        assertEquals(PoemSaveResult.Empty, savePoemEdit("", null, { rows }, persist))
        assertEquals(PoemSaveResult.Saved, savePoemEdit("   ", null, { rows }, persist))
        assertEquals("   ", rows.single().text)
        val long = "诗".repeat(20_000)
        assertEquals(PoemSaveResult.Saved, savePoemEdit(long, null, { rows }, persist))
        assertEquals(long, rows.last().text)
    }

    @Test fun saveWaitsForPersistenceAndCancellationIsNotSuccess() = runBlocking {
        val rows = emptyList<PoemItem>()
        val write = Job()
        val result = async { savePoemEdit("诗", null, { rows }, { write }) }
        yield()
        assertFalse(result.isCompleted)
        write.cancel()
        assertEquals(PoemSaveResult.Failed, result.await())
    }

    @Test fun concurrentLibraryReplacementIsRebasedBeforeCommit() = runBlocking {
        var rows = listOf(PoemItem("old", "旧诗", true))
        var budgets = 0
        val result = savePoemEdit("新诗", null, { rows }, { rows = it; completeWrite() }) {
            if (budgets++ == 0) rows = rows + PoemItem("parallel", "并行修改", true)
            true
        }
        assertEquals(PoemSaveResult.Saved, result)
        assertEquals(listOf("旧诗", "并行修改", "新诗"), rows.map { it.text })
        assertEquals(2, budgets)
    }
}
