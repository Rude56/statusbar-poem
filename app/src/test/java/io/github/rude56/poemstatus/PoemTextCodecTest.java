package io.github.rude56.poemstatus;

import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.*;

public class PoemTextCodecTest {
    @Test
    public void importLimitsApplyToFilesPasteAndBatchWithoutPartialMerge() {
        String atLimit = "诗\n".repeat(PoemTextCodec.MAX_IMPORT_ROWS);
        assertEquals(PoemTextCodec.MAX_IMPORT_ROWS, PoemTextCodec.decodeBackup(atLimit).size());
        for (var decode : List.<java.util.function.Function<String, List<PoemItem>>>of(
                PoemTextCodec::decode, PoemTextCodec::decodeBackup, PoemTextCodec::decodeBatch)) {
            var target = new ArrayList<>(PoemLibrary.defaults());
            var before = List.copyOf(target);
            var error = assertThrows(PoemTextCodec.FormatException.class,
                    () -> PoemTextCodec.merge(target, decode.apply(atLimit + "多一首")));
            assertTrue(error.resourceLimit);
            assertEquals(PoemTextCodec.MAX_IMPORT_ROWS + 1, error.line);
            assertEquals(before, target);
            assertTrue(assertThrows(PoemTextCodec.FormatException.class,
                    () -> decode.apply("a".repeat(PoemTextCodec.MAX_IMPORT_CHARS + 1))).resourceLimit);
            String longBody = "  " + "诗".repeat(20_000) + "  ";
            assertEquals(longBody, decode.apply(longBody).get(0).text);
            assertEquals(PoemTextCodec.MAX_IMPORT_ROWS,
                    decode.apply(" \n".repeat(PoemTextCodec.MAX_IMPORT_ROWS)).size());
            assertTrue(assertThrows(PoemTextCodec.FormatException.class,
                    () -> decode.apply(" \n".repeat(PoemTextCodec.MAX_IMPORT_ROWS) + " ")).resourceLimit);
        }
    }

    @Test
    public void sharedWriteBudgetIncludesEncodedSeparatorsAndRecoversAfterRejection() {
        var maximum = List.of(new PoemItem("max", "诗".repeat(PoemTextCodec.MAX_IMPORT_CHARS - 1), true));
        assertTrue(PoemTextCodec.fitsBatchBudget(maximum));
        assertEquals(maximum.get(0).text, PoemTextCodec.decodeBatch(PoemTextCodec.encode(maximum)).get(0).text);
        assertFalse(PoemTextCodec.fitsBatchBudget(List.of(
                new PoemItem("over", "诗".repeat(PoemTextCodec.MAX_IMPORT_CHARS), true))));
        assertFalse(PoemTextCodec.fitsBatchBudget(List.of(maximum.get(0).withEnabled(false))));
        var rows = new ArrayList<PoemItem>();
        for (int i = 0; i < PoemTextCodec.MAX_IMPORT_ROWS; i++) rows.add(new PoemItem("r" + i, " ", true));
        assertTrue(PoemTextCodec.fitsBatchBudget(rows));
        rows.add(new PoemItem("extra", " ", true));
        assertFalse(PoemTextCodec.fitsBatchBudget(rows));
        rows.remove(rows.size() - 1);
        assertTrue(PoemTextCodec.fitsBatchBudget(rows));
        var recover = List.of(new PoemItem("long", "诗".repeat(20_000), false));
        assertTrue(PoemTextCodec.fitsBatchBudget(recover));
        assertEquals(1, PoemTextCodec.decodeBatch(PoemTextCodec.encode(recover)).size());
    }

    @Test
    public void blankLinesAreSkippedButWhitespaceBodiesAndDisabledWhitespaceArePreserved() {
        String disabled = "\\\\0";
        for (var decode : List.<java.util.function.Function<String, List<PoemItem>>>of(
                PoemTextCodec::decode, PoemTextCodec::decodeBackup, PoemTextCodec::decodeBatch)) {
            var rows = decode.apply("\n \n\n 诗 \n\t\n  " + disabled + "\n");
            assertEquals(List.of(" ", " 诗 ", "\t", "  "), rows.stream().map(row -> row.text).toList());
            assertTrue(rows.get(0).enabled);
            assertFalse(rows.get(3).enabled);
            var error = assertThrows(PoemTextCodec.FormatException.class, () -> decode.apply("\n" + disabled));
            assertEquals(2, error.line);
            assertFalse(error.resourceLimit);
            assertTrue(decode.apply("\n\r\n").isEmpty());
        }
        var export = PoemTextCodec.encodeExport(List.of(new PoemItem("space", " ", true),
                new PoemItem("disabled", "  ", false), new PoemItem("empty", "", true)));
        assertEquals(" \n  " + disabled + "\n", export.text());
        assertTrue(export.fileName().startsWith("古诗库-2-"));
    }

    @Test
    public void twentyThousandCharacterBodyRoundTripsThroughExportMergeAndBatchWithIds() {
        String longBody = " " + "诗".repeat(20_000) + "  ";
        var original = List.of(new PoemItem("long", longBody, false),
                new PoemItem("space", " ", true), new PoemItem("padded", " 诗 ", false),
                new PoemItem("literal", " \t山|海｜风\\月\n尾\r ", true));
        String encoded = PoemTextCodec.encodeExport(original).text();
        for (var decode : List.<java.util.function.Function<String, List<PoemItem>>>of(
                PoemTextCodec::decode, PoemTextCodec::decodeBackup, PoemTextCodec::decodeBatch)) {
            var imported = decode.apply(encoded);
            assertEquals(encoded, PoemTextCodec.encode(imported));
            var target = new ArrayList<PoemItem>();
            assertArrayEquals(new int[]{original.size(), 0}, PoemTextCodec.merge(target, imported));
            var restored = PoemLibrary.replaceFromBatch(original, imported);
            for (int i = 0; i < original.size(); i++) {
                assertEquals(original.get(i).text, target.get(i).text);
                assertEquals(original.get(i).enabled, target.get(i).enabled);
                assertEquals(original.get(i).text, restored.get(i).text);
                assertEquals(original.get(i).id, restored.get(i).id);
                assertEquals(original.get(i).enabled, restored.get(i).enabled);
            }
            assertArrayEquals(new int[]{0, original.size()}, PoemTextCodec.merge(target, imported));
        }
    }

    @Test
    public void mergeAndBatchKeepSpaceVariantsDistinctAndOnlyNormalizeLineEndings() {
        var original = List.of(new PoemItem("same", " 甲\r\n乙 ", false),
                new PoemItem("plain", "甲\n乙", true), new PoemItem("space", " ", false));
        var target = new ArrayList<>(original);
        var incoming = List.of(new PoemItem("same", " 甲\n乙 ", true),
                new PoemItem("plain", " 甲\n乙", false), new PoemItem("space", "  ", true));
        assertArrayEquals(new int[]{2, 1}, PoemTextCodec.merge(target, incoming));
        assertEquals(5, PoemLibrary.idSet(target).size());
        assertEquals("same", target.get(0).id);
        assertFalse(target.get(0).enabled);
        assertEquals(" 甲\n乙", target.get(3).text);
        assertEquals("  ", target.get(4).text);
        var batch = PoemLibrary.replaceFromBatch(original, incoming);
        assertEquals("same", batch.get(0).id);
        assertEquals(" 甲\n乙 ", batch.get(0).text);
        assertTrue(batch.get(0).enabled);
        assertEquals(3, PoemLibrary.idSet(batch).size());
        assertFalse("plain".equals(batch.get(1).id));
        assertFalse("space".equals(batch.get(2).id));
    }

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
        assertTrue(PoemLibrary.replaceFromBatch(original, PoemTextCodec.decodeBatch("\n")).isEmpty());
        var spaces = PoemLibrary.replaceFromBatch(original, PoemTextCodec.decodeBatch(" \n"));
        assertEquals(1, spaces.size());
        assertEquals(" ", spaces.get(0).text);
    }
}
