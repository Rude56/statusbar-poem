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
    private PendingIcons pendingIcons;
    private boolean sending;

    void report(Context context, PoemEngine.State phase) { enqueue(context, phase.name()); }
    void windowUnavailable(Context context) { enqueue(context, NO_WINDOW); }

    private synchronized void enqueue(Context context, String phase) {
        if (context == null) return;
        Context app = context.getApplicationContext();
        pending = new Report(app != null ? app : context, phase);
        scheduleSend();
    }

    synchronized void reportIcons(Context context, IconInventoryReport report) {
        if (context == null) return;
        Context app = context.getApplicationContext();
        pendingIcons = new PendingIcons(app != null ? app : context, report);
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
            PendingIcons icons;
            synchronized (this) {
                report = pending;
                pending = null;
                icons = pendingIcons;
                pendingIcons = null;
                if (report == null && icons == null) {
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
            if (icons != null) {
                Bundle extras = new Bundle();
                IconInventoryReport inventory = icons.report();
                extras.putStringArrayList(IconOcclusion.ICONS,
                        inventory == null ? null : new ArrayList<>(inventory.keys()));
                if (inventory != null) {
                    extras.putBoolean(IconOcclusion.COMPLETE, inventory.complete());
                    extras.putInt(IconOcclusion.VISITED_VIEWS, inventory.visitedViews());
                    extras.putString(IconOcclusion.TRUNCATION_REASON, inventory.truncationReason());
                }
                send(icons.context(), IconOcclusion.METHOD, extras);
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
    private record PendingIcons(Context context, IconInventoryReport report) {}
}
