package io.github.rude56.poemstatus;

public final class Log {
    private static volatile boolean debug;
    private static long lastAt;
    private static String lastMsg;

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

    static boolean setRecording(boolean enabled, String session) {
        String next = enabled && DebugLogStore.isSessionId(session) ? session : "";
        String previous = recording;
        if (previous.equals(next)) return false;
        debug = false;
        if (!previous.isEmpty()) LogSink.finish(previous, snapshot());
        clearRing();
        LogSink.reset();
        if (delivery != null) delivery.reset(!next.isEmpty());
        lastMsg = null;
        synchronized (ALLOW_LOCK) {
            java.util.Arrays.fill(ALLOW_KEYS, null);
            ALLOW_SEQ = 0L;
        }
        recording = next;
        if (!next.isEmpty()) {
            startedElapsedMs = android.os.SystemClock.elapsedRealtime();
            debug = true;
            sessionHeader = "Recording started in SystemUI. " + runtimeInfo + " " + setup.get();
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

    /** 诊断日志：仅调试开关打开时输出，关闭时零开销。 */
    public static void diag(String msg) {
        if (!debug) {
            return;
        }
        android.util.Log.i(FeatureAudit.TAG, msg);
        remember(msg);
        ring(msg);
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

    public static boolean allow(String key, long minIntervalMs) {
        if (!debug) {
            return false;
        }
        long now = android.os.SystemClock.elapsedRealtime();
        synchronized (ALLOW_LOCK) {
            for (int i = 0; i < ALLOW_SLOTS; i++) {
                if (ALLOW_KEYS[i] == key) {
                    if (now - ALLOW_TIMES[i] < minIntervalMs) {
                        return false;
                    }
                    ALLOW_TIMES[i] = now;
                    return true;
                }
            }
            int slot = (int) ((ALLOW_SEQ++) % ALLOW_SLOTS);
            ALLOW_KEYS[slot] = key;
            ALLOW_TIMES[slot] = now;
            return true;
        }
    }

    private static final int ALLOW_SLOTS = 12;
    private static final String[] ALLOW_KEYS = new String[ALLOW_SLOTS];
    private static final long[] ALLOW_TIMES = new long[ALLOW_SLOTS];
    private static long ALLOW_SEQ;
    private static final Object ALLOW_LOCK = new Object();

    record Snapshot(String[] lines, long overwritten, String header) {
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
            long elapsedMs = android.os.SystemClock.elapsedRealtime() - startedElapsedMs;
            RING_BUF[ringHead] = formatRelativeTime(elapsedMs) + " "
                    + (msg.length() > 380 ? msg.substring(0, 380) : msg);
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
