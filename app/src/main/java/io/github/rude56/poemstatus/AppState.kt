package io.github.rude56.poemstatus

import android.content.Context
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Process-owned content. Never expose placeholder rows to a restored editor. */
internal class UiSession(initialPrefs: UiPrefsState) {
    private val initializeLock = Mutex()
    private val root = MutableStateFlow(UiState(initialPrefs))
    val state = root.asStateFlow()

    // Keep edits local to their readers. The navigation host observes only appearance and readiness.
    private val settings = mutableStateOf(PoemConfig())
    private val rows = mutableStateOf<List<PoemItem>>(emptyList())
    val config: State<PoemConfig> = settings
    val poems: State<List<PoemItem>> = rows
    var holes by mutableStateOf<List<HoleRects.Hole>>(emptyList())
        private set

    fun preferencesChanged(prefs: UiPrefsState) {
        root.update { it.copy(prefs = prefs) }
    }

    suspend fun initialize(load: suspend () -> Pair<PoemConfig, List<PoemItem>>) = initializeLock.withLock {
        if (root.value.ready) return@withLock
        val (saved, library) = load()
        Snapshot.withMutableSnapshot {
            publishConfig(saved)
            rows.value = library
        }
        // A preference callback may have run while the library was loading.
        root.update { it.copy(ready = true) }
    }

    // The editor, overlay and settings must see the same parsed holes in the same snapshot.
    private fun publishConfig(next: PoemConfig) {
        if (settings.value.holesJson != next.holesJson) holes = HoleRects.parse(next.holesJson)
        settings.value = next
    }

    fun updateConfig(next: PoemConfig) = Snapshot.withMutableSnapshot { publishConfig(next) }
    fun updatePoems(next: List<PoemItem>) { rows.value = next }
}

object AppState {
    private lateinit var session: UiSession
    val config: State<PoemConfig> get() = session.config
    val poems: State<List<PoemItem>> get() = session.poems
    val holes: List<HoleRects.Hole> get() = session.holes

    // Activities share the library, including pending edits. Re-read appearance on a new owner.
    internal fun attach(prefs: UiPrefsState): UiSession {
        if (::session.isInitialized) session.preferencesChanged(prefs) else session = UiSession(prefs)
        return session
    }

    private val writes = LibraryWrites(CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)) { rows ->
        withContext(Dispatchers.Default) { PoemItem.listToJson(rows) }
    }

    fun persist(context: Context, next: PoemConfig) {
        ConfigStore.save(context, next, true)
        ConfigStore.notifyConfigChanged(context)
        session.updateConfig(next)
    }

    fun persistPoems(context: Context, list: List<PoemItem>): Job {
        val owner = context.applicationContext
        val safe = PoemLibrary.dedupeById(list)
        session.updatePoems(safe)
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
