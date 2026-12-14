package io.github.rude56.poemstatus;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

public final class PoemTextCodec {
    // Bound object count as well as text size, including paste and batch-edit paths.
    public static final int MAX_IMPORT_ROWS = 20_000;
    public static final int MAX_IMPORT_CHARS = 8 * 1024 * 1024;
    private static final String OLD_HEADER = "# statusbar-poem:";
    private static final String ESCAPE = "\\\\";
    private static final String DISABLED = ESCAPE + '0';
    private static final Pattern LINE_BREAK = Pattern.compile("\\R");

    private PoemTextCodec() {
    }

    public record Export(String text, String fileName) { }

    public static Export encodeExport(List<PoemItem> items) {
        StringBuilder out = new StringBuilder();
        int count = encodeRows(items, out);
        String text = out.toString();
        return new Export(text, "古诗库-" + count + '-' + sha1Prefix(text) + ".txt");
    }

    private static String sha1Prefix(String text) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-1").digest(text.getBytes(StandardCharsets.UTF_8));
            StringBuilder prefix = new StringBuilder(7);
            for (int i = 0; i < 7; i++) {
                prefix.append(Character.forDigit((digest[i / 2] >> (i % 2 == 0 ? 4 : 0)) & 0xf, 16));
            }
            return prefix.toString();
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    public static String singleLine(String text) {
        return LINE_BREAK.matcher(text).replaceAll(" ");
    }

    public static String encode(List<PoemItem> items) {
        StringBuilder out = new StringBuilder();
        encodeRows(items, out);
        return out.toString();
    }

    /** Call off the UI thread: count the actual escaped batch representation, including separators. */
    public static boolean fitsBatchBudget(List<PoemItem> items) {
        int rows = 0;
        for (PoemItem item : items) {
            if (item != null && !item.text.isEmpty() && ++rows > MAX_IMPORT_ROWS) return false;
        }
        return encode(items).length() <= MAX_IMPORT_CHARS;
    }

    private static int encodeRows(List<PoemItem> items, StringBuilder out) {
        int count = 0;
        for (PoemItem poem : items) {
            if (poem == null || poem.text.isEmpty()) continue;
            for (int i = 0; i < poem.text.length(); i++) {
                char c = poem.text.charAt(i);
                switch (c) {
                    case '\\' -> out.append(ESCAPE).append("u005C");
                    case '|' -> out.append(ESCAPE).append("u007C");
                    case '｜' -> out.append(ESCAPE).append("uFF5C");
                    case '\t' -> out.append(ESCAPE).append('t');
                    case '\n' -> out.append(ESCAPE).append('n');
                    case '\r' -> out.append(ESCAPE).append('r');
                    case '\ufeff' -> out.append(ESCAPE).append("uFEFF");
                    case '#' -> {
                        if (i == 0 && poem.text.startsWith(OLD_HEADER)) out.append(ESCAPE).append("u0023");
                        else out.append(c);
                    }
                    default -> out.append(c);
                }
            }
            if (!poem.enabled) out.append(DISABLED);
            out.append('\n');
            count++;
        }
        return count;
    }

    public static List<PoemItem> decode(String text) {
        return parse(text, false);
    }

    public static List<PoemItem> decodeBackup(String text) {
        return parse(text, true);
    }

    public static List<PoemItem> decodeBatch(String text) {
        return parse(text, true);
    }

    private static List<PoemItem> parse(String text, boolean strict) {
        List<PoemItem> out = new ArrayList<>();
        String source = text == null ? "" : text;
        if (source.length() > MAX_IMPORT_CHARS) throw new FormatException(1, false, true);
        if (source.startsWith("\uFEFF")) source = source.substring(1);
        try (BufferedReader input = new BufferedReader(new StringReader(source))) {
            int number = 0;
            for (String line; (line = input.readLine()) != null; ) {
                number++;
                if (number == 1 && line.startsWith(OLD_HEADER)) throw new FormatException(number, true);
                if (!line.isEmpty()) {
                    if (out.size() >= MAX_IMPORT_ROWS) throw new FormatException(number, false, true);
                    out.add(decodeRecord(line, number, strict));
                }
            }
        } catch (IOException impossible) {
            throw new IllegalStateException(impossible);
        }
        return out;
    }

    private static PoemItem decodeRecord(String line, int number, boolean strict) {
        boolean enabled = !line.endsWith(DISABLED);
        int end = line.length() - (enabled ? 0 : DISABLED.length());
        StringBuilder text = new StringBuilder(end);
        for (int i = 0; i < end; ) {
            char c = line.charAt(i);
            if (c == '\\' && i + 1 < end && line.charAt(i + 1) == '\\') {
                int escapeStart = i + ESCAPE.length();
                int size = escapeSize(line, escapeStart, end);
                if (size > 0) {
                    text.append(escapeChar(line, escapeStart, size));
                    i = escapeStart + size;
                    continue;
                }
            }
            if (strict && (c == '\\' || c == '|' || c == '｜')) throw new FormatException(number, false);
            text.append(c);
            i++;
        }
        String body = text.toString();
        if (body.isEmpty()) throw new FormatException(number, false);
        return new PoemItem("", body, enabled);
    }

    private static int escapeSize(String line, int start, int end) {
        if (start >= end) return 0;
        char key = line.charAt(start);
        if (key == 'n' || key == 'r' || key == 't') return 1;
        if (key != 'u' || start + 5 > end) return 0;
        return switch (line.substring(start + 1, start + 5)) {
            case "005C", "007C", "FF5C", "0023", "FEFF" -> 5;
            default -> 0;
        };
    }

    private static char escapeChar(String line, int start, int size) {
        if (size == 5) return (char) Integer.parseInt(line, start + 1, start + 5, 16);
        return switch (line.charAt(start)) {
            case 'n' -> '\n';
            case 'r' -> '\r';
            default -> '\t';
        };
    }

    public static int[] merge(List<PoemItem> target, List<PoemItem> source) {
        Set<String> bodies = new HashSet<>();
        Set<String> ids = PoemLibrary.idSet(target);
        for (PoemItem poem : target) bodies.add(PoemLibrary.normalizedBody(poem.text));
        int added = 0;
        int skipped = 0;
        for (PoemItem poem : source) {
            if (!bodies.add(PoemLibrary.normalizedBody(poem.text))) {
                skipped++;
                continue;
            }
            target.add(PoemLibrary.withUniqueId(poem, ids));
            added++;
        }
        return new int[]{added, skipped};
    }

    public static final class FormatException extends IllegalArgumentException {
        public final int line;
        public final boolean unsupportedVersion;
        public final boolean resourceLimit;

        private FormatException(int line, boolean unsupportedVersion) {
            this(line, unsupportedVersion, false);
        }

        private FormatException(int line, boolean unsupportedVersion, boolean resourceLimit) {
            super((resourceLimit ? "Poem import limit exceeded at line " : "Invalid poem text at line ") + line);
            this.line = line;
            this.unsupportedVersion = unsupportedVersion;
            this.resourceLimit = resourceLimit;
        }
    }
}
