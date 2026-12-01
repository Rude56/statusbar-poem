package io.github.rude56.poemstatus

import io.github.rude56.poemstatus.ui.screen.library.CheckedImport
import io.github.rude56.poemstatus.ui.screen.library.ImportDraft
import io.github.rude56.poemstatus.ui.screen.library.ImportMode
import io.github.rude56.poemstatus.ui.screen.library.PoemImportForm
import io.github.rude56.poemstatus.ui.screen.library.prepare
import org.junit.Assert.*
import org.junit.Test

class PoemImportFormTest {
    @Test
    fun filePreviewAndConfirmationShareTheValidatedRows() {
        val origin = PoemImportForm(ImportDraft())
        val checked = ImportDraft("第一首\n第二首\\\\0\n", ImportMode.FILE).check() as CheckedImport.Valid
        val preview = origin.acceptFile(origin.draft, checked)
        assertSame(checked, preview.checked)
        val confirmed = preview.checked as CheckedImport.Valid
        val saved = mutableListOf<PoemItem>()
        assertArrayEquals(intArrayOf(2, 0), PoemTextCodec.merge(saved, confirmed.rows))
        assertFalse(saved[1].enabled)
    }

    @Test
    fun oldValidationCannotBeAppliedAfterEditingOrReopeningTheSameText() {
        val previous = PoemImportForm(ImportDraft("原文"))
        val checked = previous.draft.check()
        val changed = previous.edit("新内容")
        assertSame(previous, previous.edit("原文"))
        assertSame(changed, changed.accept(checked))
        assertNull(changed.checked)
        val reopened = PoemImportForm(ImportDraft("原文"))
        assertSame(reopened, reopened.accept(checked))
    }

    @Test
    fun lateFileCannotReplaceTextInAnotherDraft() {
        val previous = PoemImportForm(ImportDraft())
        val imported = ImportDraft("文件里的诗", ImportMode.FILE).check() as CheckedImport.Valid
        val edited = previous.edit("手动输入的诗")
        assertSame(edited, edited.acceptFile(previous.draft, imported))
        val reopened = PoemImportForm(ImportDraft())
        assertSame(reopened, reopened.acceptFile(previous.draft, imported))
    }

    @Test
    fun duplicateOnlyImportDoesNotWriteAndAnExplicitEmptyBatchDoes() {
        val old = listOf(PoemItem("old", "原文", false))
        val duplicate = (ImportDraft("原文").check() as CheckedImport.Valid).prepare(old)
        assertNull(duplicate.rows)
        assertEquals(1, duplicate.skipped)
        assertFalse(old.single().enabled)
        val clear = (ImportDraft("", ImportMode.BATCH).check() as CheckedImport.Valid).prepare(old)
        assertTrue(clear.rows!!.isEmpty())
    }

    @Test
    fun editedFilesStayStrictAndAnExplicitlyEmptyBatchCanStillClearTheLibrary() {
        val checked = ImportDraft("第一首", ImportMode.FILE).check() as CheckedImport.Valid
        val origin = PoemImportForm(ImportDraft())
        val edited = origin.acceptFile(origin.draft, checked).edit("第一首\n不合法|作者")
        assertNull(edited.checked)
        val invalid = edited.draft.check() as CheckedImport.Invalid
        assertEquals(2, invalid.error.line)

        val empty = ImportDraft("", ImportMode.BATCH).check() as CheckedImport.Valid
        assertTrue(PoemLibrary.replaceFromBatch(PoemLibrary.defaults(), empty.rows).isEmpty())
    }
}
