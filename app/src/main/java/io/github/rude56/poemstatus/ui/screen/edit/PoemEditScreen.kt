package io.github.rude56.poemstatus.ui.screen.edit

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import io.github.rude56.poemstatus.AppState
import io.github.rude56.poemstatus.LocalShowToast
import io.github.rude56.poemstatus.PoemItem
import io.github.rude56.poemstatus.PoemLibrary
import io.github.rude56.poemstatus.PoemTextCodec
import io.github.rude56.poemstatus.R
import io.github.rude56.poemstatus.ui.LocalUiMode
import io.github.rude56.poemstatus.ui.UiMode
import io.github.rude56.poemstatus.ui.component.dialog.ConfirmResult
import io.github.rude56.poemstatus.ui.component.dialog.rememberConfirmDialog
import io.github.rude56.poemstatus.ui.navigation3.LocalNavigator
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal enum class PoemSaveResult { Saved, Empty, Duplicate, LimitExceeded, Failed }

/** Main-thread transaction boundary; only encoding yields to a background dispatcher. */
internal suspend fun savePoemEdit(
    text: String,
    poemId: String?,
    read: () -> List<PoemItem>,
    persist: (List<PoemItem>) -> Job,
    fitsBudget: suspend (List<PoemItem>) -> Boolean = { candidate ->
        withContext(Dispatchers.Default) { PoemTextCodec.fitsBatchBudget(candidate) }
    },
): PoemSaveResult {
    val normalized = PoemTextCodec.singleLine(text)
    if (normalized.isEmpty()) return PoemSaveResult.Empty
    repeat(3) {
        val base = read()
        val candidate = base.toMutableList()
        val valid = if (poemId == null) PoemLibrary.add(candidate, normalized) != null
            else PoemLibrary.edit(candidate, poemId, normalized)
        if (!valid) return PoemSaveResult.Duplicate
        val fits = fitsBudget(candidate)
        // Retry before reporting a stale budget error or overwriting concurrent library changes.
        if (read() !== base) return@repeat
        if (!fits) return PoemSaveResult.LimitExceeded
        val write = persist(candidate)
        write.join()
        return if (write.isCancelled) PoemSaveResult.Failed else PoemSaveResult.Saved
    }
    return PoemSaveResult.Failed
}

@Composable
fun PoemEditScreen(poemId: String?) {
    val context = LocalContext.current
    val navigator = LocalNavigator.current
    val showToast = LocalShowToast.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val focusManager = LocalFocusManager.current
    fun dismissIme() {
        focusManager.clearFocus()
        keyboardController?.hide()
    }
    val onDone: () -> Unit = {
        dismissIme()
        navigator.pop()
    }
    val poems = AppState.poems.value
    val scope = rememberCoroutineScope()
    val confirmDialog = rememberConfirmDialog()
    val initial = remember(poemId) { poems.firstOrNull { it.id == poemId } }

    var text by remember { mutableStateOf(PoemTextCodec.singleLine(initial?.text.orEmpty())) }
    var error by remember { mutableStateOf<String?>(null) }
    var saving by remember { mutableStateOf(false) }

    val duplicateMsg = stringResource(R.string.duplicate_poem)
    val emptyMsg = stringResource(R.string.poem_empty_error)
    val deleteConfirmTitle = stringResource(R.string.delete_confirm)
    val deleteLabel = stringResource(R.string.delete)
    val cancelLabel = stringResource(R.string.cancel)
    val deletedMsg = stringResource(R.string.deleted_one)
    val savedMsg = stringResource(if (initial == null) R.string.poem_added else R.string.poem_saved)
    val saveFailedMsg = stringResource(R.string.poem_save_failed)
    val importLimitMsg = stringResource(
        R.string.poem_import_limit,
        PoemTextCodec.MAX_IMPORT_ROWS,
        PoemTextCodec.MAX_IMPORT_CHARS,
    )

    fun save() {
        if (saving) return
        dismissIme()
        val submittedText = text
        saving = true
        error = null
        scope.launch {
            try {
                when (savePoemEdit(
                    text = submittedText,
                    poemId = initial?.id,
                    read = { AppState.poems.value },
                    persist = { AppState.persistPoems(context, it) },
                )) {
                    PoemSaveResult.Saved -> {
                        onDone()
                        showToast(savedMsg)
                    }
                    PoemSaveResult.Empty -> error = emptyMsg
                    PoemSaveResult.Duplicate -> error = duplicateMsg
                    PoemSaveResult.LimitExceeded -> error = importLimitMsg
                    PoemSaveResult.Failed -> error = saveFailedMsg
                }
            } finally {
                saving = false
            }
        }
    }

    fun delete() {
        if (initial == null) return
        scope.launch {

            val result = confirmDialog.awaitConfirm(
                title = deleteConfirmTitle,
                content = initial.text,
                confirm = deleteLabel,
                dismiss = cancelLabel,
            )
            if (result == ConfirmResult.Confirmed) {
                AppState.persistPoems(context, AppState.poems.value.filterNot { it.id == initial.id }).join()
                onDone()
                showToast(deletedMsg)
            }
        }
    }

    val state = PoemEditUiState(
        text = text,
        error = error,
        isNew = initial == null,
    )
    val actions = PoemEditActions(
        onTextChange = {
            text = PoemTextCodec.singleLine(it)
            error = null
        },
        onCancel = onDone,
        onSave = { save() },
        onDelete = { delete() },
        onImeDone = { dismissIme() },
    )

    when (LocalUiMode.current) {
        UiMode.Miuix -> PoemEditMiuix(state, actions)
        UiMode.Material -> PoemEditMaterial(state, actions)
    }
}
