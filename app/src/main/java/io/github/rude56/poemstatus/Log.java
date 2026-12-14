package io.github.rude56.poemstatus;

public final class Log {
    private static volatile boolean debug;
    private static long lastAt;
    private static String lastMsg;

    public static final String RECORDING_HEADER = "Recording started in SystemUI. format=3 ";
    static final int RING = 500;
    private static final String[] RING_BUF = new String[RING];
    private static int ringHead;
    private static int ringCount;
    private static long overwritten;
    private static long startedElapsedMs;
    private static final Object RING_LOCK = new Object();

    private Log() {
    }

    private static volatile String recording = "";
    private static String runtimeInfo = "";
    private static String sessionHeader = "";
    private static volatile LogDelivery delivery;
    private static java.util.function.Supplier<String> setup = () -> "";

    static void attachDelivery(LogDelivery value, java.util.function.Supplier<String> sessionSetup) {
        setup = sessionSetup;
        delivery = value;
    }

    static void setRuntimeInfo(String text) {
        String line = text.replace('\r', ' ').replace('\n', ' ');
        runtimeInfo = line.substring(0, Math.min(line.length(), 140));
    }

    static String recording() {
        return recording;
    }

    static boolean setRecording(boolean enabled, String session, java.util.function.Supplier<String> counters) {
        String next = enabled && DebugLogStore.isSessionId(session) ? session : "";
        String previous = recording;
        if (previous.equals(next)) return false;
        debug = false;
        if (!previous.isEmpty()) LogSink.finish(previous, snapshot(), counters.get());
        clearRing();
        LogSink.reset();
        if (delivery != null) delivery.reset(!next.isEmpty());
        lastMsg = null;
        recording = next;
        if (!next.isEmpty()) {
            startedElapsedMs = android.os.SystemClock.elapsedRealtime();
            debug = true;
            sessionHeader = RECORDING_HEADER + runtimeInfo + " " + setup.get();
            i(sessionHeader);
        }
        return true;
    }

    public static boolean debug() {
        return debug;
    }

    public static void i(String msg) {
        if (!debug) {
            return;
        }
        android.util.Log.i(FeatureAudit.TAG, msg);
        remember(msg);
        ring(msg);
    }

    public static void diag(String msg) { i(msg); }

    // UI text belongs in the requested report, not the process-wide Android log.
    static void recordOnly(String msg) { if (debug) ring(msg); }

    static long recordingElapsedMs() { return android.os.SystemClock.elapsedRealtime() - startedElapsedMs; }

    static String boundedLine(String text, int limit) {
        if (text.length() <= limit) return text;
        int end = limit - 1;
        if (end > 0 && Character.isHighSurrogate(text.charAt(end - 1))) end--;
        return text.substring(0, end) + "…";
    }

    /** Quote a field without letting a line break turn its contents into a timeline event. */
    static String field(CharSequence raw, int limit) {
        if (raw == null) return "null";
        if (limit < 3) throw new IllegalArgumentException("field limit");
        StringBuilder out = new StringBuilder().append('"');
        for (int i = 0; i < raw.length();) {
            int cp = Character.codePointAt(raw, i);
            i += Character.charCount(cp);
            int before = out.length();
            switch (cp) {
                case '\n' -> out.append("\\n");
                case '\r' -> out.append("\\r");
                case '\t' -> out.append("\\t");
                case '"', '\\' -> out.append('\\').appendCodePoint(cp);
                default -> {
                    if (Character.isISOControl(cp) || cp == 0x2028 || cp == 0x2029
                            || (cp >= 0xd800 && cp <= 0xdfff)) {
                        out.append("\\u").append(Integer.toHexString(0x10000 | cp), 1, 5);
                    } else out.appendCodePoint(cp);
                }
            }
            if (out.length() + (i == raw.length() ? 1 : 2) > limit) {
                out.setLength(before);
                out.append('…');
                break;
            }
        }
        return out.append('"').toString();
    }

    public static void d(String msg) {
        if (!debug) {
            return;
        }
        long now = android.os.SystemClock.elapsedRealtime();
        if (msg != null && msg.equals(lastMsg) && now - lastAt < 1000L) {
            return;
        }
        lastAt = now;
        lastMsg = msg;
        android.util.Log.d(FeatureAudit.TAG, msg);
        ring(msg);
    }

    public static void w(String msg) {
        if (!debug) {
            return;
        }
        android.util.Log.w(FeatureAudit.TAG, msg);
        ring("W " + msg);
    }

    record Snapshot(String[] lines, long overwritten, String header) {
        String withCounters(String counters) {
            String text = text();
            return text.isEmpty() || counters.isEmpty() ? text : text + "\n\n" + counters;
        }

        String text() {
            String body = String.join("\n", lines);
            return overwritten == 0 ? body : header + "\n较早的日志已被覆盖 / Earlier lines overwritten: "
                    + overwritten + "\n" + body;
        }
    }

    static Snapshot snapshot() {
        synchronized (RING_LOCK) {
            String[] lines = new String[ringCount];
            int start = (ringHead - ringCount + RING) % RING;
            for (int i = 0; i < ringCount; i++) lines[i] = RING_BUF[(start + i) % RING];
            return new Snapshot(lines, overwritten, sessionHeader);
        }
    }

    static void deliveryFailed(String session) {
        LogDelivery d = delivery;
        if (d != null && debug && session.equals(recording)) d.failed();
    }

    static void requestFlush() {
        LogDelivery d = delivery;
        if (debug && d != null) d.changed();
    }

    private static void clearRing() {
        synchronized (RING_LOCK) {
            ringHead = 0;
            ringCount = 0;
            overwritten = 0;
            for (int i = 0; i < RING; i++) {
                RING_BUF[i] = null;
            }
        }
    }

    private static void ring(String msg) {
        if (msg == null) {
            return;
        }
        synchronized (RING_LOCK) {
            if (!debug) return;
            RING_BUF[ringHead] = formatRelativeTime(recordingElapsedMs()) + " " + boundedLine(msg, 380);
            ringHead = (ringHead + 1) % RING;
            if (ringCount < RING) {
                ringCount++;
            } else {
                overwritten++;
            }
        }
        requestFlush();
    }

    static String formatRelativeTime(long elapsedMs) {
        return "+" + (elapsedMs / 1000L) + "." + pad3(elapsedMs % 1000L) + "s";
    }

    private static String pad3(long v) {
        if (v < 10) {
            return "00" + v;
        }
        if (v < 100) {
            return "0" + v;
        }
        return String.valueOf(v);
    }

    private static void remember(String msg) {
        lastMsg = msg;
        lastAt = android.os.SystemClock.elapsedRealtime();
    }
}
