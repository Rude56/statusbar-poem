package io.github.rude56.poemstatus

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class LibraryWritesTest {
    @Test fun slowFirstEditDoesNotOverwriteNewerEditsOrSettings() = runBlocking {
        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val writes = LibraryWrites(this) { rows ->
            if (rows.single().id == "a") { started.complete(Unit); release.await() }
            PoemItem.listToJson(rows)
        }
        var config = PoemConfig()
        val commits = mutableListOf<String>()
        val commit: (String) -> Unit = { json ->
            config = config.copy().apply { poemsJson = json }
            commits.add(PoemItem.listFromJson(json).single().id)
        }
        val first = writes.save(listOf(PoemItem("a", "one", true)), commit)
        started.await()
        val last = writes.save(listOf(PoemItem("b", "two", false)), commit)
        config = config.copy().apply { clockSeconds = 42 }
        release.complete(Unit)
        first.join(); last.join()
        assertEquals(listOf("a", "b"), commits)
        assertFalse(PoemItem.listFromJson(config.poemsJson).single().enabled)
        assertEquals(42, config.clockSeconds)
    }
}
