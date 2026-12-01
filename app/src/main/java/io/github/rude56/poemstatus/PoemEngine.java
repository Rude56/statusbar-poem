package io.github.rude56.poemstatus;

import java.util.List;
import java.util.function.LongSupplier;

public final class PoemEngine {
    public enum State {IDLE, CRAWL, CLOCK, PAUSED}

    public interface Host {
        boolean startCrawl(PoemItem poem, int speedPx);
        void suspendCrawl();
        void stopCrawl();
        void restoreModules();
        void requestPlaybackCheck();
        void scheduleClock(long delayMs);
        void cancelClock();
        void onStateChanged(State state);
        default void onPaused(String reason) {}
        default void onClockPhase(boolean resumed, long remainingMs) {}
    }

    private final Host host;
    private final LongSupplier uptimeMs;
    private PoemConfig config = new PoemConfig();
    private List<PoemItem> library = List.of();
    private PoemLibrary.Playback playback;
    private State state = State.IDLE;
    private State suspended = State.IDLE;
    private PoemItem current;
    private boolean awaitingNextPoem;
    private long clockShownMs;
    private long clockSinceMs;
    private String lastPauseReason = "";

    public PoemEngine(Host host, LongSupplier uptimeMs) {
        this.host = host;
        this.uptimeMs = uptimeMs;
    }

    public State state() {
        return state;
    }

    public boolean frameCallbackActive() {
        return state == State.CRAWL && !awaitingNextPoem;
    }

    public PoemItem currentPoem() {
        return current;
    }

    public String lastPauseReason() {
        return lastPauseReason;
    }

    public void configure(PoemConfig cfg, List<PoemItem> enabledPoems) {
        PoemConfig next = cfg == null ? new PoemConfig() : cfg.copy();
        next.normalized();
        List<PoemItem> poems = enabledPoems == null ? List.of() : enabledPoems;
        boolean clockChanged = next.clockSeconds != config.clockSeconds;
        boolean libraryChanged = !sameLibrary(library, poems);
        boolean orderChanged = !next.orderMode.equals(config.orderMode);
        config = next;
        library = poems;
        if (!config.enabled || poems.isEmpty()) {
            String reason = config.enabled ? "empty-library" : "disabled";
            boolean notify = state != State.PAUSED || !reason.equals(lastPauseReason);
            lastPauseReason = reason;
            if (current != null || playback != null || state != State.PAUSED) {
                resetCycle();
                playback = null;
                setState(State.PAUSED);
            }
            if (notify) host.onPaused(reason);
            return;
        }
        if (libraryChanged && current != null && !containsCurrent(poems)) {
            resetCycle();
        }
        if (playback == null || libraryChanged || orderChanged) {
            playback = new PoemLibrary.Playback(poems, next.orderMode, next.configRevision);
            if (current != null) playback.anchor(current.id);
        }
        if (clockChanged && state == State.CLOCK) {
            scheduleClock();
        }
    }

    private boolean containsCurrent(List<PoemItem> list) {
        for (PoemItem poem : list) {
            if (poem.id.equals(current.id) && poem.enabled && poem.text.equals(current.text)) {
                return true;
            }
        }
        return false;
    }

    private static boolean sameLibrary(List<PoemItem> left, List<PoemItem> right) {
        if (left == right) return true;
        if (left.size() != right.size()) return false;
        for (int i = 0; i < left.size(); i++) {
            PoemItem a = left.get(i);
            PoemItem b = right.get(i);
            if (!a.id.equals(b.id) || a.enabled != b.enabled || !a.text.equals(b.text)) return false;
        }
        return true;
    }

    public void tick(boolean shouldPause, String reason) {
        if (!config.enabled || library.isEmpty()) {
            pause(config.enabled ? "empty-library" : "disabled");
            return;
        }
        if (shouldPause) {
            pause(reason);
            return;
        }
        if (awaitingNextPoem) {
            suspended = State.IDLE;
            lastPauseReason = "";
            if (config.clockSeconds > 0) {
                awaitingNextPoem = false;
                beginClock(false);
            } else {
                current = null;
                startCrawl();
            }
            return;
        }
        if (state == State.PAUSED) {
            State phase = suspended;
            suspended = State.IDLE;
            lastPauseReason = "";
            if (phase == State.CLOCK) {
                beginClock(true);
                return;
            }
            setState(State.IDLE);
        }
        if (state == State.IDLE) {
            startCrawl();
        }
    }

    public void pause(String reason) {
        String nextReason = reason == null ? "" : reason;
        boolean reasonChanged = !nextReason.equals(lastPauseReason);
        lastPauseReason = nextReason;
        boolean changed = state != State.PAUSED;
        if (changed) {
            suspended = state;
            if (frameCallbackActive()) {
                host.suspendCrawl();
            } else if (state == State.CLOCK) {
                clockShownMs = shownClockMs();
                host.cancelClock();
            }
            host.restoreModules();
            setState(State.PAUSED);
        }
        if (changed || reasonChanged) host.onPaused(nextReason);
    }

    public void stop(String reason) {
        lastPauseReason = reason == null ? "" : reason;
        resetCycle();
        playback = null;
    }

    private void resetCycle() {
        if (current != null) host.stopCrawl();
        host.cancelClock();
        host.restoreModules();
        current = null;
        awaitingNextPoem = false;
        suspended = State.IDLE;
        clockShownMs = 0;
        setState(State.IDLE);
    }

    public void onCrawlFinished() {
        if (!frameCallbackActive()) return;
        host.stopCrawl();
        host.restoreModules();
        clockShownMs = 0;
        if (config.clockSeconds == 0) {
            // Recheck playback conditions off the frame callback without publishing a zero-length clock phase.
            awaitingNextPoem = true;
            host.requestPlaybackCheck();
        } else {
            beginClock(false);
        }
    }

    private void beginClock(boolean resumed) {
        clockSinceMs = uptimeMs.getAsLong();
        setState(State.CLOCK);
        long remainingMs = clockRemainingMs();
        host.scheduleClock(remainingMs);
        host.onClockPhase(resumed, remainingMs);
    }

    private long shownClockMs() {
        return clockShownMs + Math.max(0L, uptimeMs.getAsLong() - clockSinceMs);
    }

    private long clockRemainingMs() {
        return Math.max(0L, config.clockSeconds * 1_000L - shownClockMs());
    }

    private void scheduleClock() {
        host.scheduleClock(clockRemainingMs());
    }

    public void onClockElapsed() {
        if (state != State.CLOCK) return;
        if (clockRemainingMs() > 0L) return;
        host.cancelClock();
        current = null;
        setState(State.IDLE);
        startCrawl();
    }

    private void startCrawl() {
        if (playback == null) {
            playback = new PoemLibrary.Playback(library, config.orderMode, config.configRevision);
        }
        if (current == null) current = playback.next();
        if (current == null || !host.startCrawl(current, config.speedPx)) {
            pause("view-unavailable");
            awaitingNextPoem = false;
            return;
        }
        awaitingNextPoem = false;
        setState(State.CRAWL);
    }

    private void setState(State next) {
        if (state != next) {
            state = next;
            host.onStateChanged(next);
        }
    }
}
