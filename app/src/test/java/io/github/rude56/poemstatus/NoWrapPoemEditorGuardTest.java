package io.github.rude56.poemstatus;

import org.junit.Test;
import java.nio.file.Files;
import java.nio.file.Path;
import static org.junit.Assert.*;

/** Source architecture guards only; Android layout/IME behavior still requires device tests. */
public class NoWrapPoemEditorGuardTest {
    private static final Path SRC = Path.of("src/main/java/io/github/rude56/poemstatus");

    @Test public void nativeViewportPreservesMultilineTextInsteadOfSingleLineTransformation() throws Exception {
        String editor = source("ui/component/NoWrapPoemEditor.kt");
        assertTrue(editor.contains("AndroidView("));
        assertTrue(editor.contains("InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE"));
        assertTrue(editor.contains("setHorizontallyScrolling(true)"));
        assertFalse(editor.contains("horizontalScroll("));
        assertFalse(editor.contains("isSingleLine = true"));
        assertFalse(editor.contains("setSingleLine(true)\n"));
        assertFalse(editor.contains("replace(\"\\n\""));
    }

    @Test public void equalModelEchoDoesNotResetEditableSelectionOrIme() throws Exception {
        String editor = source("ui/component/NoWrapPoemEditor.kt");
        assertTrue(editor.contains("if (text.toString() != value)"));
        assertTrue(editor.contains("syncingText = true"));
        assertTrue(editor.contains("finally {\n                syncingText = false"));
        assertTrue(editor.contains("if (!syncingText) onValueChange"));
        assertTrue(editor.contains("onValueChange = onChange"));
        assertTrue(editor.contains("if (readOnlyMode != readOnly)"));
        assertTrue(editor.contains("keyListener = if (readOnly) null else editingKeyListener"));
        assertTrue(editor.contains("setTextIsSelectable(readOnly)"));
    }

    @Test public void bothLibraryThemesUseNativeFieldForImportAndReadOnlyExport() throws Exception {
        String material = source("ui/screen/library/LibraryMaterial.kt");
        String miuix = source("ui/screen/library/LibraryMiuix.kt");
        assertTrue(material.contains("NoWrapPoemEditor("));
        assertTrue(material.contains("Modifier.fillMaxWidth().height(168.dp)"));
        assertTrue(material.contains("value = state.importText"));
        assertTrue(material.contains("value = state.exportText"));
        assertFalse(material.contains("noWrapLines = true"));
        assertTrue(miuix.contains("NoWrapPoemEditor("));
        assertFalse(miuix.contains("BasicTextField("));
        assertFalse(miuix.contains("horizontalScroll("));
        for (String theme : new String[]{material, miuix}) {
            assertTrue(theme.contains("textColor ="));
            assertTrue(theme.contains("hintColor ="));
            assertTrue(theme.contains("cursorColor ="));
            assertTrue(theme.contains("readOnly = true"));
        }
    }

    private static String source(String name) throws Exception {
        return Files.readString(SRC.resolve(name));
    }
}
