package io.github.rude56.poemstatus.ui.screen.library

import io.github.rude56.poemstatus.PoemLibrary
import io.github.rude56.poemstatus.PoemItem
import io.github.rude56.poemstatus.PoemTextCodec

internal enum class ImportMode { PASTE, FILE, BATCH }

// Identity distinguishes two dialogs even when their contents happen to be equal.
internal class ImportDraft(val text: String = "", val mode: ImportMode = ImportMode.PASTE) {
    fun check(): CheckedImport = try {
        val rows = when (mode) {
            ImportMode.PASTE -> PoemTextCodec.decode(text)
            ImportMode.FILE -> PoemTextCodec.decodeBackup(text)
            ImportMode.BATCH -> PoemTextCodec.decodeBatch(text)
        }
        CheckedImport.Valid(this, rows)
    } catch (error: PoemTextCodec.FormatException) {
        CheckedImport.Invalid(this, error)
    }
}

internal sealed interface CheckedImport {
    val draft: ImportDraft

    data class Valid(override val draft: ImportDraft, val rows: List<PoemItem>) : CheckedImport
    data class Invalid(
        override val draft: ImportDraft,
        val error: PoemTextCodec.FormatException,
    ) : CheckedImport
}

internal data class PoemImportForm(val draft: ImportDraft, val checked: CheckedImport? = null) {
    fun edit(text: String): PoemImportForm =
        if (text == draft.text) this else PoemImportForm(ImportDraft(text, draft.mode))

    fun accept(result: CheckedImport): PoemImportForm =
        if (result.draft === draft) copy(checked = result) else this

    fun acceptFile(origin: ImportDraft, result: CheckedImport.Valid): PoemImportForm =
        if (origin === draft) PoemImportForm(result.draft, result) else this
}

internal data class LibraryChange(val rows: List<PoemItem>?, val count: Int, val skipped: Int = 0)

internal fun CheckedImport.Valid.prepare(current: List<PoemItem>): LibraryChange {
    if (draft.mode == ImportMode.BATCH) {
        val replacement = PoemLibrary.replaceFromBatch(current, rows)
        return LibraryChange(replacement, replacement.size)
    }
    val next = current.toMutableList()
    val (added, skipped) = PoemTextCodec.merge(next, rows)
    return LibraryChange(next.takeIf { added > 0 }, added, skipped)
}
