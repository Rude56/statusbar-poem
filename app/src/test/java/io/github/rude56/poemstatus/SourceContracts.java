package io.github.rude56.poemstatus;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/** Lightweight lexical helpers for source-contract tests; offsets remain stable after masking. */
final class SourceContracts {
    /** Main source root, shared so a future package move only touches this file. */
    static final Path SRC = Path.of("src/main/java/io/github/rude56/poemstatus");
    /** Resource root for contracts that assert on shipped strings. */
    static final Path RES = Path.of("src/main/res");

    private SourceContracts() {}

    /** Reads a main-source file relative to {@link #SRC} as UTF-8. */
    static String source(String relative) { return read(SRC.resolve(relative)); }

    /** Reads any contract input as UTF-8 without leaking checked IO exceptions into tests. */
    static String read(Path path) {
        try {
            return Files.readString(path, StandardCharsets.UTF_8);
        } catch (IOException failure) {
            throw new UncheckedIOException(path.toString(), failure);
        }
    }

    /** Removes comments while preserving literals, line breaks and source offsets. */
    static String code(String source) {
        StringBuilder out = new StringBuilder(source.length());
        State state = State.CODE;
        int blockDepth = 0;
        for (int i = 0; i < source.length(); i++) {
            char c = source.charAt(i);
            char next = at(source, i + 1);
            char third = at(source, i + 2);
            switch (state) {
                case CODE -> {
                    if (c == '/' && next == '/') {
                        out.append("  ");
                        i++;
                        state = State.LINE_COMMENT;
                    } else if (c == '/' && next == '*') {
                        out.append("  ");
                        i++;
                        blockDepth = 1;
                        state = State.BLOCK_COMMENT;
                    } else if (c == '"' && next == '"' && third == '"') {
                        out.append("\"\"\"");
                        i += 2;
                        state = State.TEXT_BLOCK;
                    } else if (c == '"') {
                        out.append(c);
                        state = State.STRING;
                    } else if (c == '\'') {
                        out.append(c);
                        state = State.CHARACTER;
                    } else if (c == '`') {
                        // Kotlin backtick identifiers are searchable code, but braces in an
                        // identifier must not participate in block matching.
                        out.append(c);
                        state = State.BACKTICK;
                    } else {
                        out.append(c);
                    }
                }
                case LINE_COMMENT -> {
                    out.append(newline(c) ? c : ' ');
                    if (newline(c)) state = State.CODE;
                }
                case BLOCK_COMMENT -> {
                    if (c == '/' && next == '*') {
                        out.append("  ");
                        i++;
                        blockDepth++;
                    } else if (c == '*' && next == '/') {
                        out.append("  ");
                        i++;
                        if (--blockDepth == 0) state = State.CODE;
                    } else out.append(newline(c) ? c : ' ');
                }
                case STRING, CHARACTER -> {
                    out.append(c);
                    if (c == '\\' && i + 1 < source.length()) {
                        out.append(source.charAt(++i));
                    } else if ((state == State.STRING && c == '"')
                            || (state == State.CHARACTER && c == '\'')) {
                        state = State.CODE;
                    }
                }
                case TEXT_BLOCK -> {
                    out.append(c);
                    if (c == '"' && next == '"' && third == '"'
                            && !isEscaped(source, i)) {
                        out.append("\"\"");
                        i += 2;
                        state = State.CODE;
                    }
                }
                case BACKTICK -> {
                    out.append(c);
                    if (c == '`') state = State.CODE;
                }
            }
        }
        return out.toString();
    }

    /** Extracts the unique lexical occurrence of a signature through its matching body brace. */
    static String body(String source, String signature) {
        String raw = code(source);
        String masked = maskLiterals(raw);
        int found = -1;
        int from = 0;
        while (true) {
            int candidate = masked.indexOf(signature, from);
            if (candidate < 0) break;
            int open = nextOpeningBrace(masked, candidate + signature.length());
            if (open >= 0) {
                if (found >= 0) throw new AssertionError("Ambiguous signature " + signature);
                found = open;
            }
            from = candidate + 1;
        }
        if (found < 0) throw new AssertionError("Missing body for " + signature);
        int close = matchingBrace(masked, found);
        if (close < 0) throw new AssertionError("Unclosed body for " + signature);
        return raw.substring(found + 1, close);
    }

    /**
     * Masks literals as well as comments for lexical signature and brace matching.
     * Internal to {@link #body}; callers outside it must pass output of {@link #code}
     * (comment-free, same offsets) or masking will reject the input.
     */
    static String maskLiterals(String source) {
        StringBuilder out = new StringBuilder(source.length());
        State state = State.CODE;
        for (int i = 0; i < source.length(); i++) {
            char c = source.charAt(i);
            char next = at(source, i + 1);
            char third = at(source, i + 2);
            switch (state) {
                case CODE -> {
                    if (c == '"' && next == '"' && third == '"') {
                        out.append("   "); i += 2; state = State.TEXT_BLOCK;
                    } else if (c == '"') { out.append(' '); state = State.STRING; }
                    else if (c == '\'') { out.append(' '); state = State.CHARACTER; }
                    else if (c == '`') { out.append(' '); state = State.BACKTICK; }
                    else out.append(c);
                }
                case STRING, CHARACTER -> {
                    out.append(newline(c) ? c : ' ');
                    if (c == '\\' && i + 1 < source.length()) {
                        char escaped = source.charAt(++i);
                        out.append(newline(escaped) ? escaped : ' ');
                    } else if ((state == State.STRING && c == '"')
                            || (state == State.CHARACTER && c == '\'')) state = State.CODE;
                }
                case TEXT_BLOCK -> {
                    out.append(newline(c) ? c : ' ');
                    if (c == '"' && next == '"' && third == '"' && !isEscaped(source, i)) {
                        out.append("  "); i += 2; state = State.CODE;
                    }
                }
                case BACKTICK -> {
                    out.append(newline(c) ? c : ' ');
                    if (c == '`') state = State.CODE;
                }
                case LINE_COMMENT, BLOCK_COMMENT -> throw new AssertionError("Comments must be removed first");
            }
        }
        return out.toString();
    }

    private static int nextOpeningBrace(String masked, int from) {
        for (int i = from; i < masked.length(); i++) {
            char c = masked.charAt(i);
            if (c == '{') return i;
            if (c == ';' || c == '}') return -1;
        }
        return -1;
    }

    private static int matchingBrace(String masked, int open) {
        int depth = 1;
        for (int i = open + 1; i < masked.length(); i++) {
            char c = masked.charAt(i);
            if (c == '{') depth++;
            else if (c == '}' && --depth == 0) return i;
        }
        return -1;
    }

    private static boolean isEscaped(String text, int index) {
        int slashes = 0;
        for (int i = index - 1; i >= 0 && text.charAt(i) == '\\'; i--) slashes++;
        return (slashes & 1) != 0;
    }

    private static boolean newline(char c) {
        return c == '\n' || c == '\r';
    }

    private static char at(String text, int index) {
        return index < text.length() ? text.charAt(index) : '\0';
    }

    private enum State { CODE, LINE_COMMENT, BLOCK_COMMENT, STRING, CHARACTER, TEXT_BLOCK, BACKTICK }
}
