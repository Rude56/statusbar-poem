package io.github.rude56.poemstatus;

import android.content.BroadcastReceiver;
import android.content.ComponentCallbacks;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.res.Configuration;
import android.database.ContentObserver;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.os.PowerManager;
import android.view.Display;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;

import java.lang.ref.WeakReference;
import java.util.List;

final class SystemUiController {
    private static final long FALLBACK_POLL_MS = 2000L;
    private static final long IDLE_POLL_MS = 30000L;
    private static final long STAT_LOG_INTERVAL_MS = 60000L;
    private static final long HEARTBEAT_MS = 8000L;
    private static final long IDLE_HEARTBEAT_MS = 30000L;
    private static final long CONFIG_RETRY_BASE_MS = 8000L;
    private static final long CONFIG_RETRY_MAX_MS = 60000L;

    private static SystemUiController instance;

    private final ModuleMain module;
    private StatusBarWindows.Match windowMatch;
    private boolean windowsExhausted;
    private boolean tintHookReady, appearanceHookReady;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final PoemEngine engine;
    private final PlaybackStatusReporter playbackStatus = new PlaybackStatusReporter(
            LogExportChannel.source(handler.getLooper(), this::diagnosticCounters));
    private final TintState tint = new TintState();
    private final ColorSampler colorSampler = new ColorSampler(tint);
    private final PoemRuntime runtime = new PoemRuntime(colorSampler::colorForDraw);
    private final FeatureGuard guard = new FeatureGuard();
    private final FeatureGuard selectiveGuard = new FeatureGuard();
    private final StatusIconScanner iconScanner = new StatusIconScanner();
    private List<String> lastIconInventory;
    private org.json.JSONObject iconChoices = IconOcclusion.read("");
    private StatusIconScanner.Scan iconScan;
    private long nextIconScanAt;
    private boolean lastIconScanLocked;
    private WeakReference<View> iconLayoutWatch = new WeakReference<>(null);
    /** 布局事件触发的重扫最小间隔：解锁动画等布局风暴期间最多每 300ms 扫一次。 */
    private static final long ICON_LAYOUT_DEBOUNCE_MS = 300L;
    private final View.OnLayoutChangeListener iconLayoutListener =
            (v, l, t, r, b, ol, ot, or, ob) -> {
                // 布局风暴（解锁动画等）会高频触发；只把可扫时刻提前到最多 300ms 后，
                // 到期 tick 由 refreshIconInventory 的节流分支补排，不依赖心跳。
                long earliest = SystemClock.uptimeMillis() + ICON_LAYOUT_DEBOUNCE_MS;
                if (nextIconScanAt > earliest) nextIconScanAt = earliest;
                markDirty();
            };
    private WeakReference<View> statusRef = new WeakReference<>(null);
    private WeakReference<View> lockRef = new WeakReference<>(null);
    private Context context;
    private ForegroundTracker foreground;
    private PoemConfig config = new PoemConfig();
    private List<PoemItem> enabledPoems = List.of();
    private final ScreenState screen = new ScreenState(new ScreenState.SystemProbes(() -> context));
    private ClassLoader bootClassLoader;
    private String lastHolesJson = null;
    private int lastHoleBarHeight = -1;
    private long nextTickAt = Long.MAX_VALUE;
    private long tickBackoffUntil;
    private long lastStatLogAt;
    private String lastClippedRoot;
    private int lastStatusBarWidth;
    private int lastStatusBarHeight;
    private boolean hostConfigurationChanged;
    private PlaybackTrace playbackTrace;

    private static final long PILL_SAMPLE_INTERVAL_MS = 2_000L;
    private String lastPillSample = "";
    private String lastPillWindowSample = "";
    private String lastPillNodeSample = "";
    private String lastPillPixSample = "";
    private String lastPillStateSample = "";
    private WeakReference<Object> dynamicBarRef = new WeakReference<>(null);
    private final Runnable pillSampleRunnable = new Runnable() {
        @Override public void run() {
            View bar = statusRef.get();
            if (bar == null || !Log.debug()) return;
            String line = PillProbe.sampleChipBounds(bar);
            if (!line.equals(lastPillSample)) {
                lastPillSample = line;
                Log.diag(line);
            }
            String win = PillProbe.sampleWindowRoots();
            if (!win.equals(lastPillWindowSample)) {
                lastPillWindowSample = win;
                Log.diag(win);
            }
            String nodes = PillProbe.sampleComposeNodes(bar);
            if (!nodes.equals(lastPillNodeSample)) {
                lastPillNodeSample = nodes;
                Log.diag(nodes);
            }
            String pix = PillProbe.samplePixels(bar);
            if (!pix.equals(lastPillPixSample)) {
                lastPillPixSample = pix;
                Log.diag(pix);
            }
            String st = PillProbe.stateOf(dynamicBarRef.get());
            if (!st.equals(lastPillStateSample)) {
                lastPillStateSample = st;
                Log.diag(st);
            }
            handler.postDelayed(this, PILL_SAMPLE_INTERVAL_MS);
        }
    };

    private void syncPillSampling() {
        handler.removeCallbacks(pillSampleRunnable);
        if (Log.debug() && windowsExhausted == false && statusRef.get() != null) {
            handler.postDelayed(pillSampleRunnable, PILL_SAMPLE_INTERVAL_MS);
        }
    }
    // Independent of drawing and foreground-app polling (the pause list may be empty).
    private final Runnable layerSizeSample = new Runnable() {
        @Override public void run() {
            if (playbackTrace == null || !runtime.isRunning() || !screen.interactive()) return;
            runtime.sampleLayerSize(playbackTrace.layerSize);
            colorSampler.logDrawnColor();
            handler.postDelayed(this, 1_000L);
        }
    };

    private void syncLayerSizeSample() {
        handler.removeCallbacks(layerSizeSample);
        if (playbackTrace != null && runtime.isRunning()) handler.post(layerSizeSample);
    }

    private final Runnable tickRunnable = new Runnable() {
        @Override
        public void run() {
            nextTickAt = Long.MAX_VALUE;
            tick();
        }
    };

    private final Runnable clockRunnable = this::markDirty;

    private final BroadcastReceiver screenReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            String a = intent == null ? null : intent.getAction();
            boolean known = Intent.ACTION_SCREEN_OFF.equals(a)
                    || Intent.ACTION_SCREEN_ON.equals(a)
                    || Intent.ACTION_USER_PRESENT.equals(a);
            if (!known) {
                return;
            }
            // 广播只负责触发重算：状态本身只由 ScreenState 从系统提供方读取。
            screen.refreshInteractive();
            refreshLockscreenState();
            noteScreenForRecording();
            if (!screen.interactive()) engine.pause("screen-off");

            scheduleHeartbeat();

            syncForegroundPolling();
            markDirty();
        }
    };

    private final ComponentCallbacks configCallbacks = new ComponentCallbacks() {
        @Override
        public void onConfigurationChanged(Configuration newConfig) {
            hostConfigurationChanged = true;
            markDirty();
        }

        @Override
        public void onLowMemory() {

        }
    };

    /** 保存引用以便 onWindowsExhausted 统一注销；匿名对象无法注销。 */
    private final ContentObserver configObserver = new ContentObserver(handler) {
        @Override
        public void onChange(boolean selfChange) {
            if (windowsExhausted) return;
            configDirty = true;
            configFetchFailures = 0;
            markDirty();
        }
    };

    private SystemUiController(ModuleMain module) {
        this.module = module;
        Log.attachDelivery(new LogDelivery(new LogDelivery.Timer() {
            public void post(Runnable job, long ms) { handler.postDelayed(job, ms); }
            public void cancel(Runnable job) { handler.removeCallbacks(job); }
        }, () -> LogSink.flushIfDebug(diagnosticCounters())),
                () -> "window=" + (windowMatch == null ? "unknown" : windowMatch.describe())
                        + " configWatch=" + (configObserverFailed ? "poll" : "observer")
                        + " tintHook=" + tintHookReady + " appearanceHook=" + appearanceHookReady);

        guard.setReporter(Log::w);
        selectiveGuard.setReporter(Log::w);
        engine = new PoemEngine(new EngineHost(), SystemClock::uptimeMillis);
    }

    static synchronized void install(ModuleMain module, ClassLoader classLoader) {
        if (instance != null) {
            return;
        }
        instance = new SystemUiController(module);
        SystemUiController controller = instance;
        if (Looper.myLooper() == controller.handler.getLooper()) controller.hook(classLoader);
        else controller.handler.post(() -> controller.hook(classLoader));
    }

    private void after(java.lang.reflect.Method method,
                       java.util.function.BiConsumer<Object, Object> callback) {
        boolean hasArgs = method.getParameterCount() != 0;
        module.hook(method).intercept(chain -> {
            Object result = chain.proceed();
            try {
                callback.accept(chain.getThisObject(), hasArgs ? chain.getArg(0) : null);
            } catch (Throwable t) {
                Log.w("POEM hook callback failed: " + t.getClass().getSimpleName());
            }
            return result;
        });
    }

    private void hook(ClassLoader cl) {
        bootClassLoader = cl;
        if (!new StatusBarWindowHooks(handler).install(module, cl, (match, view) -> {
            onStatusBarAttached(view);
            windowMatch = match;
        }, this::onWindowUnbound, this::onWindowsExhausted)) return;
        hookLockWindow(cl);
        Log.diag(new PillProbe(bootClassLoader).run().describe());
        hookDynamicBar(cl);
        for (String line : PillProbe.inventoryAxDynamicBar(bootClassLoader)) Log.diag(line);
        hookStatusBarTint(cl);
    }

    private void hookDynamicBar(ClassLoader cl) {
        try {
            Class<?> cls = Reflect.findClass("com.android.systemui.axdynamicbar.ui.AxDynamicBarManager", cl);
            if (cls == null) return;
            java.lang.reflect.Method m = Reflect.findMethod(cls, "start");
            if (m == null) {
                Log.diag("PILL-STATE hook=missing-start");
                return;
            }
            module.hook(m).intercept(chain -> {
                Object result = chain.proceed();
                try {
                    dynamicBarRef = new WeakReference<>(chain.getThisObject());
                    handler.post(this::markDirty);
                    Log.diag("PILL-STATE hook=on");
                } catch (Throwable ignored) {
                }
                return result;
            });
        } catch (Throwable t) {
            Log.w("POEM dynamic bar hook failed: " + t.getClass().getSimpleName());
        }
    }

    private void onWindowUnbound() {
        statusRef.clear();
        windowMatch = null;
        SelectiveClip.clear();
        clearIconScan();
        if (!screen.locked() || config.lockscreenPause) engine.pause("view-unavailable");
        markDirty();
    }

    private void onWindowsExhausted() {
        windowsExhausted = true;
        windowMatch = null;
        statusRef.clear();
        SelectiveClip.clear();
        clearIconScan();
        handler.removeCallbacks(tickRunnable);
        handler.removeCallbacks(heartbeatRunnable);
        handler.removeCallbacks(layerSizeSample);
        handler.removeCallbacks(pillSampleRunnable);
        engine.stop("view-unavailable");
        if (foreground != null) foreground.updateState(false, false, false);
        unregisterConfigListeners();
        android.util.Log.w(FeatureAudit.TAG, "未找到可监听的状态栏窗口，保留原生状态栏");
        handler.post(() -> playbackStatus.windowUnavailable(FullscreenWatcher.context()));
    }

    /** 模块已判定不可用：接收器/回调/观察者全部注销，不再触发无用的 markDirty。 */
    private void unregisterConfigListeners() {
        if (context == null) return;
        try {
            context.unregisterReceiver(screenReceiver);
        } catch (RuntimeException ignored) {
        }
        try {
            context.unregisterComponentCallbacks(configCallbacks);
        } catch (RuntimeException ignored) {
        }
        try {
            context.getContentResolver().unregisterContentObserver(configObserver);
        } catch (RuntimeException ignored) {
        }
    }

    private void hookLockWindow(ClassLoader cl) {
        for (final String name : new String[]{
                "com.android.systemui.shade.NotificationShadeWindowView",
                "com.android.systemui.statusbar.phone.NotificationShadeWindowView",
                "com.android.keyguard.KeyguardRootView"}) {
            try {
                Class<?> cls = Reflect.findClass(name, cl);
                if (cls == null) {
                    continue;
                }
                java.lang.reflect.Method m = Reflect.findMethod(cls, "onAttachedToWindow");
                if (m == null) {
                    continue;
                }
                after(m, (receiver, firstArg) -> {
                    try {
                        View v = (View) receiver;
                        lockRef = new WeakReference<>(v);
                        markDirty();
                    } catch (Throwable ignored) {

                    }
                });
                Log.diag("POEM lock hook=" + name);
                // 三个候选都挂：类存在但该 ROM 实际不用第一个时，
                // 后 attach 的实例会覆盖 lockRef，锁屏挂载仍能找到宿主。
            } catch (Throwable t) {
                Log.w("POEM lock hook failed: " + t.getClass().getSimpleName());
            }
        }
    }

    private View activeHost() {
        return screen.locked() && !config.lockscreenPause ? lockedHost() : statusRef.get();
    }

    /** 锁屏且未开启锁屏暂停时返回锁屏挂载容器，否则 null。 */
    private View lockedHost() {
        if (!screen.locked() || config.lockscreenPause) {
            return null;
        }
        View lock = lockRef.get();
        if (lock == null || !lock.isShown() || !lock.isAttachedToWindow()) {
            lock = findLockMountHost();
            lockRef = new WeakReference<>(lock);
        }
        return lock != null && lock.isShown() && lock.isAttachedToWindow() ? lock : null;
    }

        private final LockHostFinder lockHost = new LockHostFinder(
            () -> statusRef.get(), () -> lockRef.get(), () -> runtime.overlayView());

    private View lockOccludeRoot(View lock) {
        return lockHost.lockOccludeRoot(lock);
    }

    private View findLockMountHost() {
        return lockHost.findLockMountHost();
    }

    private void hookStatusBarTint(ClassLoader cl) {
        hookAppearanceRegions(cl);
        hookContentRootDraw(cl);
        hookBatteryBinder(cl);
        ComposeBatteryClip composeBattery = ComposeBatteryClip.install(module, cl);
        if (composeBattery == null) {
            // 反射链对 Compose 版本敏感；失败要让排障能看到，而不是静默降级。
            Log.diag("POEM compose battery clip unavailable");
        }
        iconScanner.setComposeBattery(composeBattery);
        SelectiveClip.setComposeBatteryAdapter(composeBattery);
        try {
            Class<?> cls = Reflect.findClass(
                    "com.android.systemui.statusbar.phone.DarkIconDispatcherImpl", cl);
            if (cls == null) {
                Log.w("POEM tint hook: DarkIconDispatcherImpl not found");
                return;
            }
            java.lang.reflect.Method applyIconTint = Reflect.findMethod(cls, "applyIconTint");
            if (applyIconTint == null) {
                Log.w("POEM tint hook: applyIconTint not found");
                return;
            }
            var iconTintField = Reflect.byReceiver(cls, type -> Reflect.findField(type, "mIconTint"));
            after(applyIconTint, (receiver, unused) -> {
                // 锁屏时 DarkIconDispatcher 推的是桌面值，不适用。
                if (screen.locked()) return;
                java.lang.reflect.Field color = iconTintField.apply(receiver);
                if (color == null) return;
                try {
                    if (color.getType() == int.class) tint.set(color.getInt(receiver));
                    else if (color.get(receiver) instanceof Integer value) tint.set(value);
                } catch (IllegalAccessException ignored) { /* appearance remains available */ }
            });
            tintHookReady = true;
            Log.diag("POEM tint hook=on");
        } catch (Throwable t) {
            Log.w("POEM tint hook failed: " + t.getClass().getSimpleName());
        }
    }

    private final java.util.Set<Class<?>> hookedClasses = new java.util.HashSet<>();

    private void hookContentRootDraw(ClassLoader cl) {
        HolePuncher.setRootHook(this::hookChainFor);
    }

    private void hookBatteryBinder(ClassLoader cl) {
        try {
            Class<?> binder = Class.forName("com.android.systemui.statusbar.pipeline.battery.ui.binder.UnifiedBatteryViewBinder", false, cl);
            Class<?> compose = Class.forName("androidx.compose.ui.platform.ComposeView", false, cl);
            Class<?> factory = Class.forName("com.android.systemui.statusbar.pipeline.battery.ui.viewmodel.BatteryViewModel$Factory", false, cl);
            Class<?> flow = Class.forName("kotlinx.coroutines.flow.Flow", false, cl);
            var method = binder.getDeclaredMethod("bind", compose, factory, flow);
            module.hook(method).intercept(chain -> {
                Object result = chain.proceed();
                if (chain.getArg(0) instanceof View view) {
                    handler.post(() -> {
                        iconScanner.markBattery(view);
                        nextIconScanAt = 0;
                        markDirty();
                    });
                }
                return result;
            });
        } catch (Throwable t) {
            // 旧 ROM 用普通 View 电池走不到这里；留一条诊断区分「没有 Compose 电池」和「签名变了」。
            Log.diag("POEM battery binder hook unavailable: " + t.getClass().getSimpleName());
        }
    }

    private final java.util.Map<java.lang.reflect.Method, Boolean> selectiveDrawHooks = new java.util.HashMap<>();

    private boolean hookIconDraw(View view) {
        String entry = view instanceof ViewGroup ? "dispatchDraw" : "onDraw";
        for (Class<?> owner = view.getClass(); owner != null && owner != View.class;
             owner = owner.getSuperclass()) {
            try {
                var method = owner.getDeclaredMethod(entry, android.graphics.Canvas.class);
                if ("dispatchDraw".equals(entry)) {
                    hookDrawClass(owner);
                    return hookedClasses.contains(owner);
                }
                return selectiveDrawHooks.computeIfAbsent(method, m ->
                        hookDrawMethod(m.getDeclaringClass(), m, entry));
            } catch (NoSuchMethodException ignored) {
                // The draw implementation may be inherited (e.g. a TextView clock).
            } catch (RuntimeException | LinkageError ignored) {
                return false;
            }
        }
        return false;
    }

    private void hookChainFor(View v) {
        Class<?> c = v.getClass();
        while (c != null && c != Object.class) {
            if (hasOwnDispatchDraw(c)) {
                if (isBaseFrameworkClass(c)) {
                    // 挖洞根本身是框架基类时，只能拦到全进程共用的 ViewGroup.dispatchDraw——
                    // 不挂就挖不了洞。无关实例由拦截体首行的实例判断立即放行；
                    // 实测该机型就是这条路径。告警只在首次挂上该类时打一次。
                    if (!hookedClasses.contains(c)) {
                        Log.w("POEM hole hook 打在全进程基类 " + c.getName()
                                + "（挖洞根=" + v.getClass().getSimpleName()
                                + "，换机型若卡顿先查此处）");
                    }
                }
                hookDrawClass(c);
                return;
            }
            c = c.getSuperclass();
        }
    }

    /** 框架基类：挂它们的 dispatchDraw 会影响全进程所有同类 View。 */
    private static boolean isBaseFrameworkClass(Class<?> c) {
        if (c == null) {
            return true;
        }
        String name = c.getName();
        if (name == null) {
            return true;
        }
        return "android.view.ViewGroup".equals(name)
                || "android.view.View".equals(name)
                || "android.widget.FrameLayout".equals(name)
                || "android.widget.LinearLayout".equals(name)
                || "android.widget.RelativeLayout".equals(name)
                || "android.widget.ScrollView".equals(name);
    }

    private static boolean hasOwnDispatchDraw(Class<?> c) {
        try {
            for (java.lang.reflect.Method m : c.getDeclaredMethods()) {
                if (!"dispatchDraw".equals(m.getName())) {
                    continue;
                }
                Class<?>[] ps = m.getParameterTypes();
                if (ps.length == 1 && ps[0] == android.graphics.Canvas.class) {
                    return true;
                }
            }
        } catch (Throwable ignored) {

        }
        return false;
    }

    private void hookDrawClass(Class<?> owner) {
        if (!hookedClasses.add(owner)) {
            return;
        }
        java.lang.reflect.Method target = null;
        for (java.lang.reflect.Method m : owner.getDeclaredMethods()) {
            if (!"dispatchDraw".equals(m.getName())) {
                continue;
            }
            Class<?>[] ps = m.getParameterTypes();
            if (ps.length == 1 && ps[0] == android.graphics.Canvas.class) {
                target = m;
                break;
            }
        }
        if (target == null) {
            hookedClasses.remove(owner);
            return;
        }
        if (!hookDrawMethod(owner, target, "dispatchDraw")) {
            hookedClasses.remove(owner);
        }
    }

    /** 给绘制入口挂 clipOutRect：进入前挖洞、退出前恢复，只对挖洞根/裁剪目标实例生效。 */
    private boolean hookDrawMethod(Class<?> owner, java.lang.reflect.Method method, String what) {
        try {
            module.hook(method).intercept(chain -> {
                Object receiver = chain.getThisObject();
                if (!(receiver instanceof View view)
                        || !(chain.getArg(0) instanceof android.graphics.Canvas canvas)) {
                    return chain.proceed();
                }
                boolean selective = SelectiveClip.isTarget(view);
                boolean legacy = !selective && HolePuncher.isRootFast(view);
                if (!selective && !legacy) {
                    return chain.proceed();
                }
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
            Log.diag("POEM hole hook=" + what + " on " + owner.getName());
            return true;
        } catch (Throwable t) {
            Log.w("POEM hole hook " + what + " on " + owner.getSimpleName()
                    + " failed: " + t.getClass().getSimpleName());
            return false;
        }
    }

    private void hookAppearanceRegions(ClassLoader cl) {
        try {
            Class<?> cls = Reflect.findClass(
                    "com.android.systemui.statusbar.phone.LightBarControllerImpl", cl);
            if (cls == null) {
                Log.w("POEM appearance hook: LightBarControllerImpl not found");
                return;
            }
            java.lang.reflect.Method m = Reflect.findMethod(cls, "onStatusBarAppearanceChanged",
                    "com.android.internal.view.AppearanceRegion[]",
                    boolean.class.getName(), boolean.class.getName(), boolean.class.getName());
            if (m == null) {

                m = Reflect.findMethodLoose(cls, "onStatusBarAppearanceChanged", 4, true);
            }
            if (m == null) {
                Log.w("POEM appearance hook: onStatusBarAppearanceChanged not found");
                return;
            }
            Class<?> regionType = m.getParameterTypes()[0].getComponentType();
            var appearanceGetter = Reflect.byReceiver(regionType, type -> Reflect.noArgMethod(type, "getAppearance"));
            after(m, (receiver, firstArg) -> {
                // 锁屏时 LightBarController 不推 appearance，任何收到的都是桌面值。
                if (screen.locked()) return;
                if (!(firstArg instanceof Object[] regions)) return;
                boolean valid = false;
                int flags = 0;
                for (Object region : regions) {
                    if (region == null) continue;
                    java.lang.reflect.Method getter = appearanceGetter.apply(region);
                    if (getter == null) continue;
                    try {
                        if (getter.invoke(region, (Object[]) null) instanceof Integer value) {
                            flags |= value;
                            valid = true;
                            if ((flags & TintState.APPEARANCE_LIGHT_STATUS_BARS) != 0) break;
                        }
                    } catch (ReflectiveOperationException ignored) { /* skip an unreadable region */ }
                }
                if (valid) tint.setAppearance(flags);
            });
            appearanceHookReady = true;
            Log.diag("POEM appearance hook=on");
        } catch (Throwable t) {
            Log.w("POEM appearance hook failed: " + t.getClass().getSimpleName());
        }
    }

    private void onStatusBarAttached(View window) {

        statusRef = new WeakReference<>(window);
        nextIconScanAt = 0;
        Context ctx = window.getContext();
        boolean first = context == null;
        context = ctx;
        LogSink.init(ctx);
        FullscreenWatcher.init(ctx);
        Log.diag("POEM view=" + window.getClass().getSimpleName() + " "
                + window.getWidth() + "x" + window.getHeight());
        if (first) {
            registerScreenReceiver();
            registerForegroundTracker();
            registerConfigCallbacks();
            registerConfigObserver();
        }

        syncPillSampling();
        scheduleHeartbeat();
        markDirty();
    }

    private void registerConfigObserver() {
        try {
            Uri uri = Uri.parse("content://" + FeatureAudit.PROVIDER_AUTHORITY + "/config");
            context.getContentResolver().registerContentObserver(uri, true, configObserver);
            configObserverFailed = false;
        } catch (RuntimeException t) {
            Log.diag("CONF push=off fallback=poll");
        }
    }

    private void maybeReloadConfig() {
        if (context == null || configFetchInFlight || !screen.interactive()) {
            return;
        }
        long now = SystemClock.elapsedRealtime();
        long sinceAttempt = now - lastConfigAttempt;
        if (configFetchFailures > 0 && sinceAttempt < configRetryDelayMs(configFetchFailures)) {
            return;
        }
        long interval = configObserverFailed || FeatureAudit.SELF_PACKAGE.equals(foregroundPackage())
                ? FALLBACK_POLL_MS : IDLE_POLL_MS;
        if (configReady && !configDirty && sinceAttempt < interval) {
            return;
        }
        lastConfigAttempt = now;
        configDirty = false;
        configFetchInFlight = true;
        ConfigFetcher.fetchAsync(context, lastConfigDigest, result -> {
            configFetchInFlight = false;
            if (windowsExhausted) return;
            if (result == null) {
                if (Log.debug() && configFetchFailures == 0) Log.w("CONF read-failed; keeping last valid settings");
                configFetchFailures = Math.min(configFetchFailures + 1, 4);
                configDirty = true;
                return;
            }
            if (Log.debug() && configFetchFailures > 0) Log.diag("CONF read-recovered");
            configFetchFailures = 0;
            ConfigSnapshot snapshot = result.snapshot();
            if (snapshot != null) {
                applyConfig(snapshot);
                lastConfigDigest = snapshot.digest();
            }
            // Restore the live status if the settings app process was recreated.
            playbackStatus.report(context, engine.state());
            playbackStatus.reportIcons(context, lastIconInventory);
            if (configDirty) {
                markDirty();
            }
        });
    }

    static long configRetryDelayMs(int failures) {
        if (failures <= 0) {
            return 0L;
        }
        int shift = Math.min(failures - 1, 3);
        return Math.min(CONFIG_RETRY_BASE_MS << shift, CONFIG_RETRY_MAX_MS);
    }

    private void applyConfig(ConfigSnapshot snapshot) {
        PoemConfig parsed = snapshot.config();
        if (Log.debug() && (!parsed.debugLog || !Log.recording().equals(parsed.debugSession))) {
            if (foreground != null) Log.diag(foreground.diagnosticSummary());
            Log.diag(frameDiagnostic());
        }
        if (Log.setRecording(parsed.debugLog, parsed.debugSession)) {
            if (foreground != null) foreground.setMeasuring(Log.debug());
            playbackTrace = Log.debug() ? new PlaybackTrace(Log::diag) : null;
            syncLayerSizeSample();
            if (playbackTrace != null) {
                lastClippedRoot = null;
                colorSampler.resetDiagnostics();
                runtime.resetStats();
                lastStatLogAt = System.currentTimeMillis();
                playbackTrace.initial(engine.state(), engine.lastPauseReason(), runtime.diagnosticProgressPercent());
            }
            // 录制开始时记录一次，便于把胶囊状态和同一份原始日志对齐。
            Log.diag(new PillProbe(bootClassLoader).run().describe());
            for (String probeLine : PillProbe.inventoryAxDynamicBar(bootClassLoader)) Log.diag(probeLine);
            View treeBar = statusRef.get();
            if (treeBar != null) for (String treeLine : PillProbe.treeOf(treeBar)) Log.diag(treeLine);
        }
        enabledPoems = snapshot.enabledPoems();
        config = parsed;
        org.json.JSONObject choices = IconOcclusion.tryRead(parsed.iconOcclusion);
        if (choices != null) {
            iconChoices = choices;
        } else {
            // 损坏的图标选择集回默认会让状态图标重新被诗句盖住；保留上次有效值并留痕。
            Log.w("POEM icon choices invalid; keeping previous selection");
        }
        engine.configure(parsed, enabledPoems);
        runtime.updateMotion(parsed.speedPx, parsed.bobEnabled);
        configReady = true;
        if (Log.debug()) Log.diag("CONF apply ver=" + parsed.configRevision
                + " enabled=" + parsed.enabled
                + " poems=" + enabledPoems.size()
                + " speed=" + parsed.speedPx
                + " clock=" + parsed.clockSeconds
                + " lockPause=" + parsed.lockscreenPause
                + " debug=" + parsed.debugLog);
        Log.requestFlush();
        syncForegroundPolling();
        syncPillSampling();
        scheduleHeartbeat();
        markDirty();
    }

    private void registerConfigCallbacks() {
        try {
            context.registerComponentCallbacks(configCallbacks);
        } catch (Throwable t) {
            Log.w("POEM config callbacks failed: " + t.getClass().getSimpleName());
        }
    }

    private void registerForegroundTracker() {
        try {
            foreground = new ForegroundTracker(context, pkg -> {
                if (playbackTrace != null) playbackTrace.pauseApp(config.isWhitelisted(pkg));
                markDirty();
            });
            foreground.setMeasuring(playbackTrace != null);
            syncForegroundPolling();
        } catch (Throwable t) {
            Log.w("POEM foreground tracker failed: " + t.getClass().getSimpleName());
        }
    }

    private void syncForegroundPolling() {
        if (windowsExhausted) return;
        ForegroundTracker fg = foreground;
        if (fg != null) {
            fg.updateState(config.enabled, !config.whitelist.isEmpty(), screen.interactive());
            if (playbackTrace != null) playbackTrace.pauseApp(config.isWhitelisted(fg.current()));
        }
    }
    private String foregroundPackage() {
        return foreground == null ? "" : foreground.current();
    }

    private void registerScreenReceiver() {
        try {
            IntentFilter f = new IntentFilter();
            f.addAction(Intent.ACTION_SCREEN_OFF);
            f.addAction(Intent.ACTION_SCREEN_ON);
            f.addAction(Intent.ACTION_USER_PRESENT);
            context.registerReceiver(screenReceiver, f, Context.RECEIVER_NOT_EXPORTED);
            screen.refreshInteractive();
            refreshLockscreenState();
            registerKeyguardCallback();
        } catch (Throwable t) {
            Log.w("POEM screen receiver failed: " + t.getClass().getSimpleName());
        }
    }

    // 权限属于当前 SystemUI 进程，而非设置 App；没有权限时继续使用屏幕状态回调。
    @android.annotation.SuppressLint("MissingPermission")
    private void registerKeyguardCallback() {
        try {
            android.app.KeyguardManager km =
                    (android.app.KeyguardManager) context.getSystemService(Context.KEYGUARD_SERVICE);
            if (km == null || context.checkSelfPermission(android.Manifest.permission.SUBSCRIBE_TO_KEYGUARD_LOCKED_STATE)
                    != android.content.pm.PackageManager.PERMISSION_GRANTED) {
                return;
            }
            // 监听只负责触发重算：locked 的值由 ScreenState.refreshLocked 从系统读取。
            km.addKeyguardLockedStateListener(context.getMainExecutor(), locked -> {
                if (windowsExhausted) return;
                refreshLockscreenState();
                Log.diag("POEM keyguard resolve locked=" + locked);
                markDirty();
            });
            Log.diag("POEM keyguard listener=on");
        } catch (Throwable t) {

            Log.w("POEM keyguard listener failed: " + t.getClass().getSimpleName());
        }
    }

    private void markDirty() {
        scheduleTick(0L);
    }

    private void scheduleTick(long delayMs) {
        if (windowsExhausted) return;
        long runAt = Math.max(tickBackoffUntil, SystemClock.uptimeMillis() + delayMs);
        if (runAt >= nextTickAt) return;
        nextTickAt = runAt;
        handler.removeCallbacks(tickRunnable);
        handler.postAtTime(tickRunnable, runAt);
    }

    private final Runnable heartbeatRunnable = new Runnable() {
        @Override
        public void run() {
            markDirty();
            scheduleHeartbeat();
        }
    };

    private void scheduleHeartbeat() {
        if (windowsExhausted) return;
        handler.removeCallbacks(heartbeatRunnable);
        if (!screen.interactive()) {
            return;
        }
        final long interval;
        if (config.enabled || !configReady) {
            interval = HEARTBEAT_MS;
        } else {
            interval = IDLE_HEARTBEAT_MS;
        }
        handler.postDelayed(heartbeatRunnable, interval);
    }

    private boolean configReady;
    private boolean configDirty = true;
    private boolean configObserverFailed = true;
    private boolean configFetchInFlight;
    private int configFetchFailures;
    private long lastConfigAttempt;
    private byte[] lastConfigDigest;

    private void noteStatusBarVisibility(View container) {
        boolean shown = container.isShown();
        int windowVis = container.getWindowVisibility();
        int vis = container.getVisibility();
        if (shown == lastBarShown && windowVis == lastBarWindowVisibility && vis == lastBarVisibility) {
            return;
        }
        lastBarShown = shown;
        lastBarWindowVisibility = windowVis;
        lastBarVisibility = vis;
        Log.diag("CONF bar visible shown=" + shown
                + " windowVis=" + windowVis + " vis=" + vis);
    }

    private boolean lastBarShown = true;
    private int lastBarWindowVisibility = -1;
    private int lastBarVisibility = -1;

    private void tick() {
        try {
            tickInner();
        } catch (Throwable t) {
            tickBackoffUntil = SystemClock.uptimeMillis() + 1_000L;
            handler.removeCallbacks(tickRunnable);
            nextTickAt = Long.MAX_VALUE;
            scheduleTick(1_000L);
            engine.pause("tick-error");
            Log.w("POEM tick failed: " + t.getClass().getSimpleName());
        }
    }

    private void tickInner() {
        refreshScreenInteractive();
        refreshLockscreenState();
        noteScreenForRecording();
        maybeReloadConfig();
        refreshIconInventory();
        String primaryPause = screen.primaryPauseReason(config.enabled, config.lockscreenPause);
        if (primaryPause != null) {
            engine.tick(true, primaryPause);
            return;
        }
        View container = activeHost();
        boolean directionChanged = container != null && container.isAttachedToWindow()
                && screen.refreshOrientation(container.getResources().getConfiguration());
        String reason = pauseReason();
        if (reason != null) {
            engine.tick(true, reason);
            return;
        }
        if (container == null || !container.isAttachedToWindow() || !container.isShown()
                || container.getWidth() <= 0 || container.getHeight() <= 0) {
            engine.pause("view-unavailable");
            // With no bound window, its next attach event wakes playback.
            if (windowMatch != null || container != null) scheduleTick(250L);
            return;
        }
        runtime.setForceWindowMode(screen.locked());
        if (runtime.hostChanged(container)) {
            engine.pause("view-replaced");
            if (!runtime.setStatusContainer(container)) {
                scheduleTick(1_000L);
                return;
            }
        }
        updateGeometry(container, directionChanged);
        runtime.setOccludeHost(screen.locked() ? lockOccludeRoot(container) : container);
        refreshSelectiveTargets(container);
        noteStatusBarVisibility(container);
        refreshCutout(container);
        maybeLogStats();
        engine.tick(false, "");
        engine.onClockElapsed();
        if (engine.state() == PoemEngine.State.PAUSED
                && "view-unavailable".equals(engine.lastPauseReason())) {
            scheduleTick(1_000L);
        }
    }

    private String pauseReason() {
        boolean lockedNow = screen.locked();
        // 全屏 = 状态栏被藏 = 没地方放诗。判据用 SystemUI 自己窗口的
        // getCurrentWindowMetrics()（实测桌面/全屏/唤出全程跟随）；绝不能用
        // StatusBarWindowView 的 getRootWindowInsets()——它是 insets 提供方，
        // 读到恒 0 且一旦 false 不再更新，会把诗句永久卡死。锁屏不适用此判据。
        if (!lockedNow) {
            Boolean fullscreen = FullscreenWatcher.statusBarHidden();
            if (playbackTrace != null) playbackTrace.statusBarHidden(fullscreen);
            if (fullscreen != null && fullscreen) {
                return "fullscreen";
            }
        }
        if (screen.landscape() && config.landscapePause) {
            return "landscape";
        }
        String foregroundPackage = foregroundPackage();
        if (config.isWhitelisted(foregroundPackage)) {
            return "whitelist";
        }
        return null;
    }

    /** 扫描前的暂停把关：与 pauseReason 同源（另含禁用/熄屏/锁屏暂停），无 trace 副作用。 */
    private boolean iconScanPaused(boolean lockedNow) {
        if (screen.primaryPauseReason(config.enabled, config.lockscreenPause) != null) return true;
        if (!lockedNow) {
            Boolean fullscreen = FullscreenWatcher.statusBarHidden();
            if (fullscreen != null && fullscreen) return true;
        }
        if (screen.landscape() && config.landscapePause) return true;
        return config.isWhitelisted(foregroundPackage());
    }

    /** 只信 isInteractive()：按窗口可见性翻回 true 曾让熄屏期间继续跑动画。 */
    private void refreshScreenInteractive() {
        if (screen.refreshInteractive()) {
            syncForegroundPolling();
            scheduleHeartbeat();
        }
    }

    private void noteScreenForRecording() {
        if (playbackTrace != null) playbackTrace.screen(screen.interactive(), screen.locked());
    }

    private void refreshLockscreenState() {
        boolean wasLocked = screen.locked();
        if (screen.refreshLocked()) {
            // 锁屏时系统不推送 appearance/tint 事件，任何推送都是桌面值；兜底采样才是真实信号。
            tint.setLockedMode(screen.locked());
        }
    }

    private void updateGeometry(View container, boolean directionChanged) {
        int w = container.getWidth();
        int h = container.getHeight();
        boolean resized = w != lastStatusBarWidth || h != lastStatusBarHeight;
        if (resized || directionChanged || hostConfigurationChanged) {
            lastStatusBarWidth = w;
            lastStatusBarHeight = h;
            hostConfigurationChanged = false;
            runtime.requestGeometryLayout();
            if (directionChanged || resized) lastHolesJson = null;
        }
    }

    private void refreshIconInventory() {
        boolean lockedNow = screen.locked();
        if (lockedNow != lastIconScanLocked) {
            // 锁屏/解锁切换的是两棵不同的窗口树，旧目标必须整体作废。
            lastIconScanLocked = lockedNow;
            iconScan = null;
            lastIconInventory = null;
            nextIconScanAt = 0;
            SelectiveClip.clear();
        }
        if (iconScanPaused(lockedNow)) {
            // 暂停态不扫描不上报；顺带清残留裁剪，恢复播放后由本 tick 重扫接管。
            SelectiveClip.clear();
            runtime.setIconTunnels(List.of());
            iconScan = null;
            nextIconScanAt = 0;
            return;
        }
        View root = scanIconRoot(lockedNow);
        if (root == null || !root.isAttachedToWindow() || !root.isShown()
                || root.getWidth() <= 0 || root.getHeight() <= 0) {
            // 下拉通知栏、解锁动画、窗口重建的瞬间可能暂时不可见；保留状态但清目标，稍后重试。
            iconScan = null;
            nextIconScanAt = 0;
            scheduleTick(500L);
            return;
        }
        long now = SystemClock.uptimeMillis();
        if (now < nextIconScanAt) {
            // 补排到期 tick：被防抖推迟的扫描不能依赖下一次心跳。
            scheduleTick(nextIconScanAt - now);
            return;
        }
        nextIconScanAt = now + 1_500L;
        watchIconLayout(root);
        try {
            iconScan = iconScanner.scan(root, this::hookIconDraw);
            if (!iconScan.inventory().equals(lastIconInventory)) {
                lastIconInventory = iconScan.inventory();
                playbackStatus.reportIcons(context, lastIconInventory);
                if (Log.debug()) Log.diag("POEM icon scan " + lastIconInventory);
            }
        } catch (Throwable t) {
            iconScan = null;
            if (lastIconInventory != null) {
                lastIconInventory = null;
                playbackStatus.reportIcons(context, null);
            }
            if (Log.debug()) Log.diag("POEM icon scan failed: " + t.getClass().getSimpleName());
        }
    }

    /** 解锁扫状态栏窗口；锁屏扫锁屏顶栏（KeyguardStatusBarView），这样才能逐图标。 */
    private View scanIconRoot(boolean lockedNow) {
        if (!lockedNow) return statusRef.get();
        View lock = lockRef.get();
        if (lock == null || !lock.isAttachedToWindow() || !lock.isShown()) lock = findLockMountHost();
        return lockOccludeRoot(lock);
    }

    private void watchIconLayout(View root) {
        if (iconLayoutWatch.get() == root) return;
        unwatchIconLayout();
        iconLayoutWatch = new WeakReference<>(root);
        root.addOnLayoutChangeListener(iconLayoutListener);
    }

    /** 摘掉图标布局监听；换根与所有清理路径（窗口解绑/耗尽/清扫描）都要走这里。 */
    private void unwatchIconLayout() {
        View previous = iconLayoutWatch.get();
        if (previous != null) previous.removeOnLayoutChangeListener(iconLayoutListener);
        iconLayoutWatch.clear();
    }

    private void clearIconScan() {
        unwatchIconLayout();
        iconScan = null;
        nextIconScanAt = 0;
        lastIconInventory = null;
        playbackStatus.reportIcons(context, null);
    }

    private void refreshSelectiveTargets(View container) {
        boolean enabled = container != null && iconScan != null
                && (!iconScan.targets().isEmpty() || iconScan.composeBattery() != null
                        || iconChoices.length() > 0);
        runtime.setSelectiveClipEnabled(enabled);
        if (!enabled || iconScan == null) {
            SelectiveClip.setTargets(List.of());
            SelectiveClip.selectComposeBattery(null);
            runtime.setIconTunnels(List.of());
            return;
        }
        var selected = new java.util.ArrayList<View>();
        var iconTunnels = new java.util.ArrayList<HoleRects.Hole>();
        int[] loc = new int[2];
        for (StatusIconScanner.Target target : iconScan.targets()) {
            View view = target.view();
            if (!view.isAttachedToWindow()) continue;
            if (IconOcclusion.selected(iconChoices, target.key())) {
                selected.add(view);
            } else if (view.getWidth() > 0) {
                // 未勾选 = 图标优先：把图标矩形变成动态隧道洞，诗句绕行，
                // 避免镂空图标和诗句重叠。坐标是屏幕系，与用户洞一致。
                view.getLocationOnScreen(loc);
                iconTunnels.add(new HoleRects.Hole(loc[0], loc[0] + view.getWidth(),
                        HoleRects.Mode.TUNNEL, -1, true));
            }
        }
        SelectiveClip.setTargets(selected);
        SelectiveClip.selectComposeBattery(IconOcclusion.selected(iconChoices, IconOcclusion.BATTERY)
                ? iconScan.composeBattery() : null);
        runtime.setIconTunnels(iconTunnels);
    }

    private void refreshCutout(View container) {
        // 容器高度取实测值；取不到时用系统状态栏高度，再不行按密度估算，
        // 状态栏高度取当前设备的资源，不写死像素值。
        int barH = container.getHeight();
        if (barH <= 0) {
            barH = ViewTree.statusBarHeightPx(container);
        }
        if (barH <= 0) {
            barH = Math.round(24 * container.getResources().getDisplayMetrics().density);
        }
        final String holesKey = config.holesJson == null ? "" : config.holesJson;

        if (holesKey.equals(lastHolesJson) && barH == lastHoleBarHeight) {
            return;
        }
        lastHolesJson = holesKey;
        lastHoleBarHeight = barH;
        List<HoleRects.Hole> holes = config.holes();
        runtime.setHoleConfig(holes);
        if (!holes.isEmpty()) {
            Log.diag("POEM holes n=" + holes.size() + " list=" + HoleRects.encode(holes));
        }
    }



    private String frameDiagnostic() {
        return "FRAME sample rendered=" + runtime.frameCount() + " skipped=" + runtime.skippedFrames()
                + " avgUpdateUs=" + runtime.avgFrameCostUs();
    }

    private String diagnosticCounters() {
        String frames = frameDiagnostic();
        return foreground == null ? frames : foreground.diagnosticSummary() + "\n" + frames;
    }

    private void maybeLogStats() {
        if (Log.debug() && runtime.isSelectiveClipEnabled()) {
            String targets = SelectiveClip.targetNames();
            if (!targets.equals(lastClippedRoot)) {
                lastClippedRoot = targets;
                Log.diag("POEM selective clip active targets=" + targets);
            }
        } else if (Log.debug() && HolePuncher.hasAppliedClip()) {
            String root = HolePuncher.rootName();
            if (!root.equals(lastClippedRoot)) {
                lastClippedRoot = root;
                Log.diag("POEM clip active root=" + root);
            }
        }
        long now = System.currentTimeMillis();
        if (now - lastStatLogAt < STAT_LOG_INTERVAL_MS) {
            return;
        }
        lastStatLogAt = now;
        if (runtime.frameCount() > 0) {

            if (Log.debug()) Log.diag("POEM stat frames=" + runtime.frameCount()
                    + " skip=" + runtime.skippedFrames()
                    + " avgMs=" + (runtime.avgFrameCostUs() / 1000f));
            runtime.resetStats();
        }
        Log.requestFlush();
    }

    private final class EngineHost implements PoemEngine.Host {
        @Override
        public boolean startCrawl(PoemItem poem, int speedPx) {
            boolean resumed = playbackTrace != null && runtime.hasSuspendedCrawl();
            try {
                if (!runtime.start(poem.text, speedPx, config.bobEnabled, runtimeListener)) {
                    return false;
                }
            } catch (Throwable t) {
                runtime.suspend();
                Log.w("POEM start failed: " + t.getClass().getSimpleName());
                return false;
            }
            try {
                colorSampler.startTracking(runtime.boundHost());
            } catch (RuntimeException e) {
                Log.w("POEM tint unavailable: " + e.getClass().getSimpleName());
            }
            if (playbackTrace != null) {
                playbackTrace.crawl(resumed, runtime.diagnosticProgressPercent());
                syncLayerSizeSample();
            }
            return true;
        }

        @Override
        public void suspendCrawl() {
            if (playbackTrace != null) handler.removeCallbacks(layerSizeSample);
            runtime.suspend();
            colorSampler.stopTracking();
        }

        @Override
        public void stopCrawl() {
            if (playbackTrace != null) handler.removeCallbacks(layerSizeSample);
            runtime.stop();
            colorSampler.stopTracking();
            handler.removeCallbacks(clockRunnable);
        }

        @Override
        public void restoreModules() {
            runtime.restoreModules();
        }

        @Override
        public void requestPlaybackCheck() {
            markDirty();
        }

        @Override
        public void scheduleClock(long delayMs) {
            handler.removeCallbacks(clockRunnable);
            handler.postDelayed(clockRunnable, delayMs);
        }

        @Override
        public void cancelClock() {
            handler.removeCallbacks(clockRunnable);
        }

        @Override
        public void onStateChanged(PoemEngine.State state) {
            if (!windowsExhausted) playbackStatus.report(context, state);
        }

        @Override
        public void onPaused(String reason) {
            if (playbackTrace != null) playbackTrace.pause(reason, runtime.diagnosticProgressPercent());
        }

        @Override
        public void onClockPhase(boolean resumed, long remainingMs) {
            if (playbackTrace != null) playbackTrace.clock(resumed, remainingMs);
        }
    }

    private float frameL, frameT, frameR, frameB;

    private final FeatureGuard.Body occludeBody = () -> runtime.updateOcclusion(
            frameL, frameT, frameR, frameB);

    private final FeatureGuard.Body selectiveBody = () -> runtime.updateOcclusion(
            frameL, frameT, frameR, frameB);

    private final RuntimeListener runtimeListener = new RuntimeListener();

    private final class RuntimeListener implements PoemRuntime.Listener {
        @Override
        public void onFrame(float left, float top, float right, float bottom) {
            frameL = left;
            frameT = top;
            frameR = right;
            frameB = bottom;
            if (runtime.isSelectiveClipEnabled()) {
                selectiveGuard.guardFast("selective-occlude", selectiveBody);
            } else {
                guard.guardFast("occlude", occludeBody);
            }
        }

        @Override
        public void onFinished() {
            engine.onCrawlFinished();
        }

        @Override
        public void onOverlayReady() {
            markDirty();
        }

        @Override
        public void onOverlayDetached() {
            SelectiveClip.clear();
            colorSampler.stopTracking();
            // 层被摘掉就必须退出 CRAWL，否则重挂后引擎不会再发起帧回调。
            engine.pause("view-detached");
            markDirty();
        }
    }
}
