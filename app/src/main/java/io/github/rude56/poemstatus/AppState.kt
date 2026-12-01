package io.github.rude56.poemstatus

import android.content.Context
import androidx.compose.runtime.mutableStateOf
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

object AppState {
    val config = mutableStateOf(PoemConfig())
    val poems = mutableStateOf<List<PoemItem>>(emptyList())
    val bootstrapped = mutableStateOf(false)

    private val initializeLock = Mutex()
    private val writes = LibraryWrites(CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)) { rows ->
        withContext(Dispatchers.Default) { PoemItem.listToJson(rows) }
    }

    // This process owns all UI writes. Resume does not invalidate its in-memory library.
    suspend fun initialize(context: Context) = initializeLock.withLock {
        if (bootstrapped.value) return@withLock
        val (loaded, rows) = withContext(Dispatchers.IO) {
            val saved = ConfigStore.load(context)
            saved to PoemLibrary.load(saved.poemsSeeded, saved.poemsJson)
        }
        config.value = loaded
        poems.value = rows
        bootstrapped.value = true
    }

    fun persist(context: Context, next: PoemConfig) {
        ConfigStore.save(context, next, true)
        ConfigStore.notifyConfigChanged(context)
        config.value = next
    }

    fun persistPoems(context: Context, list: List<PoemItem>): Job {
        val owner = context.applicationContext
        val safe = PoemLibrary.dedupeById(list)
        poems.value = safe
        return writes.save(safe) { json ->
            // Merge into the latest settings, not the settings from before encoding.
            val next = config.value.copy()
            next.poemsJson = json
            next.poemsSeeded = true
            persist(owner, next)
        }
    }
}

internal class LibraryWrites(
    private val scope: CoroutineScope,
    private val encode: suspend (List<PoemItem>) -> String,
) {
    private val lock = Mutex()
    fun save(rows: List<PoemItem>, commit: (String) -> Unit): Job = scope.launch {
        lock.withLock { commit(encode(rows)) }
    }
}
