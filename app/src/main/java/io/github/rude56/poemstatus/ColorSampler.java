package io.github.rude56.poemstatus;

import android.view.View;
import android.widget.TextView;

final class ColorSampler {
    /** 只有系统没推送图标色或明暗外观时，才低频读取当前宿主。 */
    private static final long SAMPLE_INTERVAL_MS = 2000L;
    private static final long DIAG_LOG_MS = 300_000L;
    private final android.os.Handler handler = new android.os.Handler(android.os.Looper.getMainLooper());
    private final TintState system;
    private View containerRef;
    private java.lang.ref.WeakReference<View> clockRef;
    private java.lang.ref.WeakReference<TextView> textRef;
    private ColorResolver.Result fallback = new ColorResolver.Result(
            ColorResolver.DEFAULT_LIGHT_TEXT, ColorResolver.Source.DEFAULT, false);
    private ColorResolver.Source lastLoggedSource;
    private boolean lastLoggedLight;
    private long lastLogAt;

    ColorSampler(TintState system) { this.system = system; }

    int colorForDraw() { return system.colorForDraw(fallback.color); }

    void startTracking(View host) {
        stopTracking();
        system.beginDrawing();
        if (system.hasSignal() || host == null || !host.isAttachedToWindow()) return;
        containerRef = host;
        sampleFallback();
    }

    private void sampleFallback() {
        // 锁屏时兜底颜色是唯一的真实信号；桌面上 hasSignal() 为 true 时不需采样。
        if ((system.hasSignal() && !system.isLockedMode())
                || containerRef == null || !containerRef.isAttachedToWindow()) {
            stopTracking();
            return;
        }
        View host = containerRef;
        fallback = ColorResolver.resolveFallback(
                () -> system.isLockedMode() ? ColorResolver.ABSENT : readClockColor(host),
                () -> readLightStatusBars(host),
                () -> readAnyModuleTextColor(host));
        handler.postDelayed(fallbackSample, SAMPLE_INTERVAL_MS);
    }

    private final Runnable fallbackSample = this::sampleFallback;

    void stopTracking() {
        if (containerRef != null) handler.removeCallbacks(fallbackSample);
        containerRef = null;
        clockRef = null;
        textRef = null;
    }

    void resetDiagnostics() { lastLoggedSource = null; }

    // Called by the existing recording sampler, never by the draw or icon-animation callbacks.
    void logDrawnColor() {
        if (!Log.debug()) return;
        ColorResolver.Source source = system.drawnSource();
        int color = system.drawnColor();
        if (color == ColorResolver.ABSENT) return;
        if (source == null) source = fallback.source;
        boolean light = ColorResolver.isLightBackgroundFor(color);
        long now = android.os.SystemClock.elapsedRealtime();
        if (source == lastLoggedSource && light == lastLoggedLight && now - lastLogAt < DIAG_LOG_MS) return;
        lastLoggedSource = source;
        lastLoggedLight = light;
        lastLogAt = now;
        Log.diag(new ColorResolver.Result(color, source, light).diagnostic());
    }

    private static Boolean readLightStatusBars(View statusContainer) {
        try {
            if (statusContainer == null) {
                return null;
            }
            android.view.WindowInsetsController wic = statusContainer.getWindowInsetsController();
            if (wic == null) {
                return null;
            }
            int appearance = wic.getSystemBarsAppearance();
            if (appearance == 0) {
                return null;
            }
            return (appearance & TintState.APPEARANCE_LIGHT_STATUS_BARS) != 0;
        } catch (Throwable ignored) {
            return null;
        }
    }

    private int readClockColor(View host) {
        try {
            View clock = clockRef == null ? null : clockRef.get();
            // 缓存命中也得复检挂载状态，否则会一直读已销毁的 Clock。
            if (clock == null || !clock.isAttachedToWindow()) {
                clock = ViewTree.findClock(ViewTree.findContentRoot(host));
                clockRef = clock == null
                        ? null : new java.lang.ref.WeakReference<>(clock);
            }
            if (clock instanceof TextView) {
                return ((TextView) clock).getCurrentTextColor();
            }
        } catch (Throwable ignored) {

        }
        return ColorResolver.ABSENT;
    }

    private int readAnyModuleTextColor(View host) {
        try {
            TextView hit = textRef == null ? null : textRef.get();
            if (hit == null || !hit.isAttachedToWindow()) {
                hit = ViewTree.findFirstText(ViewTree.findContentRoot(host));
                if (hit != null) {
                    textRef = new java.lang.ref.WeakReference<>(hit);
                }
            }
            if (hit != null) {
                return hit.getCurrentTextColor();
            }
        } catch (Throwable ignored) {

        }
        return ColorResolver.ABSENT;
    }
}
