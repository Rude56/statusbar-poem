package io.github.rude56.poemstatus;

import android.graphics.Canvas;
import android.view.View;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.List;

/**
 * 逐图标裁剪：解锁时诗句层在状态栏内容之下；锁屏时透明诗层在背景之上，
 * 未选图标由隧道洞保护。被勾选的图标 View 在绘制时让开诗句所在段。
 * 岛/胶囊默认不勾选（诗句绕行走隧道洞）；用户勾选后即成为
 * 裁剪目标，诗句直接在其上挖洞——这是预期行为，不是 bug。
 */
final class SelectiveClip {
    private static final int PAD_PX = 2;

    private static List<WeakReference<View>> targets = List.of();
    /** 绘制热路径的 O(1) 判定；WeakHashMap 键即实例，不强持有旧窗口的 View。 */
    private static java.util.Map<View, Boolean> targetSet =
            new java.util.WeakHashMap<>();

    private static final HolePuncher.Band band = new HolePuncher.Band();
    private static ComposeBatteryClip composeBattery;
    private static CarrierClip[] carriers = new CarrierClip[0];
    private static final int[] targetLocation = new int[2];
    private static final android.graphics.Matrix textToScreen = new android.graphics.Matrix();
    private static final android.graphics.Matrix screenToText = new android.graphics.Matrix();
    private static final android.graphics.Path textClip = new android.graphics.Path();

    private SelectiveClip() {}

    static void setComposeBatteryAdapter(ComposeBatteryClip adapter) { composeBattery = adapter; }

    static void setCarrierAdapters(CarrierClip... adapters) {
        resetCarriers();
        carriers = adapters;
    }

    static void resetCarriers() {
        for (CarrierClip carrier : carriers) if (carrier != null) carrier.reset();
    }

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
        band.count = 0;
        setTargets(List.of());
        selectComposeBattery(null);
        for (CarrierClip carrier : carriers) if (carrier != null) carrier.clear();
    }

    static void updateSegments(float[] lefts, float[] rights, int count,
                               float top, float bottom) {
        int prevLeft = band.minX, prevRight = band.maxX;
        float prevTop = band.top, prevBottom = band.bottom;
        boolean had = band.count > 0;
        band.set(lefts, rights, count, top, bottom);
        boolean valid = band.count > 0;
        float dirtyTop = had && valid ? Math.min(prevTop, band.top) : had ? prevTop : band.top;
        float dirtyBottom = had && valid ? Math.max(prevBottom, band.bottom) : had ? prevBottom : band.bottom;
        invalidateRange(prevLeft, prevRight, had, valid, band.minX, band.maxX,
                dirtyTop, dirtyBottom);
    }

    static boolean isTarget(View view) {
        if (view == null || targetSet.isEmpty()) return false;
        // 绘制热路径：WeakHashMap 查找是 O(1)，键即实例，目标被回收后条目自动消失。
        return targetSet.containsKey(view);
    }

    static int beginClip(Canvas canvas, View target) {
        if (canvas == null || band.count <= 0 || !isTarget(target)) return -1;
        try {
            target.getLocationOnScreen(targetLocation);
        } catch (RuntimeException e) {
            return -1;
        }
        return beginClipAt(canvas, targetLocation[0], targetLocation[1]);
    }

    static boolean hasSegments() { return band.count > 0; }

    static String describe() { return "viewTargets=" + targets.size() + " " + band.describe(); }

    static int beginClipAtView(Canvas canvas, View view) {
        if (canvas == null || view == null || band.count <= 0) return -1;
        try {
            // transformMatrixToGlobal includes parent transforms/scroll. onDraw's
            // canvas is additionally scrolled by this TextView's own scroll offset.
            textToScreen.reset();
            view.transformMatrixToGlobal(textToScreen);
            textToScreen.preTranslate(-view.getScrollX(), -view.getScrollY());
            return beginClipWithTransform(canvas, textToScreen);
        } catch (RuntimeException ignored) {
            return -1;
        }
    }

    static int beginClipWithTransform(Canvas canvas, android.graphics.Matrix localToScreen) {
        if (canvas == null || band.count <= 0) return -1;
        int saved = -1;
        try {
            if (!localToScreen.invert(screenToText)) return -1;
            saved = canvas.save();
            for (int i = 0; i < band.count; i++) {
                textClip.reset();
                textClip.addRect(band.left[i] - PAD_PX, band.top - PAD_PX,
                        band.right[i] + PAD_PX, band.bottom + PAD_PX, android.graphics.Path.Direction.CW);
                textClip.transform(screenToText);
                canvas.clipOutPath(textClip);
            }
            return saved;
        } catch (RuntimeException ignored) {
            endClip(canvas, saved);
            return -1;
        }
    }

    static int beginClipAt(Canvas canvas, float x, float y) {
        if (canvas == null || band.count <= 0 || !Float.isFinite(x) || !Float.isFinite(y)) return -1;
        int saved;
        try {
            saved = canvas.save();
        } catch (RuntimeException e) {
            return -1;
        }
        try {
            for (int i = 0; i < band.count; i++) {
                canvas.clipOutRect(
                        band.left[i] - x - PAD_PX,
                        band.top - y - PAD_PX,
                        band.right[i] - x + PAD_PX,
                        band.bottom - y + PAD_PX);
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
                                        boolean valid, int left, int right,
                                        float top, float bottom) {
        if (!had && !valid) return;
        if (composeBattery != null) composeBattery.invalidateSelected();
        for (CarrierClip carrier : carriers) if (carrier != null) carrier.invalidateSelected();
        if (had && valid) {
            // 前后两段都在：并成一次遍历，避免每帧扫两遍目标列表。
            invalidateBand(Math.min(prevLeft, left), Math.max(prevRight, right), top, bottom);
            return;
        }
        if (had) invalidateBand(prevLeft, prevRight, top, bottom);
        if (valid) invalidateBand(left, right, top, bottom);
    }

    private static void invalidateBand(int left, int right, float top, float bottom) {
        if (left >= right || bottom <= top) return;
        int dirtyLeft = left - PAD_PX, dirtyRight = right + PAD_PX;
        int dirtyTop = (int) Math.floor(top) - PAD_PX;
        int dirtyBottom = (int) Math.ceil(bottom) + PAD_PX;
        invalidateViews(dirtyLeft, dirtyRight, dirtyTop, dirtyBottom);
    }

    private static void invalidateViews(int left, int right, int top, int bottom) {
        for (int i = 0; i < targets.size(); i++) {
            View view = targets.get(i).get();
            if (view == null || !view.isAttachedToWindow()) continue;
            view.getLocationOnScreen(targetLocation);
            if (hasNonIdentityTransform(view)) {
                // Screen-space dirty bounds cannot be mapped by subtracting the origin
                // when this view or an ancestor is scaled/rotated/transformed.
                view.invalidate();
                continue;
            }
            int viewLeft = targetLocation[0], viewTop = targetLocation[1];
            int localLeft = Math.max(0, left - viewLeft);
            int localRight = Math.min(view.getWidth(), right - viewLeft);
            int localTop = Math.max(0, top - viewTop);
            int localBottom = Math.min(view.getHeight(), bottom - viewTop);
            if (localRight > localLeft && localBottom > localTop) {
                view.invalidate(localLeft, localTop, localRight, localBottom);
            }
        }
    }

    private static boolean hasNonIdentityTransform(View view) {
        for (View current = view; current != null;
             current = current.getParent() instanceof View parent ? parent : null) {
            if (!current.getMatrix().isIdentity()) return true;
        }
        return false;
    }

    private static void invalidateAll(List<WeakReference<View>> refs) {
        for (WeakReference<View> ref : refs) {
            View view = ref.get();
            if (view != null && view.isAttachedToWindow()) view.invalidate();
        }
    }
}
