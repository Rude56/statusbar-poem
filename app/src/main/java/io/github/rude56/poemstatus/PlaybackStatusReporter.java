package io.github.rude56.poemstatus;

import android.content.Context;
import android.os.IBinder;
import android.os.Bundle;

import java.util.concurrent.Executor;
import java.util.concurrent.Executors;

final class PlaybackStatusReporter {
    static final String METHOD = "poem_report_playback";
    static final String SESSION_KEY = "session";
    static final String PHASE_KEY = "phase";

    static final String NO_WINDOW = "NO_STATUS_BAR_WINDOW";

    private final IBinder session;

    PlaybackStatusReporter(IBinder session) { this.session = session; }
    private final Executor worker = Executors.newSingleThreadExecutor(r -> {
        Thread thread = new Thread(r, "poem-playback-status");
        thread.setDaemon(true);
        return thread;
    });
    private Report pending;
    private boolean sending;

    void report(Context context, PoemEngine.State phase) { enqueue(context, phase.name()); }
    void windowUnavailable(Context context) { enqueue(context, NO_WINDOW); }

    private synchronized void enqueue(Context context, String phase) {
        if (context == null) return;
        Context app = context.getApplicationContext();
        pending = new Report(app != null ? app : context, phase);
        if (sending) return;
        sending = true;
        worker.execute(this::sendPending);
    }

    private void sendPending() {
        while (true) {
            Report report;
            synchronized (this) {
                report = pending;
                pending = null;
                if (report == null) {
                    sending = false;
                    return;
                }
            }
            // Keep at most one pending snapshot if the provider is slow; never block a frame.
            try {
                Bundle extras = new Bundle();
                extras.putString("token", FeatureAudit.PROVIDER_TOKEN);
                extras.putBinder(SESSION_KEY, session);
                extras.putString(PHASE_KEY, report.phase());
                report.context().getContentResolver().call(
                        FeatureAudit.PROVIDER_AUTHORITY, METHOD, null, extras);
            } catch (RuntimeException ignored) {
                // The next phase change or configuration refresh will resend the current state.
            }
        }
    }

    private record Report(Context context, String phase) {}
}
