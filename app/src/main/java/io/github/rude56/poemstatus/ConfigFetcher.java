package io.github.rude56.poemstatus;

import android.content.ContentResolver;
import android.content.Context;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.os.Looper;

import java.io.InputStream;
import java.util.concurrent.SynchronousQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

final class ConfigFetcher {
    private static final long IN_FLIGHT_TIMEOUT_MS = 30_000L;
    private static final int MAX_WORKERS = 2;

    // Binder 不保证可中断：最多两个线程，满载直接失败，不排队。
    private static final ThreadPoolExecutor IO = new ThreadPoolExecutor(
            0, MAX_WORKERS, 60L, TimeUnit.SECONDS,
            new SynchronousQueue<>(), r -> {
                Thread t = new Thread(r, "poem-config-fetch");
                t.setDaemon(true);
                return t;
            });

    interface Callback {
        void onResult(ConfigSnapshot.ReadResult snapshot);
    }

    private static final android.os.Handler MAIN =
            new android.os.Handler(Looper.getMainLooper());

    private ConfigFetcher() {
    }

    static void fetchAsync(Context ctx, byte[] lastDigest, Callback cb) {
        if (ctx == null) {
            MAIN.post(() -> cb.onResult(null));
            return;
        }

        final AtomicBoolean completed = new AtomicBoolean(false);
        final Runnable timeout = () -> finish(completed, cb, null);
        MAIN.postDelayed(timeout, IN_FLIGHT_TIMEOUT_MS);

        final Context appContext;
        try {
            Context application = ctx.getApplicationContext();
            appContext = application == null ? ctx : application;
            IO.execute(() -> {
                ConfigSnapshot.ReadResult snapshot = null;
                try {
                    snapshot = fetchBlocking(appContext, lastDigest);
                } catch (Throwable t) {
                    Log.w("CONF fetch failed: " + t.getClass().getSimpleName());
                }
                ConfigSnapshot.ReadResult result = snapshot;
                MAIN.post(() -> {
                    MAIN.removeCallbacks(timeout);
                    finish(completed, cb, result);
                });
            });
        } catch (Throwable t) {
            MAIN.removeCallbacks(timeout);
            MAIN.post(() -> finish(completed, cb, null));
        }
    }

    private static void finish(AtomicBoolean completed, Callback cb, ConfigSnapshot.ReadResult result) {
        if (completed.compareAndSet(false, true)) {
            cb.onResult(result);
        }
    }

    private static ConfigSnapshot.ReadResult fetchBlocking(Context ctx, byte[] lastDigest) throws Exception {
        ContentResolver cr = ctx.getContentResolver();
        if (cr == null) return null;
        Uri uri = Uri.parse("content://" + FeatureAudit.PROVIDER_AUTHORITY + "/config")
                .buildUpon().appendQueryParameter("token", FeatureAudit.PROVIDER_TOKEN).build();
        ParcelFileDescriptor fd = cr.openFileDescriptor(uri, "r");
        if (fd == null) return null;
        try (InputStream input = new ParcelFileDescriptor.AutoCloseInputStream(fd)) {
            return ConfigSnapshot.read(input, lastDigest);
        }
    }
}
