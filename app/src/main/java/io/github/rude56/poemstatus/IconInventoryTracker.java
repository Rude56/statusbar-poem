package io.github.rude56.poemstatus;

import android.os.SystemClock;
import android.view.View;

import java.lang.ref.WeakReference;
import java.util.function.Consumer;
import java.util.function.LongConsumer;
import java.util.function.Predicate;

/** Main-thread owner for throttled icon-tree scanning and the observed live inventory report. */
final class IconInventoryTracker {
    private static final long SCAN_INTERVAL_MS = 1_500L;
    private static final long LAYOUT_DEBOUNCE_MS = 300L;

    private final StatusIconScanner scanner = new StatusIconScanner();
    private final Predicate<View> installDrawHook;
    private final Consumer<IconInventoryReport> reportChanged;
    private final Runnable stateChanged;
    private final Runnable clearVisualState;
    private final LongConsumer scheduleTick;
    private WeakReference<View> watchedRoot = new WeakReference<>(null);
    private StatusIconScanner.Scan scan;
    private IconInventoryReport report;
    private long nextScanAt;

    private final View.OnLayoutChangeListener layoutListener =
            (view, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom) -> onLayoutChanged();

    private void onLayoutChanged() {
        // Layout storms may bring a scan forward, but must never postpone a pending one.
        long earliest = SystemClock.uptimeMillis() + LAYOUT_DEBOUNCE_MS;
        if (nextScanAt > earliest) nextScanAt = earliest;
        stateChanged.run();
    }

    IconInventoryTracker(Predicate<View> installDrawHook,
                         Consumer<IconInventoryReport> reportChanged,
                         Runnable stateChanged, Runnable clearVisualState, LongConsumer scheduleTick) {
        this.installDrawHook = installDrawHook;
        this.reportChanged = reportChanged;
        this.stateChanged = stateChanged;
        this.clearVisualState = clearVisualState;
        this.scheduleTick = scheduleTick;
    }

    void setComposeBattery(ComposeBatteryClip adapter) { scanner.setComposeBattery(adapter); }
    void markBattery(View view) { scanner.markBattery(view); requestScan(); }
    void requestScan() { nextScanAt = 0; }
    StatusIconScanner.Scan scan() { return scan; }
    IconInventoryReport report() { return report; }
    View watchedRoot() { return watchedRoot.get(); }

    void refresh(View root) {
        if (root == null || !root.isAttachedToWindow() || !root.isShown()
                || root.getWidth() <= 0 || root.getHeight() <= 0) {
            clear();
            scheduleTick.accept(500L);
            return;
        }
        if (watchedRoot.get() != root) clear();
        long now = SystemClock.uptimeMillis();
        if (now < nextScanAt) {
            scheduleTick.accept(nextScanAt - now);
            return;
        }
        nextScanAt = now + SCAN_INTERVAL_MS;
        watch(root);
        try {
            scan = scanner.scan(root, installDrawHook);
            IconInventoryReport observed = new IconInventoryReport(scan.inventory(), !scan.truncated(),
                    scan.visitedViews(), scan.truncationReason());
            if (!observed.equals(report)) {
                report = observed;
                reportChanged.accept(observed);
                if (!observed.complete()) {
                    Log.w("POEM icon scan incomplete visited=" + observed.visitedViews()
                            + " reason=" + observed.truncationReason() + " keys=" + observed.keys().size());
                } else if (Log.debug()) {
                    Log.diag("POEM icon scan visited=" + observed.visitedViews() + " " + observed.keys());
                }
            }
        } catch (Throwable failure) {
            clear();
            watch(root);
            nextScanAt = now + SCAN_INTERVAL_MS;
            scheduleTick.accept(SCAN_INTERVAL_MS);
            if (Log.debug()) Log.diag("POEM icon scan failed: " + failure.getClass().getSimpleName());
        }
    }

    void clear() {
        unwatch();
        scan = null;
        nextScanAt = 0;
        clearVisualState.run();
        if (report != null) {
            report = null;
            reportChanged.accept(null);
        }
    }

    private void watch(View root) {
        if (watchedRoot.get() == root) return;
        unwatch();
        watchedRoot = new WeakReference<>(root);
        root.addOnLayoutChangeListener(layoutListener);
    }

    private void unwatch() {
        View previous = watchedRoot.get();
        if (previous != null) previous.removeOnLayoutChangeListener(layoutListener);
        watchedRoot.clear();
    }
}
