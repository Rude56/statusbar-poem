package io.github.rude56.poemstatus

import java.nio.file.Files
import java.nio.file.Path
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Source-level contracts for UI behavior that needs Compose/runtime integration. */
class MiuixUiContractTest {
    private fun source(relative: String): String = Files.readString(
        Path.of("src/main/java/io/github/rude56/poemstatus").resolve(relative),
    )

    @Test fun floatingIndicatorSeparatesTapFromPagerSelectionFeedback() {
        val bar = source("ui/component/FloatingBottomBar.kt")
        assertTrue(bar.contains("onReselected: (index: Int) -> Unit"))
        assertTrue(bar.contains("onTap = { latestOnReselected(latestSelectedIndex()) }"))
        assertTrue(bar.contains("snapshotFlow { latestSelectedIndex() }"))
        assertFalse("pager feedback must not dispatch an explicit selection", bar.contains("onSelected(index)"))
    }

    @Test fun editorKeepsWhitespaceAndChecksBudgetOffMainBeforePersisting() {
        val editor = source("ui/screen/edit/PoemEditScreen.kt")
        assertTrue(editor.contains("val normalized = PoemTextCodec.singleLine(text)"))
        assertFalse("editing must not trim user text", editor.contains("singleLine(text).trim()"))
        assertTrue(editor.contains("withContext(Dispatchers.Default)"))
        assertTrue(editor.contains("PoemTextCodec.MAX_IMPORT_ROWS"))
        assertTrue(editor.contains("PoemTextCodec.MAX_IMPORT_CHARS"))
        assertTrue(editor.contains("write.join()"))
        assertTrue(editor.contains("showToast(savedMsg)"))
    }

    @Test fun longConfirmDialogScrollsOnlyContentAndKeepsActionsOutsideIt() {
        val dialog = source("ui/component/dialog/DialogMiuix.kt")
        assertTrue(dialog.contains("heightIn(max = 640.dp)"))
        assertTrue(dialog.contains("Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())"))
        assertTrue(dialog.indexOf("verticalScroll") < dialog.indexOf("Row("))
        assertTrue(dialog.contains("TextButton("))
    }
}
