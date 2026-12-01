package io.github.rude56.poemstatus;

import java.lang.ref.WeakReference;
import java.lang.reflect.Executable;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.List;
import java.util.WeakHashMap;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

/** Driven only by the named windows' lifecycle; all state is confined to the UI thread. */
final class StatusBarWindows<T> {
    static final List<String> CANDIDATES = List.of(
            "com.android.systemui.statusbar.window.StatusBarWindowView",
            "com.android.systemui.statusbar.phone.StatusBarWindowView",
            "com.android.systemui.statusbar.StatusBarWindowView");

    interface Hooks { Runnable after(Executable member, Consumer<Object> observed); }
    interface Views<T> {
        Consumer<T> listen(T view, Consumer<T> enter, Consumer<T> leave);
        boolean attached(T view);
    }
    record Match(String window, int candidate, boolean inherited) {
        String describe() { return window + " candidate=" + candidate + " route=" + (inherited ? "instance-listener" : "direct"); }
    }

    private final Class<T> base;
    private final Views<T> views;
    private final BiConsumer<Match,T> bind;
    private final Runnable unbound;
    private final Runnable exhausted;
    private final List<Route> routes = new ArrayList<>();
    private Route owner;
    private WeakReference<T> host = new WeakReference<>(null);
    private long sequence;
    private boolean started, terminal, selecting;

    StatusBarWindows(Class<T> base, Views<T> views, BiConsumer<Match,T> bind, Runnable unbound, Runnable exhausted) {
        this.base = base; this.views = views; this.bind = bind; this.unbound = unbound; this.exhausted = exhausted;
    }

    boolean install(ClassLoader loader, List<String> names, Hooks hooks) {
        for (int i = 0; i < names.size(); i++) {
            Route route = null;
            try {
                Class<?> type = Class.forName(names.get(i), false, loader);
                if (type == base || !base.isAssignableFrom(type) || Modifier.isAbstract(type.getModifiers())) continue;
                Method method = null;
                try { method = type.getDeclaredMethod("onAttachedToWindow"); }
                catch (NoSuchMethodException inherited) { /* Watch only constructors of this candidate. */ }
                if (method != null && (method.getReturnType() != void.class || Modifier.isStatic(method.getModifiers()))) continue;
                route = new Route(new Match(type.getName(), i + 1, method == null));
                var observer = (Consumer<Object>) route::observe;
                if (method != null) route.hooks.add(hooks.after(method, observer));
                else for (var ctor : type.getDeclaredConstructors()) route.hooks.add(hooks.after(ctor, observer));
                if (!route.hooks.isEmpty()) { route.live = true; routes.add(route); }
            } catch (ClassNotFoundException | RuntimeException | LinkageError failure) {
                if (route != null) route.retire();
            }
        }
        started = true;
        choose();
        return !terminal;
    }

    private final class Watch {
        Consumer<T> remove;
        long entered;
    }
    private final class Route {
        final Match match;
        final List<Runnable> hooks = new ArrayList<>();
        final WeakHashMap<T,Watch> watches = new WeakHashMap<>();
        boolean live;
        Route(Match match) { this.match = match; }

        void observe(Object receiver) {
            if (!live || !base.isInstance(receiver)) return;
            T view = base.cast(receiver);
            try {
                if (!watches.containsKey(view)) {
                    Watch watch = new Watch();
                    watches.put(view, watch);
                    Consumer<T> remove = views.listen(view, v -> mark(v, true), v -> mark(v, false));
                    if (!live) { remove.accept(view); return; }
                    watch.remove = remove;
                }
                if (views.attached(view)) mark(view, true);
            } catch (RuntimeException | LinkageError failure) { retire(); choose(); }
        }
        void mark(T view, boolean attached) {
            Watch w = watches.get(view);
            if (!live || w == null || attached == (w.entered != 0)) return;
            w.entered = attached ? ++sequence : 0;
            choose();
        }
        T latest() {
            long newest = 0; T result = null;
            for (var entry : watches.entrySet()) {
                T view = entry.getKey(); long stamp = entry.getValue().entered;
                if (view != null && stamp > newest) { result = view; newest = stamp; }
            }
            return result;
        }
        void retire() {
            live = false;
            for (var undo : hooks) try { undo.run(); } catch (RuntimeException | LinkageError ignored) { }
            hooks.clear();
            watches.forEach((v, w) -> {
                if (w.remove != null) try { w.remove.accept(v); } catch (RuntimeException | LinkageError ignored) { }
            });
            watches.clear();
        }
    }

    private void choose() {
        if (!started || terminal || selecting) return;
        selecting = true;
        boolean invalidate = owner != null;
        try {
            while (true) {
                // Don't displace a working host just because another candidate attached later.
                Route route = owner;
                T view = route == null ? null : route.latest();
                if (view == null) {
                    route = null;
                    for (Route option : routes) {
                        if (option.live && (view = option.latest()) != null) { route = option; break; }
                    }
                }
                if (view == null) {
                    owner = null; host.clear();
                    if (routes.stream().noneMatch(r -> r.live)) { terminal = true; exhausted.run(); }
                    else if (invalidate) unbound.run();
                    return;
                }
                if (view == host.get() && owner == route) return;
                try {
                    bind.accept(route.match, view);
                    owner = route; host = new WeakReference<>(view);
                } catch (RuntimeException | LinkageError failure) { invalidate = true; route.retire(); }
                // Binding may synchronously cause attach/detach events. Recheck before returning.
            }
        } finally { selecting = false; }
    }
}
