package io.github.rude56.poemstatus;

import android.graphics.Canvas;
import android.view.View;
import android.view.ViewGroup;

import io.github.libxposed.api.XposedModule;

import java.lang.reflect.Method;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/** Installs draw interceptors and keeps their per-class registration state together. */
final class DrawHookInstaller {
    private final XposedModule module;
    private final Set<Class<?>> hookedClasses = new HashSet<>();
    private final Map<Method, Boolean> selectiveDrawHooks = new HashMap<>();

    DrawHookInstaller(XposedModule module) { this.module = module; }

    boolean hookIconDraw(View view) {
        String entry = view instanceof ViewGroup ? "dispatchDraw" : "onDraw";
        for (Class<?> owner = view.getClass(); owner != null && owner != View.class;
             owner = owner.getSuperclass()) {
            try {
                Method method = owner.getDeclaredMethod(entry, Canvas.class);
                if ("dispatchDraw".equals(entry)) {
                    hookDrawClass(owner);
                    return hookedClasses.contains(owner);
                }
                return selectiveDrawHooks.computeIfAbsent(method,
                        m -> hookDrawMethod(m.getDeclaringClass(), m, entry));
            } catch (NoSuchMethodException ignored) {
                // The draw implementation may be inherited (for example, a TextView clock).
            } catch (RuntimeException | LinkageError ignored) {
                return false;
            }
        }
        return false;
    }

    void hookChainFor(View root) {
        Class<?> owner = root.getClass();
        while (owner != null && owner != Object.class) {
            if (hasOwnDispatchDraw(owner)) {
                if (isBaseFrameworkClass(owner) && !hookedClasses.contains(owner)) {
                    Log.w("POEM hole hook targets framework base " + owner.getName()
                            + " (root=" + root.getClass().getSimpleName()
                            + "; check cost on other ROMs)");
                }
                hookDrawClass(owner);
                return;
            }
            owner = owner.getSuperclass();
        }
    }

    private static boolean isBaseFrameworkClass(Class<?> type) {
        String name = type == null ? null : type.getName();
        return name == null || "android.view.ViewGroup".equals(name)
                || "android.view.View".equals(name)
                || "android.widget.FrameLayout".equals(name)
                || "android.widget.LinearLayout".equals(name)
                || "android.widget.RelativeLayout".equals(name)
                || "android.widget.ScrollView".equals(name);
    }

    private static boolean hasOwnDispatchDraw(Class<?> type) {
        try {
            for (Method method : type.getDeclaredMethods()) {
                if ("dispatchDraw".equals(method.getName())
                        && method.getParameterCount() == 1
                        && method.getParameterTypes()[0] == Canvas.class) return true;
            }
        } catch (RuntimeException | LinkageError ignored) {
            // An inaccessible implementation cannot be selected as a safe hook target.
        }
        return false;
    }

    private void hookDrawClass(Class<?> owner) {
        if (hookedClasses.contains(owner)) return;
        try {
            Method target = owner.getDeclaredMethod("dispatchDraw", Canvas.class);
            if (hookDrawMethod(owner, target, "dispatchDraw")) hookedClasses.add(owner);
        } catch (ReflectiveOperationException | RuntimeException | LinkageError unavailable) {
            Log.w("POEM dispatchDraw unavailable: " + owner.getName());
        }
    }

    private boolean hookDrawMethod(Class<?> owner, Method method, String entry) {
        try {
            module.hook(method).intercept(chain -> {
                Object receiver = chain.getThisObject();
                if (!(receiver instanceof View view) || !(chain.getArg(0) instanceof Canvas canvas)) {
                    return chain.proceed();
                }
                boolean selective = SelectiveClip.isTarget(view);
                boolean root = !selective && HolePuncher.isRootFast(view);
                if (!selective && !root) return chain.proceed();
                int saved = selective
                        ? SelectiveClip.beginClip(canvas, view)
                        : HolePuncher.beginClip(canvas, view);
                try {
                    return chain.proceed();
                } finally {
                    if (saved >= 0) {
                        if (selective) SelectiveClip.endClip(canvas, saved);
                        else HolePuncher.endClip(canvas, saved);
                    }
                }
            });
            Log.diag("POEM hole hook=" + entry + " on " + owner.getName());
            return true;
        } catch (Throwable failure) {
            Log.w("POEM hole hook " + entry + " on " + owner.getSimpleName()
                    + " failed: " + failure.getClass().getSimpleName());
            return false;
        }
    }
}
