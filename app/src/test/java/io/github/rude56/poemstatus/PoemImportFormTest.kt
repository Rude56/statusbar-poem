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
    fun twentyThousandCharacterBodyAndSpacesRoundTripThroughEveryImportMode() {
        val longBody = "  " + "诗".repeat(20_000) + "  "
        val original = listOf(
            PoemItem("long", longBody, false),
            PoemItem("space", " ", true),
            PoemItem("padded", " 诗 ", true),
        )
        val encoded = PoemTextCodec.encode(original)
        for (mode in ImportMode.entries) {
            val checked = ImportDraft(encoded, mode).check() as CheckedImport.Valid
            assertEquals(original.map { it.text }, checked.rows.map { it.text })
            assertEquals(original.map { it.enabled }, checked.rows.map { it.enabled })
            val change = checked.prepare(if (mode == ImportMode.BATCH) original else emptyList())
            val saved = change.rows!!
            assertEquals(3, change.count)
            assertEquals(encoded, PoemTextCodec.encode(saved))
            assertEquals(original.map { it.text }, PoemItem.listFromJson(PoemItem.listToJson(saved)).map { it.text })
            if (mode == ImportMode.BATCH) {
                assertEquals(original.map { it.id }, saved.map { it.id })
            } else {
                val duplicate = checked.prepare(original)
                assertNull(duplicate.rows)
                assertEquals(3, duplicate.skipped)
                assertFalse(original.first().enabled)
            }
        }
    }

    @Test
    fun whitespaceBatchSavesAPoemWhileEmptyLinesClearAndSpaceVariantsMerge() {
        val original = listOf(PoemItem("old", "诗", false))
        val batch = (ImportDraft(" \n\n", ImportMode.BATCH).check() as CheckedImport.Valid).prepare(original)
        assertEquals(listOf(" "), batch.rows!!.map { it.text })
        assertEquals(1, batch.count)
        val clear = (ImportDraft("\n\r\n", ImportMode.BATCH).check() as CheckedImport.Valid).prepare(original)
        assertTrue(clear.rows!!.isEmpty())
        for (mode in listOf(ImportMode.PASTE, ImportMode.FILE)) {
            val checked = ImportDraft("\n 诗 \n \n", mode).check() as CheckedImport.Valid
            val merged = checked.prepare(original)
            assertEquals(2, merged.count)
            assertEquals(0, merged.skipped)
            assertEquals(listOf("诗", " 诗 ", " "), merged.rows!!.map { it.text })
            assertEquals("old", merged.rows!!.first().id)
            assertFalse(merged.rows!!.first().enabled)
        }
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
