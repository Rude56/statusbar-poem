package io.github.rude56.poemstatus;

import android.view.View;
import android.view.ViewGroup;

import java.lang.ref.WeakReference;
import java.util.function.Supplier;

/** Looks up the lock-screen host and its occlusion root on demand. */
final class LockHostFinder {
    private final Supplier<View> statusRef;
    private final Supplier<View> lockRef;
    private final Supplier<View> overlayRef;

    LockHostFinder(Supplier<View> statusRef, Supplier<View> lockRef, Supplier<View> overlayRef) {
        this.statusRef = statusRef;
        this.lockRef = lockRef;
        this.overlayRef = overlayRef;
    }

    /**
     * 锁屏挖洞根使用整条 KeyguardStatusBarView。status_bar_container 可能只包住右侧图标，
     * 不包含左侧运营商文字。
     *
     * <p>关键约束：挖洞根必须是诗句层的<b>兄弟子树</b>，不能是它的祖先。
     * 若用 SceneWindowRootView 本身，clipOutRect 会把诗句一起裁掉，
     * 只能靠「抑制自己 + 根上补画」，同一帧画两遍 → 残影与卡顿。
     */
    View lockOccludeRoot(View lock) {
        if (lock == null) {
            return null;
        }
        View statusBar = findKeyguardStatusBar(lock);
        if (statusBar == null) {
            Log.diag("POEM lockRoot=none (KeyguardStatusBarView 未找到)");
            return null;
        }
        if (HolePuncher.isAncestorOfOverlay(statusBar, overlayRef.get())) {
            Log.w("POEM lockRoot rejected: 挖洞根是诗句层祖先");
            return null;
        }
        return statusBar;
    }

    /**
     * 锁屏顶栏图标所在的整条 View。
     *
     * <p>类名在不同 ROM 上不一样，按「可靠度递减」多路尝试：
     * <ol>
     *   <li>KeyguardStatusBarView（AOSP 13+ 与多数 ROM）</li>
     *   <li>类名里含 KeyguardStatusBar / KeyguardStatus 的任意 View</li>
     *   <li>ViewFactoryHolder（Compose 化的锁屏顶栏，部分 ROM 把图标直接放这里）</li>
     *   <li>资源 id status_bar_container / keyguard_status_bar，且尺寸是整条</li>
     *   <li>按尺寸在锁屏根里找「整条、顶部对齐」的候选</li>
     * </ol>
     * 全部要求 attached 且尺寸合理，避免拿到已销毁的旧实例。
     */
    private View findKeyguardStatusBar(View root) {
        // 1. 精确类名
        View v = ViewTree.findBySimpleName(root, "KeyguardStatusBarView", 0);
        if (v == null) {
            v = ViewTree.findBySimpleNameAny("KeyguardStatusBarView");
        }
        if (v != null && v.isAttachedToWindow() && ViewTree.isFullBar(v)) {
            return v;
        }
        View exact = v;
        // 2. 类名包含 KeyguardStatusBar（不同 ROM 可能加前缀/后缀）
        View loose = ViewTree.findBySimpleNameContains(root, "KeyguardStatusBar");
        if (loose == null) {
            loose = ViewTree.findBySimpleNameContainsAny("KeyguardStatusBar");
        }
        if (loose != null && loose.isAttachedToWindow() && ViewTree.isFullBar(loose)) {
            return loose;
        }
        // 3. Compose 容器
        View holder = ViewTree.findBySimpleName(root, "ViewFactoryHolder", 0);
        if (holder != null && holder.isAttachedToWindow() && ViewTree.isFullBar(holder)) {
            return holder;
        }
        // 4. 资源 id（不同 ROM 命名不同，逐个试）
        for (String id : new String[]{"status_bar_container", "keyguard_status_bar",
                "keyguard_status_bar_container"}) {
            View byId = ViewTree.findByResourceId(root, id);
            if (byId != null && byId.isAttachedToWindow() && ViewTree.isFullBar(byId)) {
                return byId;
            }
        }
        // 5. 尺寸兜底：锁屏根里找顶部对齐、整条宽的矮 View
        View band = ViewTree.findTopBand(root);
        if (band != null && band.isAttachedToWindow()) {
            return band;
        }
        // 6. 精确类名但不满足整条尺寸（老 ROM），只要挂着就用
        if (exact != null && exact.isAttachedToWindow() && exact.getHeight() > 0) {
            return exact;
        }
        if (loose != null && loose.isAttachedToWindow() && loose.getHeight() > 0) {
            return loose;
        }
        return null;
    }

    View findLockMountHost() {
        View keyguard = findKeyguardRoot();
        if (keyguard != null) {
            View parent = keyguard.getParent() instanceof View
                    ? (View) keyguard.getParent() : null;
            if (parent instanceof ViewGroup && parent.isShown()) {
                Log.diag("POEM lockMount=parent of Keyguard "
                        + parent.getClass().getSimpleName());
                return parent;
            }
            if (parent == null) {
                Log.diag("POEM lockMount=Keyguard itself");
                return keyguard;
            }
        }
        View shade = findShadeWindow();
        if (shade != null && shade.isShown()) {
            Log.diag("POEM lockMount=Shade shown");
            return shade;
        }
        if (shade != null) {
            View p = shade.getParent() instanceof View ? (View) shade.getParent() : null;
            if (p != null && p.isShown()) {
                Log.diag("POEM lockMount=parent " + p.getClass().getSimpleName());
                return p;
            }
        }
        return null;
    }

    /** 锁屏挖洞根：真正的 keyguard 内容容器。 */
    private View findKeyguardRoot() {
        View v = ViewTree.findBySimpleNameAny("KeyguardRootView");
        if (v != null && v.isAttachedToWindow()) {
            return v;
        }
        View lock = lockRef.get();
        if (lock instanceof ViewGroup) {
            View inner = ViewTree.findBySimpleName(lock, "KeyguardRootView", 0);
            if (inner != null && inner.isAttachedToWindow()) {
                return inner;
            }
        }
        View shade = findShadeWindow();
        if (shade instanceof ViewGroup) {
            View inner = ViewTree.findBySimpleName(shade, "KeyguardRootView", 0);
            if (inner != null && inner.isAttachedToWindow()) {
                return inner;
            }
        }
        return null;
    }

    private View findShadeWindow() {
        View hit = searchShadeFromAllRoots();
        if (hit != null) {
            return hit;
        }
        View status = statusRef.get();
        if (status == null) {
            return null;
        }
        for (String name : new String[]{
                "com.android.systemui.shade.NotificationShadeWindowView",
                "com.android.systemui.statusbar.phone.NotificationShadeWindowView",
                "com.android.keyguard.KeyguardRootView"}) {
            View v = ViewTree.findByClassName(status, name, 0);
            if (v != null) {
                return v;
            }
        }
        return null;
    }

    private View searchShadeFromAllRoots() {
        try {
            Class<?> cls = Reflect.findClass("android.view.WindowManagerGlobal", null);
            if (cls == null) {
                return null;
            }
            java.lang.reflect.Method getInstance = Reflect.findMethod(cls, "getInstance");
            if (getInstance == null) {
                return null;
            }
            Object global = getInstance.invoke(null);
            Object roots = Reflect.getField(global, "mViews");
            if (!(roots instanceof java.util.List)) {
                return null;
            }
            for (Object o : (java.util.List<?>) roots) {
                if (!(o instanceof View)) {
                    continue;
                }
                View rv = (View) o;
                String simple = rv.getClass().getSimpleName();
                if (simple.contains("NotificationShade") || simple.contains("KeyguardRoot")) {
                    return rv;
                }
                View inner = ViewTree.findByClassName(rv,
                        "com.android.systemui.shade.NotificationShadeWindowView", 0);
                if (inner == null) {
                    inner = ViewTree.findByClassName(rv,
                            "com.android.systemui.statusbar.phone.NotificationShadeWindowView", 0);
                }
                if (inner != null) {
                    return inner;
                }
            }
        } catch (Throwable ignored) {

        }
        return null;
    }
}