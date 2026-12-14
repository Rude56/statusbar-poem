package io.github.rude56.poemstatus;

import android.graphics.Canvas;
import android.view.View;

final class HolePuncher {
    // FramePacer already limits publication. Skipping an invalidation leaves a cached, older hole.
    private static final int HOLE_PAD_PX = 2;
    private static View root;
    private static int rootLeft, rootTop, rootRight, rootBottom;
    private static final int MAX_SEGMENTS = HoleRects.MAX_RENDER_SEGMENTS;
    private static final Band band = new Band();
    private static boolean tallRoot;
    private static boolean inDraw;
    private static boolean appliedClip;
    private HolePuncher() {
    }

    /** Both draw hooks retain the same screen-space pixel geometry, without allocating per frame. */
    static final class Band {
        final int[] left = new int[MAX_SEGMENTS], right = new int[MAX_SEGMENTS];
        int count, minX, maxX;
        float top, bottom;

        void set(float[] lefts, float[] rights, int n, float t, float b) {
            count = 0;
            if (lefts == null || rights == null || n <= 0 || b <= t) return;
            n = Math.min(n, Math.min(lefts.length, rights.length));
            top = t;
            bottom = b;
            minX = Integer.MAX_VALUE;
            maxX = Integer.MIN_VALUE;
            for (int i = 0; i < n && count < left.length; i++) {
                if (rights[i] <= lefts[i]) continue;
                left[count] = (int) Math.floor(lefts[i]);
                right[count] = (int) Math.ceil(rights[i]);
                minX = Math.min(minX, left[count]);
                maxX = Math.max(maxX, right[count]);
                count++;
            }
        }

        String describe() {
            if (count == 0) return "segs=0";
            StringBuilder spans = new StringBuilder();
            for (int i = 0; i < Math.min(8, count); i++) {
                if (i != 0) spans.append(',');
                spans.append(left[i]).append("..").append(right[i]);
            }
            if (count > 8) spans.append(",…");
            return "segs=" + count + " screenX=" + spans + " bandY=" + top + ".." + bottom;
        }
    }

    static String rootName() {
        View v = root;
        return v == null ? "null" : v.getClass().getSimpleName();
    }

    /**
     * 诗句层实例：任何时刻挖洞根都不能是它的祖先。
     *
     * <p>绑定那一刻做过同样的检查，但诗句层会被 SystemUI 摘掉再挂回新的容器，
     * 挂回之后原来的根可能刚好成了它的祖先；那时 clipOutRect 裁掉的不只是别的 View，
     * 还有诗句本身和它下面的背景，锁屏上留下的就是一条纯黑横带。
     */
    private static View overlayForGuard;

    static void setOverlayView(View v) {
        overlayForGuard = v;
    }

    /** 根已经变成诗句层祖先时立即解绑，宁可少挖一次洞也不能裁掉诗句和背景。 */
    private static void dropAncestorRoot() {
        View v = root;
        if (v == null) return;
        Log.w("POEM 挖洞根成了诗句层祖先，已解绑=" + v.getClass().getSimpleName());
        clear();
        root = null;
        appliedClip = false;
        refreshBounds();
    }

    static void bindRoot(View v) {
        if (v != null && isAncestorOfOverlay(v, overlayForGuard)) {
            Log.w("POEM 拒绝绑定诗句层祖先为挖洞根=" + v.getClass().getSimpleName());
            v = null;
        }
        if (root == v) return;
        clear();
        root = v;
        appliedClip = false;
        refreshBounds();
        RootHook hk = rootHook;
        if (hk != null && v != null) {
            try {
                hk.onRoot(v);
            } catch (Throwable ignored) {

            }
        }
    }

    interface RootHook {
        void onRoot(View v);
    }

    private static volatile RootHook rootHook;

    static void setRootHook(RootHook h) {
        rootHook = h;
    }

    private static final int[] rootLocation = new int[2];

    static void refreshBounds() {
        View v = root;
        if (v == null) {
            rootLeft = rootTop = rootRight = rootBottom = 0;
            tallRoot = false;
            return;
        }
        v.getLocationOnScreen(rootLocation);
        rootLeft = rootLocation[0];
        rootTop = rootLocation[1];
        rootRight = rootLeft + v.getWidth();
        rootBottom = rootTop + v.getHeight();
        // 「整屏根」= 比状态栏本身高得多。用 root 自己的状态栏高度做基准，
        // 而不是写死 400px（那个阈值只对高分辨率机型成立）。
        final int h = rootBottom - rootTop;
        int barH = ViewTree.statusBarHeightPx(v);
        if (barH <= 0) {
            barH = 24 * 3;
        }
        tallRoot = h > HOLE_PAD_PX * 8 && h > barH * 3;
        // A shrinking font or moving root must also erase the old clipping band.
        v.invalidate();
    }

    static void updatePoemSegments(float[] lefts, float[] rights, int count,
                                   float top, float bottom) {

        boolean had = band.count > 0;
        int prevL = band.minX, prevR = band.maxX;
        float prevTop = band.top, prevBottom = band.bottom;
        if (root == null || bottom <= rootTop || top >= rootBottom) count = 0;
        band.set(lefts, rights, count, top, bottom);
        if (band.count == 0) {
            appliedClip = false;
            if (had) invalidateBox(prevL, prevR, prevTop, prevBottom);
            return;
        }
        invalidateBox(had ? Math.min(prevL, band.minX) : band.minX,
                had ? Math.max(prevR, band.maxX) : band.maxX,
                had ? Math.min(prevTop, top) : top, had ? Math.max(prevBottom, bottom) : bottom);
    }

    private static void invalidateBox(int screenL, int screenR, float bandTop, float bandBottom) {
        View v = root;
        if (v == null) {
            return;
        }
        int l = Math.max(0, screenL - rootLeft - HOLE_PAD_PX);
        int r = Math.min(rootRight - rootLeft, screenR - rootLeft + HOLE_PAD_PX);
        int t;
        int b;
        if (tallRoot) {
            t = Math.max(0, (int) Math.floor(bandTop - rootTop) - HOLE_PAD_PX);
            b = Math.min(rootBottom - rootTop, (int) Math.ceil(bandBottom - rootTop) + HOLE_PAD_PX);
        } else {
            t = 0;
            b = rootBottom - rootTop;
        }
        if (r > l && b > t) {
            v.invalidate(l, t, r, b);
        }
    }

    static void clear() {

        boolean hadClip = band.count > 0;
        band.count = 0;
        // 裁剪已随清除失效；不复位会让 hasAppliedClip() 的诊断误报「已裁剪」。
        appliedClip = false;
        if (hadClip && root != null) {
            root.invalidate();
        }
    }

    static boolean rootAttached() {
        if (root != null && isAncestorOfOverlay(root, overlayForGuard)) {
            dropAncestorRoot();
            return false;
        }
        return root != null && root.isAttachedToWindow();
    }

    static boolean isRootFast(View view) {
        if (view == null || view != root) {
            return false;
        }
        if (isAncestorOfOverlay(root, overlayForGuard)) {
            dropAncestorRoot();
            return false;
        }
        return true;
    }

    static boolean hasAppliedClip() {
        return appliedClip;
    }

    static int beginClip(Canvas canvas, View view) {
        if (canvas == null || view != root || inDraw || band.count <= 0) {
            return -1;
        }
        if (isAncestorOfOverlay(root, overlayForGuard)) {
            dropAncestorRoot();
            return -1;
        }
        float top = tallRoot ? Math.max(0f, band.top - rootTop - HOLE_PAD_PX) : 0f;
        float bottom = rootBottom - rootTop;
        if (tallRoot) bottom = Math.min(bottom, band.bottom - rootTop + HOLE_PAD_PX);
        if (bottom <= top) return -1;

        int saved;
        try {
            saved = canvas.save();
        } catch (RuntimeException e) {
            return -1;
        }
        try {
            for (int i = 0; i < band.count; i++) {
                canvas.clipOutRect(band.left[i] - rootLeft - HOLE_PAD_PX, top,
                        band.right[i] - rootLeft + HOLE_PAD_PX, bottom);
            }
        } catch (RuntimeException e) {
            endClip(canvas, saved);
            return -1;
        }
        inDraw = true;
        appliedClip = true;
        return saved;
    }

    static void endClip(Canvas canvas, int saved) {
        try {
            canvas.restoreToCount(saved);
        } catch (RuntimeException ignored) {
            // Do not replace an exception from the framework draw method.
        } finally {
            inDraw = false;
        }
    }

    /**
     * 挖洞根绝不能是诗句层的祖先。
     *
     * <p>否则 clipOutRect 会把诗句一起裁掉，只能靠「抑制自己 + 根上补画」打补丁，
     * 那会让同一帧画两遍诗句：残影、卡顿、解锁发虚。宁可放弃挖洞也不能这样。
     */
    static boolean isAncestorOfOverlay(View candidate, View overlay) {
        if (candidate == null || overlay == null) {
            return false;
        }
        View p = overlay;
        while (p != null) {
            if (p == candidate) {
                return true;
            }
            p = p.getParent() instanceof View ? (View) p.getParent() : null;
        }
        return false;
    }

    /** 一行诊断：根、尺寸、是否整屏、当前洞。 */
    static String describe() {
        View v = root;
        if (v == null) {
            return "root=null";
        }
        return "root=" + v.getClass().getSimpleName()
                + " box=" + (rootRight - rootLeft) + "x" + (rootBottom - rootTop)
                + " at=" + rootLeft + "," + rootTop
                + " tall=" + tallRoot
                + " valid=" + (band.count > 0) + " applied=" + appliedClip + " " + band.describe();
    }
}
