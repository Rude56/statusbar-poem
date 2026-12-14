package io.github.rude56.poemstatus;

import android.app.ActivityManager;
import android.content.ComponentName;
import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.List;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.SynchronousQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

final class ForegroundTracker {
    // A timed-out IPC may still be stuck; limit concurrent probes and do not queue them.
    private static final ThreadPoolExecutor IO = new ThreadPoolExecutor(
            0, 2, 60L, TimeUnit.SECONDS, new SynchronousQueue<>(), r -> {
                Thread thread = new Thread(r, "poem-fg");
                thread.setDaemon(true);
                return thread;
            });

    private final Handler main = new Handler(Looper.getMainLooper());
    private final Context context;
    private final ForegroundMonitor monitor;
    private final AtomicBoolean reportedEmpty = new AtomicBoolean();
    private final AtomicBoolean eventQueued = new AtomicBoolean();
    private volatile boolean tracking;
    private boolean registrationAttempted;
    private final Runnable taskChanged = this::dispatchTaskChanged;

    ForegroundTracker(Context context, Consumer<String> changed) {
        this.context = context;
        monitor = new ForegroundMonitor(new ForegroundMonitor.Scheduler() {
            @Override public long now() { return SystemClock.uptimeMillis(); }
            @Override public void post(Runnable action, long delayMs) { main.postDelayed(action, delayMs); }
            @Override public void cancel(Runnable action) { main.removeCallbacks(action); }
        }, this::queryAsync, changed);
    }

    String current() {
        return monitor.current();
    }

    void setMeasuring(boolean enabled) {
        monitor.setMeasuring(enabled);
    }

    String diagnosticSummary() {
        return monitor.diagnosticSummary();
    }

    void updateState(boolean enabled, boolean hasWhitelist, boolean interactive) {
        boolean needed = ForegroundMonitor.shouldTrack(enabled, hasWhitelist, interactive);
        if (!enabled || !hasWhitelist) monitor.forgetCurrent();
        if (needed == tracking) return;
        tracking = needed;
        if (needed && !registrationAttempted) {
            registrationAttempted = true;
            tryRegisterTaskStackListener();
        }
        if (!needed) {
            main.removeCallbacks(taskChanged);
            eventQueued.set(false);
        }
        monitor.setActive(needed);
    }

    private void dispatchTaskChanged() {
        eventQueued.set(false);
        monitor.taskChanged();
    }

    private void queryAsync(Consumer<String> result) {
        try {
            IO.execute(() -> {
                String pkg = "";
                try {
                    pkg = topPackage();
                } catch (RuntimeException ignored) {
                }
                String resolved = pkg;
                main.post(() -> result.accept(resolved));
            });
        } catch (RejectedExecutionException ignored) {
            result.accept("");
        }
    }

    private String topPackage() {
        String pkg = fromActivityTaskManager();
        if (!pkg.isEmpty()) {
            return pkg;
        }
        pkg = fromActivityManager();
        if (!pkg.isEmpty()) {
            return pkg;
        }
        if (reportedEmpty.compareAndSet(false, true)) {
            Log.w("CONF foreground unresolved (whitelist will not work)");
        }
        return "";
    }

    private String fromActivityTaskManager() {
        Object service = atmService();
        if (service == null) {
            return "";
        }

        for (Method m : focusedMethods(service)) {
            try {
                Object info = m.invoke(service);
                String p = packageOf(info);
                if (!p.isEmpty()) {
                    return p;
                }
            } catch (Throwable ignored) {

            }
        }

        for (Method m : taskMethods(service)) {
            try {
                Object tasks = m.invoke(service, defaultArgs(m.getParameterTypes()));
                String p = firstPackageIn(tasks);
                if (!p.isEmpty()) {
                    return p;
                }
            } catch (Throwable ignored) {
            }
        }
        for (Method method : rootTaskMethods(service)) {
            try {
                Object list = method.invoke(service, defaultArgs(method.getParameterTypes()));
                String p = firstPackageIn(list);
                if (!p.isEmpty()) {
                    return p;
                }
            } catch (Throwable ignored) {

            }
        }
        return "";
    }

    private String fromActivityManager() {
        try {
            ActivityManager am = (ActivityManager) context.getSystemService(Context.ACTIVITY_SERVICE);
            if (am == null) {
                return "";
            }
            List<ActivityManager.RunningTaskInfo> tasks = am.getRunningTasks(1);
            if (tasks != null && !tasks.isEmpty()) {
                String p = packageOf(tasks.get(0));
                if (!p.isEmpty()) {
                    return p;
                }
            }
        } catch (Throwable ignored) {

        }
        return "";
    }

    private static Object atmService() {
        Object cached = atmServiceCache;
        if (cached != null) {
            return cached;
        }
        for (String cls : new String[]{
                "android.app.ActivityTaskManager", "android.app.ActivityManager"}) {
            try {
                Class<?> c = Class.forName(cls);
                Object svc = c.getMethod("getService").invoke(null);
                if (svc != null) {
                    atmServiceCache = svc;
                    return svc;
                }
            } catch (Throwable ignored) {

            }
        }
        return null;
    }

    private static volatile Method[] focusedMethodsCache;

    private static Method[] focusedMethods(Object service) {
        Method[] cached = focusedMethodsCache;
        if (cached != null) {
            return cached;
        }
        List<Method> found = new java.util.ArrayList<>(2);
        for (Method m : service.getClass().getMethods()) {
            String n = m.getName();
            if ("getFocusedRootTaskInfo".equals(n) || "getFocusedTaskInfo".equals(n)) {
                found.add(m);
            }
        }
        Method[] arr = found.toArray(new Method[0]);
        focusedMethodsCache = arr;
        return arr;
    }

    private static Method[] taskMethodsCache;

    private static Method[] taskMethods(Object service) {
        Method[] cached = taskMethodsCache;
        if (cached != null) {
            return cached;
        }
        List<Method> found = new java.util.ArrayList<>(4);
        for (Method m : service.getClass().getMethods()) {
            if ("getTasks".equals(m.getName())) {
                found.add(m);
            }
        }
        Method[] arr = found.toArray(new Method[0]);
        taskMethodsCache = arr;
        return arr;
    }

    private static Method[] rootTaskMethodsCache;

    private static Method[] rootTaskMethods(Object service) {
        Method[] cached = rootTaskMethodsCache;
        if (cached != null) {
            return cached;
        }
        List<Method> found = new java.util.ArrayList<>(2);
        for (Method m : service.getClass().getMethods()) {
            String n = m.getName();
            if ("getAllRootTaskInfos".equals(n) || "getAllRootTaskInfosOnDisplay".equals(n)) {
                found.add(m);
            }
        }
        Method[] arr = found.toArray(new Method[0]);
        rootTaskMethodsCache = arr;
        return arr;
    }

    private static volatile Object atmServiceCache;

    private static Object[] defaultArgs(Class<?>[] types) {
        Object[] args = new Object[types.length];
        for (int i = 0; i < types.length; i++) {
            Class<?> t = types[i];
            if (t == int.class) {
                args[i] = i == 0 ? 1 : 0;
            } else if (t == boolean.class) {
                args[i] = false;
            } else if (t == long.class) {
                args[i] = 0L;
            } else {
                args[i] = null;
            }
        }
        return args;
    }

    private static String firstPackageIn(Object tasks) {
        if (!(tasks instanceof List)) {
            return "";
        }
        List<?> list = (List<?>) tasks;
        for (Object info : list) {
            String p = packageOf(info);
            if (!p.isEmpty()) {
                return p;
            }
        }
        return "";
    }

    private static String packageOf(Object info) {
        if (info == null) {
            return "";
        }
        for (String f : new String[]{"topActivity", "baseActivity", "realActivity"}) {
            try {
                Field field = info.getClass().getField(f);
                Object v = field.get(info);
                if (v instanceof ComponentName) {
                    String p = ((ComponentName) v).getPackageName();
                    if (p != null && !p.isEmpty()) {
                        return p;
                    }
                }
            } catch (Throwable ignored) {

            }
        }
        for (String m : new String[]{"getTopActivity", "getBaseActivity"}) {
            try {
                Object v = info.getClass().getMethod(m).invoke(info);
                if (v instanceof ComponentName) {
                    String p = ((ComponentName) v).getPackageName();
                    if (p != null && !p.isEmpty()) {
                        return p;
                    }
                }
            } catch (Throwable ignored) {

            }
        }
        return "";
    }

    private void tryRegisterTaskStackListener() {
        try {
            // SystemUI owns the real Binder listener; this proxy is only a local subscriber.
            ClassLoader loader = context.getClassLoader();
            String prefix = "com.android.systemui.shared.system.";
            Class<?> listeners = Class.forName(prefix + "TaskStackChangeListeners", false, loader);
            Class<?> listener = Class.forName(prefix + "TaskStackChangeListener", false, loader);
            Object registry = listeners.getMethod("getInstance").invoke(null);
            Object proxy = Proxy.newProxyInstance(loader, new Class<?>[]{listener}, (self, method, args) -> {
                switch (method.getName()) {
                    case "equals": return self == args[0];
                    case "hashCode": return System.identityHashCode(self);
                    case "toString": return "PoemForegroundListener";
                    case "onTaskStackChanged", "onTaskMovedToFront", "onTaskFocusChanged", "onActivityFocusChanged":
                        if (tracking && eventQueued.compareAndSet(false, true)) main.post(taskChanged);
                        break;
                    default: break;
                }
                return null;
            });
            listeners.getMethod("registerTaskStackListener", listener).invoke(registry, proxy);
        } catch (ReflectiveOperationException | RuntimeException | LinkageError ignored) {
            Log.diag("CONF task listener unavailable; polling fallback");
        }
    }
}
