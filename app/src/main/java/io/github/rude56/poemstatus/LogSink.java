package io.github.rude56.poemstatus;

import android.net.Uri;
import android.os.Bundle;

import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/** The SystemUI main thread never waits for the provider or formats a final snapshot. */
final class LogSink {
    private static final Object STATE_LOCK = new Object();
    private static volatile android.content.Context context;
    private static String lastPushed;
    private static long generation;

    private static final ExecutorService IO = new ThreadPoolExecutor(1, 1, 0L, TimeUnit.MILLISECONDS,
            new ArrayBlockingQueue<>(2), r -> {
                Thread t = new Thread(r, "poem-log-sink");
                t.setDaemon(true);
                return t;
            });
    private static final AtomicBoolean BUSY = new AtomicBoolean(false);

    private LogSink() {}

    static void init(android.content.Context ctx) {
        if (ctx != null) {
            android.content.Context app = ctx.getApplicationContext();
            context = app == null ? ctx : app;
        }
    }

    static boolean flushIfDebug(String foregroundSummary) {
        if (!Log.debug()) return true;
        var ctx = context;
        if (ctx == null) return false;
        final long epoch;
        final String session;
        synchronized (STATE_LOCK) {
            if (!BUSY.compareAndSet(false, true)) return false;
            epoch = generation;
            session = Log.recording();
        }
        try {
            IO.execute(() -> {
                try {
                    push(ctx, epoch, session, foregroundSummary);
                } catch (RuntimeException ignored) {
                    Log.deliveryFailed(session);
                } finally {
                    BUSY.set(false);
                }
            });
            return true;
        } catch (RuntimeException ignored) {
            BUSY.set(false);
            return false;
        }
    }

    private static void push(android.content.Context ctx, long epoch, String session, String foregroundSummary) {
        if (!Log.debug()) return;
        String text = Log.snapshot().text();
        if (!text.isEmpty() && !foregroundSummary.isEmpty()) text += "\n\n" + foregroundSummary;
        var resolver = ctx.getContentResolver();
        synchronized (STATE_LOCK) {
            if (epoch != generation || !Log.debug() || !session.equals(Log.recording())
                    || text.isEmpty() || text.equals(lastPushed)) return;
        }
        if (send(resolver, session, text, false)) {
            synchronized (STATE_LOCK) {
                if (epoch == generation && Log.debug()) lastPushed = text;
            }
        } else {
            Log.deliveryFailed(session);
        }
    }

    static void finish(String session, Log.Snapshot snapshot) {
        var ctx = context;
        if (ctx == null) return;
        try {
            IO.execute(() -> {
                try {
                    send(ctx.getContentResolver(), session, snapshot.text(), true);
                } catch (RuntimeException ignored) {
                    // Export can still use the last synchronized copy.
                }
            });
        } catch (RuntimeException ignored) {
            // Keep the worker bounded during rapid recording changes.
        }
    }

    private static boolean send(android.content.ContentResolver resolver, String session, String text, boolean complete) {
        Bundle extras = new Bundle();
        extras.putString("token", FeatureAudit.PROVIDER_TOKEN);
        extras.putString("session", session);
        extras.putString("text", text);
        extras.putBoolean("complete", complete);
        try {
            Bundle result = resolver.call(Uri.parse("content://" + FeatureAudit.PROVIDER_AUTHORITY),
                    FeatureAudit.PROVIDER_LOG_METHOD, null, extras);
            return result != null && result.getBoolean("accepted");
        } catch (RuntimeException ignored) {
            return false;
        }
    }

    static void exportSnapshot(android.os.Messenger reply, Log.Snapshot snapshot, String counters) {
        try {
            IO.execute(() -> {
                Bundle data = new Bundle();
                data.putString("text", snapshot.text() + "\n\n" + counters);
                data.putInt("count", snapshot.lines().length);
                data.putLong("omitted", snapshot.overwritten());
                data.putLong("processStart", android.os.Process.getStartElapsedRealtime());
                LogExportChannel.reply(reply, data);
            });
        } catch (java.util.concurrent.RejectedExecutionException busy) {
            LogExportChannel.reply(reply, null);
        }
    }

    static void reset() {
        synchronized (STATE_LOCK) {
            lastPushed = null;
            generation++;
        }
    }
}
