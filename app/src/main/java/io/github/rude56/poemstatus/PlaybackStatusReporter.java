package io.github.rude56.poemstatus;

import android.content.Context;
import android.os.IBinder;
import android.os.Bundle;

import java.util.ArrayList;
import java.util.List;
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
    private IconReport pendingIcons;
    private boolean sending;

    void report(Context context, PoemEngine.State phase) { enqueue(context, phase.name()); }
    void windowUnavailable(Context context) { enqueue(context, NO_WINDOW); }

    private synchronized void enqueue(Context context, String phase) {
        if (context == null) return;
        Context app = context.getApplicationContext();
        pending = new Report(app != null ? app : context, phase);
        scheduleSend();
    }

    synchronized void reportIcons(Context context, List<String> icons) {
        if (context == null) return;
        Context app = context.getApplicationContext();
        pendingIcons = new IconReport(app != null ? app : context, icons);
        scheduleSend();
    }

    private void scheduleSend() {
        if (sending) return;
        sending = true;
        worker.execute(this::sendPending);
    }

    private void sendPending() {
        while (true) {
            Report report;
            IconReport iconReport;
            synchronized (this) {
                report = pending;
                pending = null;
                iconReport = pendingIcons;
                pendingIcons = null;
                if (report == null && iconReport == null) {
                    sending = false;
                    return;
                }
            }
            // Keep at most one pending snapshot if the provider is slow; never block a frame.
            if (report != null) {
                Bundle extras = new Bundle();
                extras.putString(PHASE_KEY, report.phase());
                send(report.context(), METHOD, extras);
            }
            if (iconReport != null) {
                Bundle extras = new Bundle();
                List<String> icons = iconReport.icons();
                extras.putStringArrayList(IconOcclusion.ICONS, icons == null ? null : new ArrayList<>(icons));
                send(iconReport.context(), IconOcclusion.METHOD, extras);
            }
        }
    }

    private void send(Context context, String method, Bundle extras) {
        try {
            extras.putString("token", FeatureAudit.PROVIDER_TOKEN);
            extras.putBinder(SESSION_KEY, session);
            context.getContentResolver().call(FeatureAudit.PROVIDER_AUTHORITY, method, null, extras);
        } catch (RuntimeException ignored) {
            // The next change or configuration fetch will resend the current state.
        }
    }

    private record Report(Context context, String phase) {}
    private record IconReport(Context context, List<String> icons) {}
}
