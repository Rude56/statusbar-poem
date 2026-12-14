package io.github.rude56.poemstatus;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.LongSupplier;
import java.util.function.Supplier;

/** A recording owns one sampler. Store changes in its timeline and the latest full scene for export. */
final class UiSampleRecorder implements Runnable {
    private static final long PERIOD_MS = 2_000, EDGE_GAP_MS = 500;
    private static final int MAX_ROWS = 48;
    private final LogDelivery.Timer timer;
    private final LongSupplier elapsed;
    private final Supplier<List<String>> capture;
    private final Consumer<String> record;
    private long due = Long.MAX_VALUE, sampledAt = -1;
    private boolean active;
    private Set<String> previous = Set.of();
    private String body = "";

    UiSampleRecorder(LogDelivery.Timer timer, LongSupplier elapsed, Supplier<List<String>> capture, Consumer<String> record) {
        this.timer = timer;
        this.elapsed = elapsed;
        this.capture = capture;
        this.record = record;
    }

    void setActive(boolean next) {
        if (active == next) return;
        active = next;
        if (active) schedule(elapsed.getAsLong());
        else if (due != Long.MAX_VALUE) {
            timer.cancel(this);
            due = Long.MAX_VALUE;
        }
    }

    void request() {
        if (active) schedule(Math.max(elapsed.getAsLong(), sampledAt + EDGE_GAP_MS));
    }

    private void schedule(long at) {
        if (at >= due) return;
        if (due != Long.MAX_VALUE) timer.cancel(this);
        due = at;
        timer.post(this, Math.max(0L, at - elapsed.getAsLong()));
    }

    @Override public void run() {
        due = Long.MAX_VALUE;
        if (!active) return;
        sampledAt = elapsed.getAsLong();
        List<String> rows;
        try { rows = capture.get(); }
        catch (RuntimeException | LinkageError e) { rows = List.of("sample unavailable=" + e.getClass().getSimpleName()); }
        Set<String> current = new LinkedHashSet<>();
        int keep = rows.size() <= MAX_ROWS ? rows.size() : MAX_ROWS - 1;
        for (int i = 0; i < keep; i++) current.add(Log.boundedLine(rows.get(i), 370));
        if (keep < rows.size()) current.add("sample omittedRows=" + (rows.size() - keep));
        if (!previous.equals(current)) {
            for (String old : previous) if (!current.contains(old)) record.accept("UI - " + old);
            for (String row : current) if (!previous.contains(row)) record.accept("UI + " + row);
            previous = current;
            body = String.join("\n", current);
        }
        if (active) schedule(elapsed.getAsLong() + PERIOD_MS);
    }

    String latest() {
        return sampledAt < 0 ? "UI snapshot: not yet sampled"
                : "UI snapshot sampledAt=" + Log.formatRelativeTime(sampledAt) + "\n" + body;
    }
}
