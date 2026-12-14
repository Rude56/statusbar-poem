package io.github.rude56.poemstatus;

import android.content.Context;
import android.util.AtomicFile;

import java.io.File;
import java.io.FileNotFoundException;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.regex.Pattern;

/** The private spool holds at most one recording and ignores delayed pushes from old sessions. */
public final class DebugLogStore {
    private static final Pattern SESSION = Pattern.compile("[0-9]{13}-[0-9a-f]{32}");
    // 500 timestamped events plus the sampler's bounded 48-row scene and counters.
    private static final int MAX_CHARS = 224 * 1024;
    private static final Snapshot EMPTY = new Snapshot(false, "");

    private DebugLogStore() {}

    public record Snapshot(boolean complete, String text) {}

    public static boolean isSessionId(String id) {
        return id != null && SESSION.matcher(id).matches();
    }

    static synchronized boolean accept(Context ctx, String id, String text, boolean complete) throws IOException {
        var prefs = ConfigStore.prefs(ctx);
        if (!isSessionId(id) || !id.equals(prefs.getString(ConfigKeys.DEBUG_SESSION, ""))
                || text == null || text.length() > MAX_CHARS || (!complete && text.isEmpty())) {
            return false;
        }
        AtomicFile file = file(ctx);
        Snapshot before = read(file, id);
        Snapshot next = merge(before, new Snapshot(complete, text));
        if (next == before) return true;
        FileOutputStream out = file.startWrite();
        try {
            out.write((id + "\n" + (next.complete ? "1\n" : "0\n") + next.text)
                    .getBytes(StandardCharsets.UTF_8));
            file.finishWrite(out);
        } catch (IOException | RuntimeException e) {
            file.failWrite(out);
            throw e;
        }
        return true;
    }

    static Snapshot merge(Snapshot before, Snapshot next) {
        if (before.complete) return before;
        if (next.complete && next.text.isEmpty()) return new Snapshot(true, before.text);
        return next.equals(before) ? before : next;
    }

    public static synchronized Snapshot read(Context ctx, String id) throws IOException {
        return read(file(ctx), id);
    }

    private static Snapshot read(AtomicFile file, String id) throws IOException {
        try {
            String stored = new String(file.readFully(), StandardCharsets.UTF_8);
            int end = id.length();
            if (stored.length() >= end + 3 && stored.startsWith(id + "\n")
                    && stored.charAt(end + 2) == '\n') {
                return new Snapshot(stored.charAt(end + 1) == '1', stored.substring(end + 3));
            }
        } catch (FileNotFoundException missing) {
            if (file.getBaseFile().exists()) throw missing;
        }
        return EMPTY;
    }

    public static synchronized void clear(Context ctx, String id) throws IOException {
        // A new recording may already have started when asynchronous cleanup runs.
        AtomicFile file = file(ctx);
        String prefix = id + "\n";
        try (var input = file.openRead()) {
            if (!prefix.equals(new String(input.readNBytes(prefix.length()), StandardCharsets.US_ASCII))) return;
        } catch (FileNotFoundException ignored) {
            return;
        }
        file.delete();
    }

    private static AtomicFile file(Context ctx) {
        return new AtomicFile(new File(ctx.getNoBackupFilesDir(), "debug-recording"));
    }
}
