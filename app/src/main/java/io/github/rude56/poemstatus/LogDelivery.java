package io.github.rude56.poemstatus;

import java.util.function.BooleanSupplier;

/** Deliver the tail of a short recording even if playback pauses before the next heartbeat. */
final class LogDelivery implements Runnable {
    interface Timer {
        void post(Runnable job, long ms);
        void cancel(Runnable job);
    }
    private final Timer timer;
    private final BooleanSupplier send;
    private boolean active, queued, first, retry;

    LogDelivery(Timer timer, BooleanSupplier send) { this.timer = timer; this.send = send; }

    synchronized void reset(boolean active) {
        if (queued) timer.cancel(this);
        this.active = active;
        queued = false;
        first = true;
    }

    synchronized void changed() {
        if (!active) return;
        retry = true;
        if (!queued) schedule();
    }

    private void schedule() {
        queued = true;
        timer.post(this, first ? 0 : 2_000);
        first = false;
    }

    @Override public synchronized void run() {
        if (!queued || !active) return;
        queued = false;
        if (!send.getAsBoolean()) failed();
    }

    synchronized void failed() {
        if (!active || queued || !retry) return;
        retry = false;
        schedule();
    }
}
