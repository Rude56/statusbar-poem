package io.github.rude56.poemstatus.ui.screen.library

import android.content.ClipData
import android.content.ClipboardManager
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.rude56.poemstatus.AppState
import io.github.rude56.poemstatus.LocalShowToast
import io.github.rude56.poemstatus.PoemItem
import io.github.rude56.poemstatus.PoemLibrary
import io.github.rude56.poemstatus.PoemTextCodec
import io.github.rude56.poemstatus.R
import io.github.rude56.poemstatus.ui.LocalUiMode
import io.github.rude56.poemstatus.ui.UiMode
import io.github.rude56.poemstatus.ui.component.bottombar.BottomBarDestination
import io.github.rude56.poemstatus.ui.component.bottombar.TabScrollEffect
import io.github.rude56.poemstatus.ui.navigation3.LocalNavigator
import io.github.rude56.poemstatus.ui.navigation3.Route
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun LibraryScreen(bottomInnerPadding: Dp = 0.dp) {
    val context = LocalContext.current
    val resources = LocalResources.current
    val navigator = LocalNavigator.current
    val showToast = LocalShowToast.current
    val poems = AppState.poems.value
    val scope = rememberCoroutineScope()
    var query by rememberSaveable { mutableStateOf("") }
    var importForm by remember { mutableStateOf<PoemImportForm?>(null) }
    var exportPreview by remember { mutableStateOf<PoemTextCodec.Export?>(null) }
    var preparingBatch by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    var merging by remember { mutableStateOf(false) }
    var preparingExport by remember { mutableStateOf(false) }
    var draggingId by remember { mutableStateOf<String?>(null) }
    var dragOffset by remember { mutableStateOf(0f) }
    val working = remember(poems) { mutableStateOf(poems) }
    val shown = if (draggingId != null) working.value else poems

    var rowHeightPx by remember { mutableStateOf(0f) }

    val filtered = remember(shown, query) {
        if (query.isBlank()) {
            shown
        } else {
            shown.filter {
                it.text.contains(query, true)
            }
        }
    }

    val listState = rememberLazyListState()

    val cfg = AppState.config.value
    val marqueeSpeedPx = cfg.speedPx

    val indexById = remember(shown) {
        HashMap<String, Int>(shown.size * 2).apply {
            shown.forEachIndexed { i, p -> put(p.id, i) }
        }
    }

    val visibleIds = remember(filtered) { filtered.mapTo(HashSet(filtered.size * 2)) { it.id } }
    fun formatError(error: PoemTextCodec.FormatException): String = when {
        error.resourceLimit -> resources.getString(R.string.poem_import_limit,
            PoemTextCodec.MAX_IMPORT_ROWS, PoemTextCodec.MAX_IMPORT_CHARS)
        error.unsupportedVersion -> resources.getString(R.string.poem_backup_unsupported)
        else -> resources.getString(R.string.poem_format_error, error.line)
    }

    val draft = importForm?.draft
    LaunchedEffect(draft) {
        if (draft == null || importForm?.checked != null) return@LaunchedEffect
        if (draft.text.isNotEmpty()) delay(160)
        val checked = withContext(Dispatchers.Default) { draft.check() }
        importForm = importForm?.accept(checked)
    }

    val picker = rememberLibraryPicker(onExportLaunched = { exportPreview = null }) { original, restored, checked, message ->
        // A late result must not replace a draft the user has edited or closed.
        if (original == null || importForm?.draft === original) {
            val form = PoemImportForm(restored)
            importForm = if (checked is CheckedImport.Valid) form.acceptFile(restored, checked) else form
            when {
                checked is CheckedImport.Invalid -> showToast(formatError(checked.error))
                message != null -> showToast(resources.getString(message))
            }
        }
    }

    fun toggle(target: PoemItem, on: Boolean) {
        val base = if (draggingId != null) working.value else poems
        val list = base.map { if (it.id == target.id) it.withEnabled(on) else it }
        if (draggingId != null) working.value = list else AppState.persistPoems(context, list)
    }

    fun drag(dy: Float) {
        val id = draggingId ?: return
        dragOffset += dy
        val step = if (rowHeightPx > 0f) rowHeightPx else 1f
        while (dragOffset > step / 2f) {
            val next = moveAmongVisible(working.value, id, visibleIds, 1)
            if (next === working.value) break
            working.value = next
            dragOffset -= step
        }
        while (dragOffset < -step / 2f) {
            val next = moveAmongVisible(working.value, id, visibleIds, -1)
            if (next === working.value) break
            working.value = next
            dragOffset += step
        }
    }
    fun clearImport() {
        preparingBatch?.cancel()
        preparingBatch = null
        importForm = null
    }

    fun commitImport() {
        if (picker.busy || merging) return
        val checked = importForm?.checked as? CheckedImport.Valid ?: return
        merging = true
        scope.launch {
            try {
                while (importForm?.checked === checked) {
                    val base = AppState.poems.value
                    val change = withContext(Dispatchers.Default) { checked.prepare(base) }
                    val fitsBudget = withContext(Dispatchers.Default) {
                        change.rows?.let { PoemTextCodec.fitsBatchBudget(it) } ?: true
                    }
                    if (importForm?.checked !== checked) break
                    if (AppState.poems.value !== base) continue
                    if (!fitsBudget) {
                        showToast(resources.getString(R.string.poem_import_limit,
                            PoemTextCodec.MAX_IMPORT_ROWS, PoemTextCodec.MAX_IMPORT_CHARS))
                        break
                    }
                    val write = change.rows?.let { AppState.persistPoems(context, it) }
                    clearImport()
                    write?.join()
                    val message = if (checked.draft.mode == ImportMode.BATCH) {
                        resources.getString(R.string.batch_saved, change.count)
                    } else resources.getString(R.string.import_result, change.count, change.skipped)
                    showToast(message)
                    break
                }
            } finally { merging = false }
        }
    }

    val actions = LibraryActions(
        onAdd = { navigator.push(Route.PoemEdit(null)) },
        onEdit = { id -> navigator.push(Route.PoemEdit(id)) },
        onToggle = ::toggle,
        onQueryChange = { query = it },
        onDragStart = { poem ->
            working.value = poems
            draggingId = poem.id
            dragOffset = 0f
        },
        onDrag = { drag(it) },
        onDragEnd = {
            val finalList = working.value
            draggingId = null
            dragOffset = 0f
            if (finalList.map { it.id } != poems.map { it.id }) {
                AppState.persistPoems(context, finalList)
            }
        },
        onMoveUp = { poem ->
            AppState.persistPoems(context, moveAmongVisible(poems, poem.id, visibleIds, -1))
        },
        onMoveDown = { poem ->
            AppState.persistPoems(context, moveAmongVisible(poems, poem.id, visibleIds, 1))
        },
        onRowMeasured = { h ->
            if (h > 0f && h != rowHeightPx) rowHeightPx = h
        },
        onOpenImport = {
            clearImport()
            importForm = PoemImportForm(ImportDraft())
        },
        onOpenBatchEdit = {
            clearImport()
            val snapshot = AppState.poems.value
            preparingBatch = scope.launch {
                val text = withContext(Dispatchers.Default) { PoemTextCodec.encode(snapshot) }
                importForm = PoemImportForm(ImportDraft(text, ImportMode.BATCH))
            }
        },
        onCloseImport = ::clearImport,
        onImportTextChange = { text ->
            val previous = importForm
            val next = previous?.edit(text)
            if (next !== previous) {
                importForm = next
            }
        },
        onPickImportFile = { importForm?.draft?.let(picker.pick) },
        onConfirmImport = ::commitImport,
        onOpenExport = {
            if (!preparingExport && !picker.busy && exportPreview == null) {
                preparingExport = true
                val snapshot = AppState.poems.value
                scope.launch {
                    try {
                        exportPreview = withContext(Dispatchers.Default) { PoemTextCodec.encodeExport(snapshot) }
                    } finally {
                        preparingExport = false
                    }
                }
            }
        },
        onCloseExport = { exportPreview = null },
        onCopyExport = {
            exportPreview?.let { snapshot ->
                val message = try {
                    val clipboard = context.getSystemService(ClipboardManager::class.java)
                        ?: error("Clipboard unavailable")
                    clipboard.setPrimaryClip(ClipData.newPlainText("poems", snapshot.text()))
                    exportPreview = null
                    R.string.poem_copied
                } catch (_: RuntimeException) {
                    R.string.poem_copy_failed
                }
                showToast(resources.getString(message))
            }
        },
        onExportFile = { exportPreview?.let(picker.export) },
    )

    val checked = importForm?.checked
    val fileBusy = picker.busy || merging
    val state = LibraryUiState(
        listState = listState,
        marqueeSpeedPx = marqueeSpeedPx,
        poems = poems,
        visiblePoems = filtered,
        indexById = indexById,
        query = query,
        enabledCount = remember(poems) { poems.count { it.enabled } },
        draggingId = draggingId,
        dragOffsetPx = dragOffset,
        exportText = exportPreview?.text().orEmpty(),
        importVisible = draft != null,
        importText = draft?.text.orEmpty(),
        batchMode = draft?.mode == ImportMode.BATCH,
        parsedCount = (checked as? CheckedImport.Valid)?.rows?.size ?: 0,
        importError = (checked as? CheckedImport.Invalid)?.let { formatError(it.error) },
        importChecking = fileBusy || (draft != null && checked == null),
        canConfirmImport = checked is CheckedImport.Valid && !fileBusy,
        canPickImportFile = !fileBusy,
        exportVisible = exportPreview != null,
    )

    TabScrollEffect(BottomBarDestination.Library) {
        if (listState.layoutInfo.totalItemsCount > 0) listState.animateScrollToItem(0)
    }

    when (LocalUiMode.current) {
        UiMode.Miuix -> LibraryMiuix(state, actions, bottomInnerPadding)
        UiMode.Material -> LibraryMaterial(state, actions, bottomInnerPadding)
    }
}

@Composable
internal fun Modifier.poemRowDrag(
    poem: PoemItem,
    dragging: Boolean,
    dragOffsetPx: Float,
    onMeasured: (Float) -> Unit,
    onClick: (() -> Unit)?,
    onDragStart: () -> Unit,
    onDrag: (Float) -> Unit,
    onDragEnd: () -> Unit,
    onMoveUp: () -> Unit,
    onMoveDown: () -> Unit,
): Modifier {
    val moveUpLabel = stringResource(R.string.move_up)
    val moveDownLabel = stringResource(R.string.move_down)
    val haptics = LocalHapticFeedback.current

    return this
        .onGloballyPositioned { coords ->
            onMeasured(coords.size.height.toFloat())
        }
        .graphicsLayer {
            translationY = dragOffsetPx
            if (dragging) {
                scaleX = 1.02f
                scaleY = 1.02f
                shadowElevation = 12.dp.toPx()
            }
        }
        .pointerInput(poem.id) {
            detectDragGesturesAfterLongPress(
                onDragStart = {

                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                    onDragStart()
                },
                onDragEnd = { onDragEnd() },
                onDragCancel = { onDragEnd() },
                onDrag = { change, amount ->
                    change.consume()
                    onDrag(amount.y)
                },
            )
        }

        .semantics {
            customActions = listOf(
                CustomAccessibilityAction(moveUpLabel) { onMoveUp(); true },
                CustomAccessibilityAction(moveDownLabel) { onMoveDown(); true },
            )
        }
        .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
}

private fun moveAmongVisible(
    list: List<PoemItem>,
    id: String,
    visible: Set<String>,
    step: Int,
): List<PoemItem> {
    val out = list.toMutableList()
    return if (PoemLibrary.moveAmongVisible(out, id, visible, step)) out else list
}
