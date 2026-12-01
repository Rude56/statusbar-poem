package io.github.rude56.poemstatus.ui.screen.library

import io.github.rude56.poemstatus.PoemItem
import io.github.rude56.poemstatus.ui.util.PickerFiles
import io.github.rude56.poemstatus.PoemTextCodec
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class PickerFilesTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun restoredTicketsKeepOriginalBytesAndDraftMode() {
        val dir = File(tmp.root, "picker")
        val before = PickerFiles(dir)
        val rows = mutableListOf(PoemItem("a", "春|水", false))
        val payload = PoemTextCodec.encodeExport(rows)
        val export = before.stage(PickerFiles.Kind.EXPORT, payload.text())
        val draft = before.stage(PickerFiles.Kind.FILE, "尚未提交的草稿")
        rows.clear()
        val restored = PickerFiles(dir)
        assertArrayEquals(payload.text().toByteArray(), restored.file(export).readBytes())
        assertEquals(PickerFiles.Kind.FILE, restored.kind(draft))
        assertEquals("尚未提交的草稿", restored.file(draft).readText())
        restored.discard(export)
        assertFalse(restored.file(export).exists())
        assertTrue(restored.file(draft).exists())
    }
}
