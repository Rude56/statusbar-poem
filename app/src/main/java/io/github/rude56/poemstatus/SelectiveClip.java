package io.github.rude56.poemstatus;

import android.graphics.Canvas;
import android.view.View;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.List;

/**
 * 逐图标裁剪：诗句层在状态栏内容之下，只有被勾选的图标 View 在绘制时
 * 让开诗句所在段。岛/胶囊默认不勾选（诗句绕行走隧道洞）；用户勾选后即成为
 * 裁剪目标，诗句直接在其上挖洞——这是预期行为，不是 bug。
 */
final class SelectiveClip {
    private static final int MAX_SEGMENTS = HolePuncher.segmentCapacity();
    private static final int PAD_PX = 2;

    private static List<WeakReference<View>> targets = List.of();
    /** 绘制热路径的 O(1) 判定；WeakHashMap 键即实例，不强持有旧窗口的 View。 */
    private static java.util.Map<View, Boolean> targetSet =
            new java.util.WeakHashMap<>();

    private static final int[] segLeft = new int[MAX_SEGMENTS];
    private static final int[] segRight = new int[MAX_SEGMENTS];
    private static float bandTop;
    private static float bandBottom;
    private static int segCount;
    private static int lastLeft;
    private static int lastRight;
    private static ComposeBatteryClip composeBattery;
    private static final int[] targetLocation = new int[2];

    private SelectiveClip() {}

    static void setComposeBatteryAdapter(ComposeBatteryClip adapter) { composeBattery = adapter; }

    static void selectComposeBattery(Object target) {
        if (composeBattery != null) composeBattery.select(target);
    }

    static void setTargets(List<View> next) {
        if (sameTargets(next)) return;
        List<WeakReference<View>> previous = targets;
        var refs = new ArrayList<WeakReference<View>>(next.size());
        var set = new java.util.WeakHashMap<View, Boolean>(Math.max(4, next.size() * 2));
        for (View view : next) {
            refs.add(new WeakReference<>(view));
            set.put(view, Boolean.TRUE);
        }
        targets = List.copyOf(refs);
        targetSet = set;
        invalidateAll(previous);
        invalidateAll(targets);
    }

    private static boolean sameTargets(List<View> next) {
        if (targets.size() != next.size()) return false;
        for (int i = 0; i < next.size(); i++) {
            if (targets.get(i).get() != next.get(i)) return false;
        }
        return true;
    }

    static void clear() {
        segCount = 0;
        setTargets(List.of());
        selectComposeBattery(null);
    }

    static void updateSegments(float[] lefts, float[] rights, int count,
                               float top, float bottom) {
        int prevLeft = lastLeft;
        int prevRight = lastRight;
        boolean had = segCount > 0;
        segCount = 0;
        if (lefts == null || rights == null || count <= 0 || bottom <= top) {
            invalidateRange(prevLeft, prevRight, had, false, 0, 0);
            return;
        }
        int minLeft = Integer.MAX_VALUE;
        int maxRight = Integer.MIN_VALUE;
        int limit = Math.min(Math.min(count, segLeft.length), segRight.length);
        for (int i = 0; i < limit; i++) {
            if (rights[i] <= lefts[i]) continue;
            segLeft[segCount] = (int) Math.floor(lefts[i]);
            segRight[segCount] = (int) Math.ceil(rights[i]);
            minLeft = Math.min(minLeft, segLeft[segCount]);
            maxRight = Math.max(maxRight, segRight[segCount]);
            segCount++;
        }
        if (segCount == 0) {
            invalidateRange(prevLeft, prevRight, had, false, 0, 0);
            return;
        }
        lastLeft = minLeft;
        lastRight = maxRight;
        bandTop = top;
        bandBottom = bottom;
        invalidateRange(prevLeft, prevRight, had, true, minLeft, maxRight);
    }

    static boolean isTarget(View view) {
        if (view == null || targetSet.isEmpty()) return false;
        // 绘制热路径：WeakHashMap 查找是 O(1)，键即实例，目标被回收后条目自动消失。
        return targetSet.containsKey(view);
    }

    static int beginClip(Canvas canvas, View target) {
        if (canvas == null || segCount <= 0 || !isTarget(target)) return -1;
        try {
            target.getLocationOnScreen(targetLocation);
        } catch (RuntimeException e) {
            return -1;
        }
        return beginClipAt(canvas, targetLocation[0], targetLocation[1]);
    }

    static boolean hasSegments() { return segCount > 0; }

    static int beginClipAt(Canvas canvas, float x, float y) {
        if (canvas == null || segCount <= 0 || !Float.isFinite(x) || !Float.isFinite(y)) return -1;
        int saved;
        try {
            saved = canvas.save();
        } catch (RuntimeException e) {
            return -1;
        }
        try {
            for (int i = 0; i < segCount; i++) {
                canvas.clipOutRect(
                        segLeft[i] - x - PAD_PX,
                        bandTop - y - PAD_PX,
                        segRight[i] - x + PAD_PX,
                        bandBottom - y + PAD_PX);
            }
        } catch (RuntimeException e) {
            endClip(canvas, saved);
            return -1;
        }
        return saved;
    }

    static void endClip(Canvas canvas, int saved) {
        if (saved < 0) return;
        try {
            canvas.restoreToCount(saved);
        } catch (RuntimeException ignored) {
        }
    }

    static String targetNames() {
        StringBuilder out = new StringBuilder();
        for (WeakReference<View> ref : targets) {
            View view = ref.get();
            if (view == null) continue;
            if (out.length() > 0) out.append(',');
            out.append(view.getClass().getSimpleName()).append('@')
                    .append(Integer.toHexString(System.identityHashCode(view)));
        }
        return out.length() == 0 ? "none" : out.toString();
    }

    private static void invalidateRange(int prevLeft, int prevRight, boolean had,
                                        boolean valid, int left, int right) {
        if (composeBattery != null && (had || valid)) composeBattery.invalidateSelected();
        if (had && valid) {
            // 前后两段都在：并成一次遍历，避免每帧扫两遍目标列表。
            invalidateBand(Math.min(prevLeft, left), Math.max(prevRight, right));
            return;
        }
        if (had) invalidateBand(prevLeft, prevRight);
        if (valid) invalidateBand(left, right);
    }

    private static void invalidateBand(int left, int right) {
        if (left >= right) return;
        invalidateViews(left - PAD_PX, right + PAD_PX);
    }

    private static void invalidateViews(int left, int right) {
        for (int i = 0; i < targets.size(); i++) {
            View view = targets.get(i).get();
            if (view == null || !view.isAttachedToWindow()) continue;
            view.getLocationOnScreen(targetLocation);
            int viewLeft = targetLocation[0];
            if (viewLeft + view.getWidth() <= left || viewLeft >= right) continue;
            view.invalidate();
        }
    }

    private static void invalidateAll(List<WeakReference<View>> refs) {
        for (WeakReference<View> ref : refs) {
            View view = ref.get();
            if (view != null && view.isAttachedToWindow()) view.invalidate();
        }
    }
}
