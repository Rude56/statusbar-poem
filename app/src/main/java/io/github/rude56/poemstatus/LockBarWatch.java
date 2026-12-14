package io.github.rude56.poemstatus;

import android.view.View;
import android.view.ViewTreeObserver;

import java.lang.ref.WeakReference;

/** 监听原生顶栏，不拦截全进程的 setVisibility，也不在绘制回调里查找视图。 */
final class LockBarWatch implements ViewTreeObserver.OnPreDrawListener {
    private final Runnable onChanged;
    private final LockBarVisibility visibility = new LockBarVisibility();
    private WeakReference<View> bar = new WeakReference<>(null);
    private WeakReference<ViewTreeObserver> observer = new WeakReference<>(null);

    LockBarWatch(Runnable onChanged) { this.onChanged = onChanged; }

    boolean hidden() { return visibility.hidden(); }

    String diagnostic() { return bar.get() == null ? "unbound" : hidden() ? "hidden" : "shown"; }

    void bind(View candidate) {
        if (candidate == null || !candidate.isAttachedToWindow()) {
            clear();
            return;
        }
        ViewTreeObserver tree = candidate.getViewTreeObserver();
        if (candidate != bar.get() || tree != observer.get()) {
            clear();
            if (!tree.isAlive()) return;
            tree.addOnPreDrawListener(this);
            observer = new WeakReference<>(tree);
            bar = new WeakReference<>(candidate);
        }
        sample(candidate); // 首帧也要使用当前值，而不是等下一次 pre-draw。
    }

    void clear() {
        ViewTreeObserver tree = observer.get();
        if (tree != null && tree.isAlive()) tree.removeOnPreDrawListener(this);
        observer.clear();
        bar.clear();
        visibility.update(false, false, 0f);
    }

    private boolean sample(View view) {
        boolean attached = view != null && view.isAttachedToWindow();
        return visibility.update(attached && view.isShown(), attached, attached ? view.getAlpha() : 0f);
    }

    @Override public boolean onPreDraw() {
        if (sample(bar.get())) onChanged.run();
        return true;
    }
}
