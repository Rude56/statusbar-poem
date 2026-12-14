package io.github.rude56.poemstatus;

import java.util.function.Consumer;

/** Main-thread scheduling policy, separate from the OEM-specific task probes. */
final class ForegroundMonitor {
    private static final long FALLBACK_MS = 5_000L;
    private static final long WATCHDOG_MS = 15_000L;
    private static final long MIN_REFRESH_GAP_MS = 400L;
    private static final long QUERY_TIMEOUT_MS = 5_000L;

    interface Scheduler {
        long now();
        void post(Runnable action, long delayMs);
        void cancel(Runnable action);
    }

    interface Query {
        void start(Consumer<String> result);
    }

    private final Scheduler scheduler;
    private final Query query;
    private final Consumer<String> changed;
    private final Runnable refresh = this::launchWhenReady;
    private final Runnable poll = this::poll;
    private Runnable timeout;
    private boolean active;
    private boolean awaitingFirstResult;
    private boolean observedEvent;
    private boolean requested;
    private long requestId;
    private long inFlight;
    private long nextAllowedAt;
    private String current = "";
    private boolean measuring;
    private long taskEvents;
    private long queries;
    private long periodicChecks;

    ForegroundMonitor(Scheduler scheduler, Query query, Consumer<String> changed) {
        this.scheduler = scheduler;
        this.query = query;
        this.changed = changed;
    }

    static boolean shouldTrack(boolean enabled, boolean hasWhitelist, boolean interactive) {
        return enabled && hasWhitelist && interactive;
    }

    String current() {
        return current;
    }

    void forgetCurrent() { current = ""; }

    void setMeasuring(boolean next) {
        measuring = next;
        taskEvents = queries = periodicChecks = 0;
    }

    String diagnosticSummary() {
        long interval = !active ? 0L : observedEvent ? WATCHDOG_MS : FALLBACK_MS;
        return "FG summary taskEvents=" + taskEvents + " probesRequested=" + queries
                + " periodicChecks=" + periodicChecks + " checkIntervalMs=" + interval;
    }

    void setActive(boolean next) {
        if (active == next) return;
        active = next;
        if (next) {
            awaitingFirstResult = true;
            nextAllowedAt = scheduler.now();
            requestRefresh();
            schedulePoll();
        } else {
            scheduler.cancel(poll);
            scheduler.cancel(refresh);
            clearInFlight();
            requested = false;
            // Sleep retains the last result only until the first query after wake.
        }
    }

    void taskChanged() {
        if (!active) return;
        if (measuring) taskEvents++;
        if (!observedEvent) {
            observedEvent = true;
            schedulePoll();
        }
        requestRefresh();
    }

    private void poll() {
        if (!active) return;
        if (measuring) periodicChecks++;
        requestRefresh();
        schedulePoll();
    }

    private void schedulePoll() {
        scheduler.cancel(poll);
        if (active) scheduler.post(poll, observedEvent ? WATCHDOG_MS : FALLBACK_MS);
    }

    private void requestRefresh() {
        if (!active || requested) return;
        requested = true;
        launchWhenReady();
    }

    private void launchWhenReady() {
        if (!active || !requested || inFlight != 0L) return;
        long now = scheduler.now();
        if (now < nextAllowedAt) {
            scheduler.post(refresh, nextAllowedAt - now);
            return;
        }
        requested = false;
        long id = ++requestId;
        inFlight = id;
        nextAllowedAt = now + MIN_REFRESH_GAP_MS;
        timeout = () -> finish(id, "");
        scheduler.post(timeout, QUERY_TIMEOUT_MS);
        if (measuring) queries++;
        query.start(pkg -> finish(id, pkg));
    }

    private void finish(long id, String pkg) {
        if (!active || id != inFlight) return;
        clearInFlight();
        String next = pkg == null ? "" : pkg;
        if ((awaitingFirstResult || !next.isEmpty()) && !next.equals(current)) {
            current = next;
            changed.accept(next);
        }
        awaitingFirstResult = false;
        launchWhenReady();
    }

    private void clearInFlight() {
        if (timeout != null) scheduler.cancel(timeout);
        timeout = null;
        inFlight = 0L;
    }
}
