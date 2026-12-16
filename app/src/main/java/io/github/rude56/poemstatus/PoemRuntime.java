package io.github.rude56.poemstatus;

import android.content.Context;
import android.content.res.Configuration;
import android.content.res.Resources;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Typeface;
import android.os.SystemClock;
import android.util.TypedValue;
import android.view.Choreographer;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.IntSupplier;

final class PoemRuntime {
    interface Listener {
        void onFrame(float left, float top, float right, float bottom);
        void onFinished();
        void onOverlayReady();
        void onOverlayDetached();
    }

    private static final int MAX_MEASURE_CACHE = 64;

    /** 浮动振幅按 dp 定义：裸像素在高密度屏上不可见、低密度屏上过大。 */
    static final float BOB_AMPLITUDE_DP = 2.5f;

    /** 实际振幅（px）：随宿主密度换算。 */
    private float bobAmplitudePx() {
        return BOB_AMPLITUDE_DP * statusContainer.getResources().getDisplayMetrics().density;
    }

    static final float MIN_DRAW_DELTA_PX = FramePacer.MIN_DRAW_DELTA_PX;

    static final float FORCE_ELEVATION_PX = 50f;

    private final java.util.Random bobRandom = new java.util.Random();

    private final Map<String, Float> measureCache =
            new LinkedHashMap<String, Float>(MAX_MEASURE_CACHE, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<String, Float> eldest) {
                    return size() > MAX_MEASURE_CACHE;
                }
            };

    private View statusContainer;
    private View occludeHost;
    private boolean forceWindowMode;
    private OverlayView overlay;

    /** The selective layer stays below native content even when all switches are off. */
    private boolean selectiveClipEnabled;

    View overlayView() {
        return overlay;
    }
    private ScrollPosition suspended;

    private final List<HoleRects.Hole> configHoles = new ArrayList<>(HoleRects.MAX_RENDER_HOLES);

    private final float[] visSegLeft =
            new float[HoleRects.MAX_RENDER_SEGMENTS];
    private final float[] visSegRight =
            new float[HoleRects.MAX_RENDER_SEGMENTS];

    private Listener listener;
    private final IntSupplier inkColor;

    PoemRuntime(IntSupplier inkColor) { this.inkColor = inkColor; }

    View boundHost() { return statusContainer; }

    private long frameCount;
    private long skippedFrames;
    private long totalFrameCostNs;
    void setOccludeHost(View v) {
        if (occludeHost == v && (v == null || selectiveClipEnabled || HolePuncher.rootAttached())) return;
        occludeHost = v;
        if (isRunning() && !selectiveClipEnabled) {
            bindOcclusionRoot();
            overlay.publishPosition(overlay.currentLeft);
        } else if (selectiveClipEnabled) {
            HolePuncher.bindRoot(null);
        }
    }

    void setForceWindowMode(boolean force) {
        if (forceWindowMode == force) return;
        forceWindowMode = force;
        if (selectiveClipEnabled) {
            // Lockscreen backgrounds may be drawn by a sibling Scene surface. Keep the
            // transparent poem above siblings; selected targets still clip themselves,
            // while unselected icons are avoided by tunnel holes in the poem.
            if (force) raiseAboveSiblings();
            else lowerBelowSiblings();
        }
    }

    boolean hostChanged(View host) {
        return statusContainer != host;
    }

    boolean setStatusContainer(View host) {
        if (!hostChanged(host)) return true;
        // Save the last displayed frame before detaching; an already paused crawl keeps its snapshot.
        suspend();
        if (overlay != null && !detachOverlayView(overlay)) return false;
        statusContainer = host;
        occludeHost = null;
        if (host == null) {
            overlay = null;
            HolePuncher.setOverlayView(null);
        } else if (overlay != null) overlay.layout.hostChanged();
        ViewTree.clearContentRootCache();
        return true;
    }

    void releaseIfDetached() {
        if (statusContainer != null && !statusContainer.isAttachedToWindow()) setStatusContainer(null);
    }

    long frameCount() {
        return frameCount;
    }
    long skippedFrames() {
        return skippedFrames;
    }

    long avgFrameCostUs() {
        return frameCount == 0 ? 0 : (totalFrameCostNs / frameCount) / 1000L;
    }
    void resetStats() {
        frameCount = 0;
        skippedFrames = 0;
        totalFrameCostNs = 0;
    }
    /** 过滤入参：仅保留有效且启用的洞，不超过管线上限。 */
    private static void collectValidHoles(List<HoleRects.Hole> src, List<HoleRects.Hole> dst, int limit) {
        if (src == null) return;
        for (HoleRects.Hole h : src) {
            if (h != null && h.valid() && h.enabled) {
                dst.add(h);
                if (dst.size() == limit) break;
            }
        }
    }

    void setHoleConfig(List<HoleRects.Hole> holes) {
        userTunnels.clear();
        collectValidHoles(holes, userTunnels, HoleRects.MAX_HOLES);
        rebuildHoles();
    }

    /** Returns whether this event changed the protected screen ranges. */
    boolean setIconTunnels(List<HoleRects.Hole> iconHoles) {
        // Compare like with like: scanner order can differ from the sorted, merged ranges.
        if (sameHoles(iconTunnelCache, iconHoles)) return false;
        List<HoleRects.Hole> next = new ArrayList<>();
        HoleRects.collectDynamicTunnels(iconHoles, next);
        // Hole is immutable, but the caller can reuse its list on the next tick.
        iconTunnelCache = iconHoles == null || iconHoles.isEmpty() ? List.of() : new ArrayList<>(iconHoles);
        if (sameHoles(iconTunnels, next)) return false;
        iconTunnels = next;
        rebuildHoles();
        return true;
    }

    /** Hole 不重写 equals；逐字段比对（坐标、模式、槽位、开关）。 */
    private static boolean sameHoles(List<HoleRects.Hole> current, List<HoleRects.Hole> next) {
        int n = next == null ? 0 : next.size();
        if (current.size() != n) return false;
        for (int i = 0; i < n; i++) {
            HoleRects.Hole a = current.get(i);
            HoleRects.Hole b = next.get(i);
            if (a == b) continue;
            if (a == null || b == null) return false;
            if (a.left != b.left || a.right != b.right || a.mode != b.mode
                    || a.slot != b.slot || a.enabled != b.enabled) return false;
        }
        return true;
    }

    private final ArrayList<HoleRects.Hole> userTunnels = new ArrayList<>(HoleRects.MAX_HOLES);
    private List<HoleRects.Hole> iconTunnelCache = List.of();
    private List<HoleRects.Hole> iconTunnels = List.of();

    /** 用户洞 + 图标洞合并成最终管线输入；都为空时等效清空并刷新一次。 */
    private void rebuildHoles() {
        combineHoles(userTunnels, iconTunnels, configHoles);
        if (isRunning()) {
            overlay.layout.updateHoles(configHoles);
            overlay.publishPosition(overlay.currentLeft);
            overlay.invalidate();
        }
    }

    // User entries keep priority. Only the layout can tell which candidates actually intersect this host.
    static void combineHoles(List<HoleRects.Hole> users, List<HoleRects.Hole> icons, List<HoleRects.Hole> out) {
        out.clear();
        out.addAll(users);
        for (HoleRects.Hole icon : icons) {
            boolean covered = false;
            for (HoleRects.Hole user : users) {
                if (covers(user, icon)) {
                    covered = true;
                    break;
                }
            }
            if (!covered) out.add(icon);
        }
    }

    /** a 的范围是否完全覆盖 b（用户洞同区域时不再放图标洞）。 */
    private static boolean covers(HoleRects.Hole a, HoleRects.Hole b) {
        return a != null && b != null && a.valid() && b.valid()
                && a.left <= b.left && a.right >= b.right;
    }

    boolean isRunning() {
        return overlay != null && overlay.running;
    }

    void sampleLayerSize(LayerSizeTrace trace) {
        OverlayView o = overlay;
        if (o != null && o.running) trace.sample(o, o.paint.getTextSize());
    }

    int diagnosticProgressPercent() {
        if (suspended != null) {
            return Math.round(100 * ScrollPosition.fraction(
                    suspended.width(), suspended.finishLeft(), suspended.left()));
        }
        OverlayView o = overlay;
        return o != null && o.running
                ? Math.round(100 * ScrollPosition.fraction(o.layout.width, o.layout.finishLeft, o.currentLeft)) : -1;
    }

    String diagnosticGeometry() {
        OverlayView o = overlay;
        if (!isRunning()) return "OVERLAY running=false progress=" + diagnosticProgressPercent();
        CrawlLayout l = o.layout;
        return "OVERLAY running=true mode=" + (o.windowMode ? "window" : "child")
                + " host=" + statusContainer.getClass().getSimpleName() + " size=" + l.width + "x" + l.height
                + " origin=" + l.screenOriginX + "," + l.screenOriginY + " textPx=" + o.paint.getTextSize()
                + " trackLeft=" + o.currentLeft + " trackRight=" + o.currentRight + " finishLeft=" + l.finishLeft
                + " speedPx=" + o.speed + " visibleHoles=" + l.visibleHoles.size()
                + " progress=" + diagnosticProgressPercent();
    }

    String diagnosticClip() {
        return selectiveClipEnabled ? "backend=selective " + SelectiveClip.describe()
                : "backend=root " + HolePuncher.describe();
    }

    boolean hasSuspendedCrawl() {
        return suspended != null;
    }

    void updateMotion(int speedPx, boolean bob) {
        OverlayView o = overlay;
        if (o == null || !o.running || (o.speed == speedPx && o.bobEnabled == bob)) return;
        o.speed = speedPx;
        o.frameIntervalNs = FramePacer.intervalNsForSpeed(speedPx);
        if (bob && !o.bobEnabled) {
            o.bobOffsetPx = (-1f + 2f * bobRandom.nextFloat()) * bobAmplitudePx();
        }
        o.bobEnabled = bob;
        o.baseLeft = o.currentLeft;
        o.startNs = 0L;
        o.publishPosition(o.currentLeft);
        o.invalidate();
    }

    void requestGeometryLayout() {
        if (!isRunning()) return; // begin() reads the current host before the first resumed frame.
        overlay.syncWindowBounds();
        overlay.requestLayout();
    }

    private int statusWidth() {
        View v = statusContainer;
        if (v == null) {
            return 0;
        }
        return v.getWidth() > 0 ? v.getWidth()
                : v.getResources().getDisplayMetrics().widthPixels;
    }
    private int statusHeight() {
        View v = statusContainer;
        if (v == null) {
            return lastGoodBarHeight > 0 ? lastGoodBarHeight : 0;
        }
        int h = v.getHeight();
        int sb = statusBarHeight(v);
        int result;
        if (sb > 0 && (h <= 0 || h > sb)) {
            result = sb;
        } else if (h > 0) {
            result = h;
        } else {
            result = 0;
        }
        if (result > 0) {
            lastGoodBarHeight = result;
            return result;
        }
        // 取不到时按 AOSP 默认 24dp 估算，随密度自适应，不写死像素值。
        return lastGoodBarHeight > 0
                ? lastGoodBarHeight
                : Math.round(24 * v.getResources().getDisplayMetrics().density);
    }

    /** 最近一次量到的合理状态栏高度，避免容器重建瞬间量到 0 导致文字跳变。 */
    private int lastGoodBarHeight;

    private static int statusBarHeight(View v) {
        try {
            int id = v.getResources().getIdentifier("status_bar_height", "dimen", "android");
            if (id != 0) {
                int px = v.getResources().getDimensionPixelSize(id);
                if (px > 0) {
                    return px;
                }
            }
        } catch (Throwable ignored) {

        }
        return 0;
    }

    boolean start(String text, int speedPx, boolean bob, Listener l) {
        if (statusContainer == null || text == null || text.isEmpty()) return false;
        listener = l;
        if (!ensureOverlayAttached()) return false;
        // 若上一首仍在跑，postFrame 会因 running 直接返回而沿用旧 startNs，
        // 新诗首帧进度错乱甚至立即判完成；先停帧保证从头计时。
        overlay.stopFrame();
        overlay.begin(text, speedPx, bob, suspended);
        // A retained child can reattach without addView or a mode change; restore its Z before publishing.
        if (selectiveClipEnabled) {
            HolePuncher.bindRoot(null);
            lowerBelowSiblings();
        } else {
            raiseAboveSiblings();
            bindOcclusionRoot();
        }
        overlay.publishPosition(overlay.baseLeft);
        overlay.invalidate();
        overlay.postFrame();
        suspended = null;
        return true;
    }

    private void bindOcclusionRoot() {
        View src = occludeHost;
        View candidate = null;
        if (src != null && src.isAttachedToWindow()) {
            // A separate keyguard content root includes the carrier; do not narrow it to the status icons.
            candidate = (src != statusContainer || ViewTree.isFullBar(src))
                    && !HolePuncher.isAncestorOfOverlay(src, overlay)
                    ? src : ViewTree.findOccludeRoot(src);
            if (candidate == null) candidate = src;
            if (HolePuncher.isAncestorOfOverlay(candidate, overlay)) {
                Log.w("POEM occlude root rejected (诗句层祖先)="
                        + candidate.getClass().getSimpleName());
                candidate = null;
            }
        }
        HolePuncher.bindRoot(candidate);
    }

    void updateOcclusion(float l, float t, float r, float b) {
        OverlayView o = overlay;
        if (o == null) return;
        if (!o.windowMode && o.getParent() instanceof ViewGroup parent) keepOnTop(parent);
        int visible = HoleRects.visibleSegments(o.layout.visibleHoles, o.segScreen, o.segWidth,
                o.segCount, l, r, o.layout.screenOriginX, o.layout.width, visSegLeft, visSegRight);
        // The selected horizontal segments cover the whole bar, independently of glyph bobbing.
        int originY = o.layout.screenOriginY;
        float fullBottom = originY + o.layout.height;
        if (selectiveClipEnabled) {
            SelectiveClip.updateSegments(visSegLeft, visSegRight, visible,
                    originY, fullBottom);
        } else {
            HolePuncher.updatePoemSegments(visSegLeft, visSegRight, visible,
                    originY, fullBottom);
        }
    }

    void suspend() {
        if (overlay != null && !overlay.text.isEmpty()) suspended = overlay.position();
        hide();
    }

    void stop() {
        suspended = null;
        hide();
    }

    private void hide() {
        if (overlay != null) {
            overlay.stopFrame();
            overlay.clearText();
        }
        restoreModules();
    }

    void restoreModules() {
        HolePuncher.bindRoot(null);
        SelectiveClip.clear();
        if (selectiveClipEnabled) {
            selectiveClipEnabled = false;
            raiseAboveSiblings();
        }
        setIconTunnels(List.of()); // Keep user holes, discard geometry from the previous set of icons.
    }

    void setSelectiveClipEnabled(boolean enabled) {
        if (selectiveClipEnabled == enabled) return;
        selectiveClipEnabled = enabled;
        if (!enabled) {
            SelectiveClip.clear();
            raiseAboveSiblings();
            if (isRunning()) bindOcclusionRoot();
        } else {
            HolePuncher.bindRoot(null);
            if (forceWindowMode) raiseAboveSiblings();
            else lowerBelowSiblings();
        }
        if (overlay != null && overlay.running) {
            overlay.publishPosition(overlay.currentLeft);
            overlay.invalidate();
        }
    }

    boolean isSelectiveClipEnabled() {
        return selectiveClipEnabled;
    }

    private void raiseAboveSiblings() {
        OverlayView o = overlay;
        if (o == null || !o.attached || o.windowMode) {
            return;
        }
        ViewGroup g = o.getParent() instanceof ViewGroup ? (ViewGroup) o.getParent() : null;
        if (g == null) {
            return;
        }
        if (g.getChildCount() > 0 && g.getChildAt(g.getChildCount() - 1) != o) {
            o.bringToFront();
            g.invalidate();
        }
        if (forceWindowMode) {
            float top = FORCE_ELEVATION_PX;
            for (int i = 0; i < g.getChildCount(); i++) {
                View sibling = g.getChildAt(i);
                if (sibling != o) top = Math.max(top, sibling.getZ() + 1f);
            }
            o.setElevation(0f);
            o.setTranslationZ(top);
        } else if (o.getElevation() < FORCE_ELEVATION_PX) {
            o.setElevation(FORCE_ELEVATION_PX);
            o.setTranslationZ(FORCE_ELEVATION_PX);
        }
    }

    private void lowerBelowSiblings() {
        if (LockscreenLayer.aboveContent(forceWindowMode, true)) {
            raiseAboveSiblings();
            return;
        }
        OverlayView o = overlay;
        if (o == null || !o.attached || o.windowMode) {
            return;
        }
        ViewGroup g = o.getParent() instanceof ViewGroup ? (ViewGroup) o.getParent() : null;
        if (g == null) {
            return;
        }
        float bottom = 0f;
        for (int i = 0; i < g.getChildCount(); i++) {
            View sibling = g.getChildAt(i);
            if (sibling != o) bottom = Math.min(bottom, sibling.getZ());
        }
        // Reordering by detach/attach would stop the active crawl.
        o.setElevation(0f);
        o.setTranslationZ(bottom - 1f);
    }

    private void keepOnTop(ViewGroup g) {
        OverlayView o = overlay;
        if (o == null || !o.attached || o.windowMode || g == null
                || !LockscreenLayer.aboveContent(forceWindowMode, selectiveClipEnabled)) {
            return;
        }
        if (o.getParent() != g) {
            return;
        }
        if (forceWindowMode) {
            raiseAboveSiblings();
            return;
        }
        final int n = g.getChildCount();
        if (n > 0 && g.getChildAt(n - 1) == o) {
            return;
        }
        o.bringToFront();
    }

    private boolean ensureOverlayAttached() {
        if (overlay == null) {
            overlay = new OverlayView(statusContainer.getContext());
        }
        // 挖洞根不能是诗句层祖先：重新挂载会改变祖先链，必须让 HolePuncher 一直持有当前实例。
        HolePuncher.setOverlayView(overlay);
        overlay.listener = listener;
        if (!overlay.windowMode && overlay.getParent() != null
                && overlay.getParent() != statusContainer) return false;
        boolean reattached = false;
        if (overlay.getParent() == null && !overlay.windowMode) {
            if (!attachOverlayView(overlay)) {
                return false;
            }
            reattached = true;
        }
        if (reattached && !selectiveClipEnabled && occludeHost != null) {
            // 换容器等于换祖先链：沿用旧的选择可能刚好把诗句层套进去，重选一次更稳。
            bindOcclusionRoot();
        }
        if (!overlay.attached || !overlay.geometryReady) return false;
        return !overlay.syncWindowBounds();
    }

    private boolean attachOverlayView(OverlayView v) {
        View parent = statusContainer;
        if (parent instanceof ViewGroup) {
            try {
                ((ViewGroup) parent).addView(v, selectiveClipEnabled ? 0 : -1, new ViewGroup.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
                if (selectiveClipEnabled) {
                    lowerBelowSiblings();
                } else {
                    raiseAboveSiblings();
                }
                Log.diag("POEM overlay attached as child of "
                        + parent.getClass().getSimpleName());
                return true;
            } catch (Throwable t) {
                Log.w("POEM overlay addView failed: " + t.getClass().getSimpleName());
            }
        }
        try {
            Context ctx = statusContainer.getContext();
            WindowManager wm = (WindowManager) ctx.getSystemService(Context.WINDOW_SERVICE);
            if (wm == null) {
                return false;
            }
            int[] loc = new int[2];
            statusContainer.getLocationOnScreen(loc);
            int w = statusWidth();
            int h = statusHeight();
            WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                    w, h, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                            | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                            | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                            | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                    PixelFormat.TRANSLUCENT);
            if (forceWindowMode) {
                lp.flags |= WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED;
            }
            lp.gravity = Gravity.TOP | Gravity.START;
            lp.x = loc[0];
            lp.y = loc[1];
            lp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS;
            wm.addView(v, lp);
            v.windowMode = true;
            v.ownWindowManager = wm;
            Log.diag("POEM wm attached w=" + w + " h=" + h + " x=" + loc[0] + " y=" + loc[1]);
            return true;
        } catch (Throwable t) {
            Log.w("POEM wm overlay failed: " + t.getClass().getSimpleName());
            return false;
        }
    }
    private boolean detachOverlayView(OverlayView v) {
        // The engine has already suspended. Do not report our own detach as a system detach.
        boolean wasReady = v.geometryReady;
        v.attached = false;
        v.geometryReady = false;
        try {
            if (v.windowMode && v.ownWindowManager != null) {
                v.ownWindowManager.removeViewImmediate(v);
            } else if (v.getParent() instanceof ViewGroup parent) {
                parent.removeView(v);
            }
        } catch (RuntimeException e) {
            v.attached = v.isAttachedToWindow();
            v.geometryReady = wasReady && v.attached;
            Log.w("POEM overlay detach failed: " + e.getClass().getSimpleName());
            return false;
        }
        v.windowMode = false;
        v.ownWindowManager = null;
        return true;
    }

    private float measure(Paint paint, String text) {
        String key = text + '|' + paint.getTextSize() + '|'
                + statusContainer.getResources().getDisplayMetrics().density;
        Float cached = measureCache.get(key);
        if (cached != null) {
            return cached;
        }
        float w = paint.measureText(text);
        measureCache.put(key, w);
        return w;
    }
    final class OverlayView extends View implements Choreographer.FrameCallback, CrawlLayout.Font {

        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint.FontMetrics fm = new Paint.FontMetrics();
        private final int[] locTmp = new int[2];
        private final CrawlLayout layout = new CrawlLayout(this);

        Listener listener;
        boolean attached;
        boolean geometryReady;
        boolean windowMode;

        WindowManager ownWindowManager;
        boolean running;

        private String text = "";
        private int speed = PoemConfig.SPEED_DEFAULT;
        private boolean bobEnabled;
        private long startNs;
        private float baseLeft;
        private long nextTargetNs;
        private long frameIntervalNs;
        private float lastLeft;
        private float lastRight;
        private float currentLeft;
        private float baseline;

        private float bobOffsetPx;
        private float currentTop;
        private float currentRight;
        private float currentBottom;

        // The fallback window has explicit pixel bounds rather than MATCH_PARENT.
        private boolean syncWindowBounds() {
            if (!windowMode || ownWindowManager == null
                    || !(getLayoutParams() instanceof WindowManager.LayoutParams lp)) return false;
            int w = statusWidth(), h = statusHeight();
            statusContainer.getLocationOnScreen(locTmp);
            if (lp.width == w && lp.height == h && lp.x == locTmp[0] && lp.y == locTmp[1]) return false;
            WindowManager.LayoutParams updated = new WindowManager.LayoutParams();
            updated.copyFrom(lp);
            updated.width = w;
            updated.height = h;
            updated.x = locTmp[0];
            updated.y = locTmp[1];
            try {
                ownWindowManager.updateViewLayout(this, updated);
            } catch (RuntimeException e) {
                // View 未附着或 WM 已失效时这里会抛 IllegalArgumentException；
                // 不能让它冲出 start()/requestGeometryLayout()，交回调用方按失败重试。
                Log.w("POEM wm updateViewLayout failed: " + e.getClass().getSimpleName());
                geometryReady = false;
                requestLayout();
                return true;
            }
            geometryReady = false;
            requestLayout();
            return true;
        }

        OverlayView(Context c) {
            super(c);
            paint.setTypeface(Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL));
            paint.setColor(Color.WHITE);
            paint.setDither(false);
            paint.setFilterBitmap(false);

            setWillNotDraw(false);
            setLayerType(LAYER_TYPE_NONE, null);
            setClickable(false);
            setFocusable(false);
        }

        final float[] segScreen = new float[HoleRects.MAX_HOLES + 1];
        final float[] segWidth = new float[HoleRects.MAX_HOLES + 1];
        private final float[] segText = new float[HoleRects.MAX_HOLES + 1];
        int segCount;

        void begin(String value, int speedPx, boolean bob, ScrollPosition position) {
            text = value;
            speed = Math.max(PoemConfig.SPEED_MIN, speedPx);
            frameIntervalNs = FramePacer.intervalNsForSpeed(speed);
            bobEnabled = bob;
            bobOffsetPx = !bob ? 0f : position != null ? position.bobOffsetPx()
                    : ((-1f + 2f * bobRandom.nextFloat()) * bobAmplitudePx());
            updateGeometry();
            baseLeft = layout.leftFor(position);
            currentLeft = baseLeft;
            currentRight = layout.right(baseLeft);
        }

        @Override public float resolvePx(float sp) {
            return TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, sp,
                    statusContainer.getResources().getDisplayMetrics());
        }

        @Override public CrawlLayout.Line measureLine(String value, float px) {
            paint.setTextSize(px);
            paint.getFontMetrics(fm);
            return new CrawlLayout.Line(PoemRuntime.this.measure(paint, value), fm.ascent, fm.descent);
        }

        private boolean updateGeometry() {
            Resources host = statusContainer.getResources();
            getLocationOnScreen(locTmp);
            return layout.update(text, host.getDisplayMetrics().density, host.getConfiguration().fontScale,
                    getWidth(), statusHeight(), locTmp[0], locTmp[1], configHoles);
        }

        ScrollPosition position() {
            return layout.position(currentLeft, bobOffsetPx);
        }

        void rebase(ScrollPosition position) {
            baseLeft = layout.leftFor(position);
            startNs = 0L;
            publishPosition(baseLeft);
        }

        void clearText() {
            if (text == null || text.isEmpty()) {
                return;
            }
            text = "";
            segCount = 0;
            if (attached) {
                invalidate();
            }
        }

        void postFrame() {
            if (running) {
                return;
            }
            running = true;
            startNs = 0L;
            frameIntervalNs = FramePacer.intervalNsForSpeed(speed);
            Choreographer.getInstance().postFrameCallback(this);
        }
        void stopFrame() {
            running = false;
            Choreographer.getInstance().removeFrameCallback(this);
        }
        @Override
        public void doFrame(long frameTimeNanos) {
            if (!running || !attached) {
                return;
            }
            if (startNs == 0L) {
                startNs = frameTimeNanos;
                nextTargetNs = frameTimeNanos;
            }
            long t0 = SystemClock.elapsedRealtimeNanos();
            updateFrame(frameTimeNanos);
            totalFrameCostNs += SystemClock.elapsedRealtimeNanos() - t0;
            if (running) {
                scheduleNext(frameTimeNanos);
            }
        }

        private void scheduleNext(long frameTimeNanos) {
            nextTargetNs += frameIntervalNs;
            if (nextTargetNs <= frameTimeNanos) {

                nextTargetNs = frameTimeNanos + frameIntervalNs;
                skippedFrames++;
            }
            long delayMs = FramePacer.callbackDelayMs(nextTargetNs, System.nanoTime());
            Choreographer.getInstance().postFrameCallbackDelayed(this, delayMs);
        }

        private void updateFrame(long frameTimeNanos) {
            long elapsed = Math.max(0L, frameTimeNanos - startNs);
            float traveled = speed * (elapsed / 1_000_000_000f);
            float left = baseLeft - traveled;
            boolean finished = left < layout.finishLeft;
            if (!finished && Math.abs(left - currentLeft) < MIN_DRAW_DELTA_PX) {
                skippedFrames++;
                return;
            }
            frameCount++;
            publishPosition(left);
            int dl = (int) Math.floor(Math.min(lastLeft, currentLeft)) - 2;
            int dr = (int) Math.ceil(Math.max(lastRight, currentRight)) + 2;
            if (dl < 0) dl = 0;
            if (dr > layout.width) dr = layout.width;
            if (dr > dl) invalidate(dl, 0, dr, layout.height);
            if (finished) {
                stopFrame();
                if (listener != null) listener.onFinished();
            }
        }

        private void publishPosition(float left) {
            lastLeft = currentLeft;
            lastRight = currentRight;
            currentLeft = left;
            baseline = layout.baseline(bobEnabled ? bobOffsetPx : 0f);
            currentTop = layout.top(baseline);
            currentRight = layout.right(left);
            currentBottom = layout.bottom(baseline);
            segCount = layout.hasWormholes
                    ? HoleRects.wormholeSegments(layout.visibleHoles, currentLeft, currentRight,
                            layout.screenOriginX, segScreen, segText, segWidth, segScreen.length)
                    : 0;
            if (listener != null) listener.onFrame(left, currentTop, currentRight, currentBottom);
        }

        private void drawTextWithHoles(Canvas canvas) {
            List<HoleRects.Hole> holeList = layout.visibleHoles;
            if (holeList.isEmpty()) {
                canvas.drawText(text, currentLeft, baseline, paint);
                return;
            }

            final int saveCount = canvas.save();
            try {
                for (int i = 0; i < holeList.size(); i++) {
                    HoleRects.Hole h = holeList.get(i);
                    if (!h.isWormhole()) {
                        canvas.clipOutRect(h.left - layout.screenOriginX, 0f,
                                h.right - layout.screenOriginX, layout.height);
                    }
                }

                if (segCount > 0) {
                    for (int i = 0; i < segCount; i++) {
                        float w = segWidth[i];
                        if (w <= 0f) continue;
                        int segmentSaveCount = canvas.save();
                        try {
                            canvas.clipRect(segScreen[i], 0f, segScreen[i] + w, layout.height);
                            canvas.translate(segScreen[i] - segText[i], 0f);
                            canvas.drawText(text, currentLeft, baseline, paint);
                        } finally {
                            canvas.restoreToCount(segmentSaveCount);
                        }
                    }
                } else {
                    canvas.drawText(text, currentLeft, baseline, paint);
                }
            } finally {
                canvas.restoreToCount(saveCount);
            }
        }

        @Override
        protected void onDraw(Canvas canvas) {
            if (text == null || text.isEmpty()) {
                return;
            }
            // The crawl already redraws. Consume the newest published color, without a separate invalidation.
            int color = inkColor.getAsInt();
            if (paint.getColor() != color) paint.setColor(color);
            drawTextWithHoles(canvas);
        }

        @Override
        protected void onAttachedToWindow() {
            super.onAttachedToWindow();
            attached = true;
        }

        @Override
        protected void onConfigurationChanged(Configuration config) {
            super.onConfigurationChanged(config);
            if (running) requestLayout(); // Window-specific density/font changes need not resize the view.
        }

        @Override
        protected void onLayout(boolean changed, int left, int top, int right, int bottom) {
            super.onLayout(changed, left, top, right, bottom);
            boolean wasReady = geometryReady;
            geometryReady = getWidth() > 0 && getHeight() > 0;
            if (running && geometryReady) {
                ScrollPosition old = position();
                boolean reflow = updateGeometry();
                if (changed || reflow) HolePuncher.refreshBounds();
                if (reflow) {
                    rebase(old); // Also publishes the new clipping band before drawing.
                    invalidate();
                }
            }
            if (!wasReady && geometryReady && listener != null) listener.onOverlayReady();
        }

        @Override
        protected void onDetachedFromWindow() {
            boolean unexpected = attached;
            attached = false;
            geometryReady = false;
            stopFrame();
            super.onDetachedFromWindow();
            if (unexpected) {
                windowMode = false;
                ownWindowManager = null;
                if (listener != null) listener.onOverlayDetached();
            }
        }
    }
}
