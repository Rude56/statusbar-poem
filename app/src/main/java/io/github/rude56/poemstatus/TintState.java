package io.github.rude56.poemstatus;

/** SystemUI pushes scalar values; only the draw thread consumes them. No Views or queued work. */
final class TintState {
    static final int APPEARANCE_LIGHT_STATUS_BARS = 8;
    private static final long HAS_APPEARANCE = 1L << 32;
    private static final long LIGHT_BARS = 1L << 33;
    private static final long ARGB = 0xffffffffL;
    // One atomic snapshot even if a vendor dispatches tint and appearance from different threads.
    private volatile long signals;

    synchronized void set(int color) {
        if (ColorResolver.isUsableTextColor(color) && (int) signals != color) {
            signals = (signals & ~ARGB) | Integer.toUnsignedLong(color);
        }
    }

    synchronized void setAppearance(int appearance) {
        boolean light = (appearance & APPEARANCE_LIGHT_STATUS_BARS) != 0;
        long next = (signals & ARGB) | HAS_APPEARANCE | (light ? LIGHT_BARS : 0);
        if (next == signals) return;
        signals = next;
        if (Log.debug()) Log.diag("POEM appearance light=" + light + " raw=" + appearance);
    }

    boolean hasSignal() { return signals != 0; }

    // Cached desktop signals cannot supply the lockscreen's drawing color.
    boolean needsFallback() { return lockedMode || !hasSignal(); }

    // 锁屏时系统不推送 appearance 事件，任何 tint 推送也是桌面值。
    // 进入锁屏后跳过缓存，颜色完全由兜底采样（锁屏原生时钟）决定。
    private volatile boolean lockedMode;

    boolean isLockedMode() { return lockedMode; }

    synchronized void setLockedMode(boolean locked) {
        if (lockedMode == locked) return;
        lockedMode = locked;
        lastDraw = 0;
    }

    // Draw-thread only. Repeated notifications cost one snapshot read per actual poem draw.
    private long lastDraw;
    private int drawnColor, candidate;
    private ColorResolver.Source drawnSource;

    void beginDrawing() {
        lastDraw = 0;
        drawnColor = ColorResolver.ABSENT;
        drawnSource = null;
        candidate = 0;
    }

    int colorForDraw(int fallback) {
        if (lockedMode) return drawnColor = fallback;
        long now = signals;
        if (now == 0) return drawnColor = fallback;
        if (lastDraw == now && candidate == 0) return drawnColor;
        boolean sameMode = ((lastDraw ^ now) & ~ARGB) == 0;
        lastDraw = now;
        int nativeTint = (int) now;
        if ((now & HAS_APPEARANCE) != 0) {
            boolean light = (now & LIGHT_BARS) != 0;
            int target = light ? ColorResolver.DEFAULT_DARK_TEXT : ColorResolver.DEFAULT_LIGHT_TEXT;
            if (nativeTint == 0 || ColorResolver.isLightBackgroundFor(nativeTint) != light) {
                candidate = 0;
                drawnSource = ColorResolver.Source.APPEARANCE;
                return drawnColor = target;
            }
            // We already showed the new mode. Don't bounce back through grays from the old
            // animation. Accept a custom endpoint once it survives two draws, or black/white now.
            if (sameMode && drawnSource == ColorResolver.Source.APPEARANCE
                    && nativeTint != target && nativeTint != candidate) {
                candidate = nativeTint;
                return drawnColor;
            }
        }
        candidate = 0;
        drawnSource = ColorResolver.Source.TINT;
        return drawnColor = nativeTint;
    }

    ColorResolver.Source drawnSource() { return drawnSource; }
    int drawnColor() { return drawnColor; }
}