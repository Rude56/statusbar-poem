package io.github.rude56.poemstatus;

import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.*;

public class PoemTextCodecTest {
    @Test
    public void exportNameCountsRowsAndHashesTheExactUtf8Text() throws Exception {
        var poems = new ArrayList<>(List.of(new PoemItem("", "诗", true), new PoemItem("", "句", false)));
        var export = PoemTextCodec.encodeExport(poems);
        poems.clear();
        byte[] bytes = export.text().getBytes(java.nio.charset.StandardCharsets.UTF_8);
        String sha1 = java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-1").digest(bytes));
        assertEquals("古诗库-2-" + sha1.substring(0, 7) + ".txt", export.fileName());
        assertEquals("诗\n句\\\\0\n", export.text());
        assertEquals("古诗库-0-da39a3e.txt", PoemTextCodec.encodeExport(poems).fileName());
    }

    @Test
    public void manualPasteReadsTheNewMarkerButPreservesUnknownEscapes() {
        var pasted = PoemTextCodec.decode("正文\\\\0\n普通\\q\\\\q\n# 正文");
        assertEquals("正文", pasted.get(0).text);
        assertFalse(pasted.get(0).enabled);
        assertEquals("普通\\q\\\\q", pasted.get(1).text);
        assertTrue(pasted.get(1).enabled);
        assertEquals("# 正文", pasted.get(2).text);
        assertEquals("原句\\\\0", PoemTextCodec.decode(PoemTextCodec.encode(
                List.of(new PoemItem("", "原句\\\\0", true)))).get(0).text);
    }

    @Test
    public void singlePoemReplacesLineBreaksWithSpaces() {
        assertEquals("甲 乙 丙 丁 戊", PoemTextCodec.singleLine("甲\r\n乙\n丙\r丁\u2028戊"));
        assertEquals("原文", PoemTextCodec.singleLine("原文"));
    }

    @Test
    public void literalDisabledSuffixSurvivesExportWithoutChangingTheSwitch() {
        String marker = "\\\\0";
        String body = "诗句" + marker;
        String backup = PoemTextCodec.encode(List.of(new PoemItem("id", body, true)));
        assertEquals("诗句" + marker.substring(0, 2) + "u005C" + marker.substring(0, 2) + "u005C0\n", backup);
        var literal = PoemTextCodec.decodeBatch(backup).get(0);
        assertEquals(body, literal.text);
        assertTrue(literal.enabled);
        var disabled = PoemTextCodec.decodeBatch(body).get(0);
        assertEquals("诗句", disabled.text);
        assertFalse(disabled.enabled);
    }

    @Test
    public void backupPreservesLiteralPrefixesEscapesAndEnabledState() {
        List<PoemItem> original = List.of(
                new PoemItem("", "1. 第一句", true), new PoemItem("", "#诗句", true),
                new PoemItem("", "// still a poem", false),
                new PoemItem("", "正文\\q|0｜\t第二行\n第三行\r尾行", false));
        String backup = PoemTextCodec.encode(original);
        assertTrue(backup.startsWith("1. 第一句\n"));
        assertTrue(backup.contains("// still a poem\\\\0\n"));
        assertFalse(backup.contains("|"));
        List<PoemItem> restored = PoemTextCodec.decodeBackup(backup);
        assertEquals(original.size(), restored.size());
        for (int i = 0; i < original.size(); i++) {
            assertEquals(original.get(i).text, restored.get(i).text);
            assertEquals(original.get(i).enabled, restored.get(i).enabled);
        }
        assertEquals(backup, PoemTextCodec.encode(PoemTextCodec.decode(backup)));
        assertEquals(backup, PoemTextCodec.encode(PoemTextCodec.decodeBackup("\uFEFF" + backup.replace("\n", "\r\n"))));
    }

    @Test
    public void manualPasteDoesNotInterpretNumberingCommentsOrDelimiters() {
        List<PoemItem> rows = PoemTextCodec.decode("1. 正文\n#诗句\n// 正文\n正文\\q\n文字|0\n\n");
        assertEquals(List.of("1. 正文", "#诗句", "// 正文", "正文\\q", "文字|0"),
                rows.stream().map(row -> row.text).toList());
        assertTrue(rows.stream().allMatch(row -> row.enabled));
    }

    @Test
    public void rejectsOldAndUnknownVersionsInsteadOfGuessingColumns() {
        for (String text : List.of("诗句|作者|出处", "诗句|0", "# statusbar-poem:1\n诗句", "# statusbar-poem:2\n诗句", "诗句｜作者｜出处")) {
            PoemTextCodec.FormatException error = assertThrows(PoemTextCodec.FormatException.class,
                    () -> PoemTextCodec.decodeBackup(text));
            assertEquals(text.startsWith("# statusbar-poem:"), error.unsupportedVersion);
            assertEquals(1, error.line);
        }
        assertTrue(PoemTextCodec.decodeBackup(PoemTextCodec.encode(List.of())).isEmpty());
    }

    @Test
    public void invalidBackupCannotMergeEvenValidRowsBeforeTheError() {
        for (String invalid : List.of("正文|1", "正文|0|0", "正文\\q", "正文\\", "|0")) {
            var target = new ArrayList<>(PoemLibrary.defaults());
            var before = List.copyOf(target);
            String backup = "valid\n" + invalid;
            PoemTextCodec.FormatException error = assertThrows(PoemTextCodec.FormatException.class,
                    () -> PoemTextCodec.merge(target, PoemTextCodec.decodeBackup(backup)));
            assertFalse(error.unsupportedVersion);
            assertEquals(2, error.line);
            assertEquals(before, target);
        }
    }

    @Test
    public void mergingUsesNormalizedBodyWithoutReenablingOldId() {
        var target = new ArrayList<>(List.of(new PoemItem("old-id", "正文\r\n第二行", false)));
        var source = List.of(new PoemItem("", "正文\n第二行", true), new PoemItem("", "新的诗", false),
                new PoemItem("", "新的诗", true));
        assertArrayEquals(new int[]{1, 2}, PoemTextCodec.merge(target, source));
        assertEquals("old-id", target.get(0).id);
        assertFalse(target.get(0).enabled);
        assertFalse(target.get(1).enabled);
    }

    @Test
    public void batchPreservesExistingDuplicateBodyIdsAndCanExplicitlyClear() {
        var original = List.of(new PoemItem("first", "同一首", false), new PoemItem("second", "同一首", true));
        String batch = PoemTextCodec.encode(original);
        assertEquals("同一首\\\\0\n同一首\n", batch);
        var restored = PoemLibrary.replaceFromBatch(original, PoemTextCodec.decodeBatch(batch + "同一首\n"));
        assertEquals(List.of("first", "second"), restored.stream().map(row -> row.id).toList());
        assertFalse(restored.get(0).enabled);
        assertTrue(restored.get(1).enabled);
        assertTrue(PoemLibrary.replaceFromBatch(original, PoemTextCodec.decodeBatch(" \n")).isEmpty());
    }
}
