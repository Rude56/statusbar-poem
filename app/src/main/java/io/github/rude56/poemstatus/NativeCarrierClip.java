package io.github.rude56.poemstatus;

import android.graphics.Canvas;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import java.lang.reflect.Method;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.WeakHashMap;

/** Clips native carrier text at onDraw, after View has drawn its background. */
final class NativeCarrierClip implements CarrierClip {
    private final ModuleMain module;
    private final Set<Class<?>> hooked = new HashSet<>();
    private final Set<Class<?>> unavailable = new HashSet<>();
    private final WeakHashMap<View, Boolean> selected = new WeakHashMap<>();
    private java.lang.ref.WeakReference<View> lastMount = new java.lang.ref.WeakReference<>(null);
    private final List<java.lang.ref.WeakReference<View>> cached = new ArrayList<>();
    private long nextScan;

    @Override public void clear() {
        if (!selected.isEmpty()) select(List.of());
    }

    @Override public void reset() {
        clear();
        lastMount.clear();
        cached.clear();
        nextScan = 0;
    }

    NativeCarrierClip(ModuleMain module) { this.module = module; }

    List<View> find(View mount, View overlay) {
        if (mount == null) return List.of();
        long now = android.os.SystemClock.uptimeMillis();
        if (lastMount.get() == mount && now < nextScan) {
            var retained = new ArrayList<View>();
            for (var ref : cached) {
                View view = ref.get();
                if (view != null && view.isAttachedToWindow() && view.isShown()) retained.add(view);
            }
            return retained;
        }
        lastMount = new java.lang.ref.WeakReference<>(mount);
        nextScan = now + 1_500L;
        cached.clear();
        var queue = new ArrayDeque<View>();
        var found = new ArrayList<View>();
        queue.add(mount);
        int[] xy = new int[2];
        for (int count = 0; !queue.isEmpty() && count < 512; count++) {
            View view = queue.remove();
            if (view == overlay || !view.isAttachedToWindow() || !view.isShown()) continue;
            if (view instanceof TextView && CarrierIdentity.nativeText(view.getClass().getName(), resourceName(view))) {
                view.getLocationOnScreen(xy);
                int bar = ViewTree.statusBarHeightPx(view);
                if (view.getWidth() > 0 && view.getHeight() > 0 && xy[1] >= 0
                        && xy[1] < bar * 2 && view.getHeight() <= bar * 2
                        && !HolePuncher.isAncestorOfOverlay(view, overlay)) {
                    found.add(view);
                }
            }
            if (view instanceof ViewGroup group) {
                if (group.getChildCount() > 511 - count - queue.size()) return List.of();
                for (int i = 0; i < group.getChildCount(); i++) queue.add(group.getChildAt(i));
            }
        }
        // A partial traversal cannot establish which carrier text is on the current screen.
        if (!queue.isEmpty()) return List.of();
        for (View view : found) cached.add(new java.lang.ref.WeakReference<>(view));
        return found;
    }

    private boolean hook(Class<?> type) {
        for (Class<?> owner = type; owner != null && TextView.class.isAssignableFrom(owner); owner = owner.getSuperclass()) {
            if (unavailable.contains(owner)) return false;
            if (hooked.contains(owner)) return true;
            try {
                Method method = owner.getDeclaredMethod("onDraw", Canvas.class);
                module.hook(method).intercept(chain -> {
                    if (!(chain.getThisObject() instanceof View view) || !selected.containsKey(view)
                            || !(chain.getArg(0) instanceof Canvas canvas)) return chain.proceed();
                    int saved = SelectiveClip.beginClipAtView(canvas, view);
                    try { return chain.proceed(); }
                    finally { SelectiveClip.endClip(canvas, saved); }
                });
                hooked.add(owner);
                return true;
            } catch (NoSuchMethodException ignored) {
                // Inherited onDraw is a capability, not a ROM/version assumption.
            } catch (RuntimeException | LinkageError failure) {
                Log.diag("POEM carrier onDraw unavailable: " + owner.getName() + " " + failure.getClass().getSimpleName());
                unavailable.add(owner);
                return false;
            }
        }
        return false;
    }

    boolean canClip(View view) { return hook(view.getClass()); }

    void select(List<View> targets) {
        if (selected.size() == targets.size() && targets.stream().allMatch(selected::containsKey)) return;
        for (View view : selected.keySet()) if (view != null) view.invalidate();
        selected.clear();
        for (View view : targets) { selected.put(view, Boolean.TRUE); view.invalidate(); }
    }

    @Override public void invalidateSelected() {
        for (View view : selected.keySet()) if (view != null && view.isAttachedToWindow()) view.invalidate();
    }

    private static String resourceName(View view) {
        try { return view.getResources().getResourceEntryName(view.getId()); }
        catch (RuntimeException ignored) { return ""; }
    }
}
