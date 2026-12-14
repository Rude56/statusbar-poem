package io.github.rude56.poemstatus.ui.screen.library

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.platform.LocalContext
import io.github.rude56.poemstatus.LocalShowToast
import io.github.rude56.poemstatus.PoemTextCodec
import io.github.rude56.poemstatus.R
import io.github.rude56.poemstatus.ui.util.PickerFiles
import io.github.rude56.poemstatus.ui.util.readTextFrom
import io.github.rude56.poemstatus.ui.util.writeTextTo
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

internal class LibraryPicker(val busy: Boolean, val pick: (ImportDraft) -> Unit, val export: (PoemTextCodec.Export) -> Unit)

@Composable
internal fun rememberLibraryPicker(
    onExportLaunched: () -> Unit,
    onImport: (ImportDraft?, ImportDraft, CheckedImport?, Int?) -> Unit,
): LibraryPicker {
    val context = LocalContext.current.applicationContext
    val showToast = LocalShowToast.current
    val files = remember(context) { PickerFiles(File(context.noBackupFilesDir, "poem-picker")) }
    val scope = rememberCoroutineScope()
    val deliver by rememberUpdatedState(onImport)
    var ticket by rememberSaveable { mutableStateOf<String?>(null) }
    // null = picker still open; empty = cancelled. Both launchers restore the same way.
    var result by rememberSaveable { mutableStateOf<String?>(null) }
    var staging by remember { mutableStateOf(false) }
    var original by remember { mutableStateOf<ImportDraft?>(null) }
    val open = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { result = it?.toString().orEmpty() }
    val create = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { result = it?.toString().orEmpty() }

    LaunchedEffect(ticket, result) {
        val id = ticket ?: return@LaunchedEffect
        val picked = result ?: return@LaunchedEffect
        val uri = picked.takeIf { it.isNotEmpty() }?.let(Uri::parse)
        val kind = files.kind(id)
        if (kind == PickerFiles.Kind.EXPORT) {
            if (uri != null) {
                val ok = writeTextTo(context, uri, files.file(id))
                showToast(context.getString(if (ok) R.string.poem_export_done else R.string.poem_export_failed))
            }
        } else {
            val restored = original ?: withContext(Dispatchers.IO) {
                try {
                    ImportDraft(files.file(id).readText(), if (kind == PickerFiles.Kind.FILE) ImportMode.FILE else ImportMode.PASTE)
                } catch (_: IOException) { null }
            }
            if (restored == null) showToast(context.getString(R.string.poem_import_read_failed))
            else {
                val content = uri?.let { readTextFrom(context, it) }
                val checked = content?.let { withContext(Dispatchers.Default) { ImportDraft(it, ImportMode.FILE).check() } }
                deliver(original, restored, checked, if (uri != null && content == null) R.string.poem_import_read_failed else null)
            }
        }
        ticket = null
        result = null
        original = null
        withContext(kotlinx.coroutines.NonCancellable + Dispatchers.IO) { files.discard(id) }
    }

    fun launch(kind: PickerFiles.Kind, text: String, select: () -> Unit) {
        if (staging || ticket != null) return
        staging = true
        scope.launch {
            try {
                val id = withContext(Dispatchers.IO) { files.stage(kind, text) }
                ticket = id
                result = null
                select()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (e: Exception) {
                val unused = ticket
                ticket = null
                original = null
                if (unused != null) withContext(Dispatchers.IO) { files.discard(unused) }
                val error = if (kind == PickerFiles.Kind.EXPORT) R.string.poem_export_failed else R.string.poem_import_read_failed
                showToast(context.getString(error))
            } finally { staging = false }
        }
    }
    return LibraryPicker(staging || ticket != null, pick = { draft ->
        if (draft.mode != ImportMode.BATCH && !staging && ticket == null) {
            original = draft
            val kind = if (draft.mode == ImportMode.FILE) PickerFiles.Kind.FILE else PickerFiles.Kind.PASTE
            launch(kind, draft.text) { open.launch(arrayOf("text/plain", "*/*")) }
        }
    }, export = { payload ->
        launch(PickerFiles.Kind.EXPORT, payload.text()) {
            create.launch(payload.fileName())
            onExportLaunched()
        }
    })
}
