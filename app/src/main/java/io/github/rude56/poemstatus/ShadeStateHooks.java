package io.github.rude56.poemstatus;

import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.Collections;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.function.Consumer;
import java.util.function.IntConsumer;

/** Optional SystemUI adapters, confined to the actual provider instance. */
final class ShadeStateHooks {
    // Hooks can run off-main; registration and the other sets are main-thread only.
    private final Set<Object> observed = Collections.synchronizedSet(Collections.newSetFromMap(new WeakHashMap<>()));
    private final Set<Object> listeners = Collections.newSetFromMap(new WeakHashMap<>());
    private final Set<Object> flows = Collections.newSetFromMap(new WeakHashMap<>());
    private final Set<Object> observing = Collections.newSetFromMap(new WeakHashMap<>());
    private final IntConsumer status;
    private final Consumer<Object> expansion;
    private final Consumer<Runnable> dispatch;

    ShadeStateHooks(IntConsumer status, Consumer<Object> expansion, Consumer<Runnable> dispatch) {
        this.status = status;
        this.expansion = expansion;
        this.dispatch = dispatch;
    }

    void install(ModuleMain module, ClassLoader loader) {
        Class<?> type = Reflect.findClass("com.android.systemui.statusbar.StatusBarStateControllerImpl", loader);
        if (type == null) {
            Log.w("POEM shade hook: status provider missing");
            return;
        }
        int installed = 0;
        for (Method method : type.getDeclaredMethods()) {
            String name = method.getName();
            if (!(name.equals("start") || name.equals("getState")
                    || name.equals("addCallback") || name.equals("setState"))) continue;
            try {
                module.hook(method).intercept(chain -> {
                    Object result = chain.proceed();
                    Object provider = chain.getThisObject();
                    // getState 可能被高频调用，只有首次或重启时才需要再观察。
                    if (provider != null && (name.equals("start") || !observed.contains(provider))) {
                        try {
                            dispatch.accept(() -> observe(provider, loader, name.equals("start")));
                        } catch (Throwable t) {
                            Log.w("POEM shade dispatch failed: " + t.getClass().getSimpleName());
                        }
                    }
                    return result;
                });
                installed++;
            } catch (Throwable ignored) {
                // A different overload or the callback route may still work on this ROM.
            }
        }
        Log.diag("POEM shade provider hooks=" + installed);
        if (installed == 0) Log.w("POEM shade hook: no supported provider method");
    }

    private void observe(Object provider, ClassLoader loader, boolean started) {
        if (provider == null || observing.contains(provider)) return;
        if (!observed.add(provider) && !started && listeners.contains(provider)) return;
        observing.add(provider);
        try {
            Object initial = call(provider, "getState");
            if (initial instanceof Number n) status.accept(n.intValue());
            Class<?> listenerType = Reflect.findClass(
                    "com.android.systemui.plugins.statusbar.StatusBarStateController$StateListener", loader);
            Method add = listenerType == null ? null : Reflect.findMethod(provider.getClass(),
                    "addCallback", listenerType.getName());
            if (add != null && !listeners.contains(provider)) {
                Object listener = Proxy.newProxyInstance(loader, new Class<?>[]{listenerType}, (proxy, method, args) -> {
                    if (method.getDeclaringClass() == Object.class) {
                        return switch (method.getName()) {
                            case "hashCode" -> System.identityHashCode(proxy);
                            case "equals" -> args != null && args.length == 1 && proxy == args[0];
                            case "toString" -> "PoemShadeListener";
                            default -> null;
                        };
                    }
                    if (method.getName().equals("onStateChanged") && args != null
                            && args.length == 1 && args[0] instanceof Number n) {
                        int value = n.intValue();
                        dispatch.accept(() -> status.accept(value));
                    }
                    return null;
                });
                add.invoke(provider, listener);
                listeners.add(provider);
                Log.diag("POEM shade state listener=on");
            }
            bindSceneExpansion(provider);
        } catch (Throwable t) {
            Log.w("POEM shade observer failed: " + t.getClass().getSimpleName());
        } finally {
            observing.remove(provider);
        }
    }

    private void bindSceneExpansion(Object provider) {
        if (flows.contains(provider)) return;
        // New Scene builds expose true shade/QS expansion separately from keyguard height.
        // Use SystemUI's JavaAdapter to collect its Flow in its own coroutine/classloader.
        try {
            Object lazy = Reflect.getField(provider, "mShadeInteractorLazy");
            Object interactor = lazy == null ? null : call(lazy, "get");
            Object base = Reflect.getField(interactor, "baseShadeInteractor");
            if (base == null || !base.getClass().getSimpleName().equals("ShadeInteractorSceneContainerImpl")) return;
            Object flow = call(base, "getAnyExpansion");
            Object adapter = Reflect.getField(provider, "mJavaAdapter");
            if (flow == null || adapter == null) return;
            for (Method method : adapter.getClass().getDeclaredMethods()) {
                Class<?>[] params = method.getParameterTypes();
                if (!method.getName().equals("alwaysCollectFlow") || params.length != 2
                        || !params[0].isInstance(flow) || params[1] != Consumer.class) continue;
                Consumer<Object> listener = sample -> dispatch.accept(() -> expansion.accept(sample));
                method.setAccessible(true);
                method.invoke(adapter, flow, listener);
                flows.add(provider);
                Log.diag("POEM shade expansion flow=on");
                return;
            }
        } catch (Throwable t) {
            Log.diag("POEM shade expansion flow unavailable: " + t.getClass().getSimpleName());
        }
    }

    private static Object call(Object receiver, String name) throws ReflectiveOperationException {
        Method method = Reflect.noArgMethod(receiver.getClass(), name);
        return method == null ? null : method.invoke(receiver);
    }
}
