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
import android.view.View;
import android.view.ViewGroup;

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
    private WeakReference<View> lockRef = new WeakReference<>(null); // lifecycle hint, never the chosen mount
    private WeakReference<View> lockMount = new WeakReference<>(null);
    private Context context;
    private ForegroundTracker foreground;
    private PoemConfig config = new PoemConfig();
    private List<PoemItem> enabledPoems = List.of();
    private final ScreenState screen = new ScreenState(new ScreenState.SystemProbes(() -> context));
    private final ShadeState shade = new ShadeState();
    private final LockBarWatch lockBar = new LockBarWatch(this::uiStateChanged);
    private boolean lastShadeCovered;
    private ClassLoader bootClassLoader;
    private String lastHolesJson = null;
    private int lastHoleBarHeight = -1;
    private long nextTickAt = Long.MAX_VALUE;
    private long tickBackoffUntil;
    private long lastStatLogAt;
    private String lastClippedRoot;
    private String lockCarrierRoute = "none";
    private NativeCarrierClip nativeCarrierClip;
    private ComposeCarrierClip composeCarrierClip;
    private ComposeBatteryClip composeBatteryClip;
    // startCrawl runs synchronously inside tick. Use the exact bounds that passed the lockscreen check.
    private HoleRects.Hole checkedBatteryTunnel;
    private int lastStatusBarWidth;
    private int lastStatusBarHeight;
    private boolean hostConfigurationChanged;
    private PlaybackTrace playbackTrace;

    private final LogDelivery.Timer mainTimer = new LogDelivery.Timer() {
        public void post(Runnable job, long ms) { handler.postDelayed(job, ms); }
        public void cancel(Runnable job) { handler.removeCallbacks(job); }
    };
    private UiSampleRecorder uiRecorder;
    private WeakReference<Object> dynamicBarRef = new WeakReference<>(null);

    private List<String> collectUiRows() {
        View bar = statusRef.get();
        View lock = null;
        if (screen.locked()) {
            lock = lockMount.get();
            if (lock == null || !lock.isAttachedToWindow()) lock = lockHost.findLockMountHost();
            if (lock == null) lock = lockRef.get();
        }
        View header = lockHost.lockStatusBar(lock);
        var rows = new java.util.ArrayList<String>();
        rows.add("POLICY phase=" + engine.state() + " reason=" + engine.lastPauseReason()
                + " locked=" + screen.locked() + " landscape=" + screen.landscape()
                + " keyguardHeader=" + lockBar.diagnostic() + " " + shade.diagnostic());
        rows.add(runtime.diagnosticGeometry());
        rows.add("CLIP lockCarrier=" + lockCarrierRoute + " " + runtime.diagnosticClip());
        rows.add("HOLES config=" + Log.field(config.holesJson, 310));
        PoemItem poem = engine.currentPoem();
        if (runtime.isRunning() && poem != null) rows.add("POEM text=" + Log.field(poem.text, 320));
        if (!config.whitelist.isEmpty()) {
            String pkg = foregroundPackage();
            rows.add("FG observed=" + Log.field(pkg.isEmpty() ? null : pkg, 180) + " matched=" + config.isWhitelisted(pkg));
        }
        if (bar != null) rows.add(PillProbe.sampleChipBounds(bar));
        rows.add(PillProbe.stateOf(dynamicBarRef.get()));
        rows.addAll(BarUiSnapshot.sample(bar, lock, header));
        return rows;
    }

    private void syncUiSampling() {
        if (uiRecorder == null) return;
        View bar = statusRef.get();
        View lock = screen.locked() ? lockMount.get() : null;
        if (lock == null || !lock.isAttachedToWindow()) lock = screen.locked() ? lockRef.get() : null;
        boolean liveWindow = bar != null && bar.isAttachedToWindow() || lock != null && lock.isAttachedToWindow();
        uiRecorder.setActive(!windowsExhausted && screen.interactive() && liveWindow);
        uiRecorder.request();
    }

    private void uiStateChanged() {
        markDirty();
        syncUiSampling();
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
        if (playbackTrace != null && screen.interactive() && runtime.isRunning()) handler.post(layerSizeSample);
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
            refreshScreenInteractive();
            refreshLockscreenState();
            noteScreenForRecording();
            if (!screen.interactive()) {
                engine.pause("screen-off");
                clearIconScan();
            }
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
        Log.attachDelivery(new LogDelivery(mainTimer, () -> LogSink.flushIfDebug(diagnosticCounters())),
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
        try {
            installHooks(cl);
        } catch (Throwable t) {
            Log.w("POEM hook failed: " + t.getClass().getSimpleName());
        }
    }

    private void installHooks(ClassLoader cl) {
        if (!new StatusBarWindowHooks(handler).install(module, cl, (match, view) -> {
            onStatusBarAttached(view);
            windowMatch = match;
        }, this::onWindowUnbound, this::onWindowsExhausted)) return;
        hookLockWindow(cl);
        hookDynamicBar(cl);
        hookStatusBarTint(cl);
        // Install optional shade provider last: a missing vendor reflection API must not disable icon drawing.
        new ShadeStateHooks(value -> {
            shade.status(value);
            onShadeChanged();
        }, value -> {
            shade.expansion(value);
            onShadeChanged();
        }, job -> {
            Runnable safe = () -> {
                if (windowsExhausted) return;
                try { job.run(); }
                catch (Throwable t) { Log.w("POEM shade callback failed: " + t.getClass().getSimpleName()); }
            };
            if (Looper.myLooper() == handler.getLooper()) safe.run();
            else handler.post(safe);
        }).install(module, cl);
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
                    Object manager = chain.getThisObject();
                    handler.post(() -> {
                        if (windowsExhausted) return;
                        dynamicBarRef = new WeakReference<>(manager);
                        nextIconScanAt = 0;
                        uiStateChanged();
                    });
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
        if (!screen.locked() || config.lockscreenPause) engine.pause("view-unavailable");
        clearIconScan();
        runtime.releaseIfDetached();
        uiStateChanged();
    }

    private void onWindowsExhausted() {
        windowsExhausted = true;
        windowMatch = null;
        statusRef.clear();
        lockRef.clear();
        lockMount.clear();
        lockBar.clear();
        if (uiRecorder != null) uiRecorder.setActive(false);
        handler.removeCallbacks(tickRunnable);
        handler.removeCallbacks(heartbeatRunnable);
        handler.removeCallbacks(layerSizeSample);
        engine.stop("view-unavailable");
        clearIconScan();
        runtime.releaseIfDetached();
        runtime.setOccludeHost(null);
        runtime.setStatusContainer(null);
        if (foreground != null) foreground.updateState(false, false, false);
        unregisterConfigListeners();
        if (Log.debug()) {
            Log.recordOnly("UI sampling stopped: no live status-bar window");
            Log.setRecording(false, "", this::diagnosticCounters);
        }
        uiRecorder = null;
        playbackTrace = null;
        android.util.Log.w(FeatureAudit.TAG, "未找到可监听的状态栏窗口，保留原生状态栏");
        handler.post(() -> playbackStatus.windowUnavailable(context != null ? context : FullscreenWatcher.context()));
    }

    /** 模块已判定不可用：接收器/回调/观察者全部注销，不再触发无用的 markDirty。 */
    private void unregisterConfigListeners() {
        Runnable remove = removeKeyguardCallback;
        removeKeyguardCallback = null;
        if (remove != null) {
            try {
                remove.run();
            } catch (RuntimeException | LinkageError ignored) {
                // A revoked host permission or missing ROM API must not block the other removals.
            }
        }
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
        new StatusBarWindowHooks(handler).install(module, cl, LockHostFinder.WINDOW_CLASSES,
                (match, view) -> onLockWindowChanged(view), () -> onLockWindowChanged(null), () -> {
                    onLockWindowChanged(null);
                    Log.diag("POEM lock hook unavailable; using window lookup");
                });
    }

    private void onLockWindowChanged(View hint) {
        if (windowsExhausted) return;
        lockRef = new WeakReference<>(hint);
        lockMount.clear();
        lockBar.clear();
        if (screen.locked()) {
            clearIconScan();
            runtime.releaseIfDetached();
        }
        uiStateChanged();
    }

    private void onShadeChanged() {
        boolean covered = shade.coversPoem(screen.locked());
        if (covered == lastShadeCovered) return; // Not a tick per expansion frame.
        lastShadeCovered = covered;
        uiStateChanged();
    }

    private View activeHost() {
        if (!screen.locked() || config.lockscreenPause) return statusRef.get();
        View mount = lockMount.get();
        if (mount == null || !mount.isAttachedToWindow() || !mount.isShown()) {
            mount = lockHost.findLockMountHost();
            lockMount = new WeakReference<>(mount);
            syncUiSampling();
        }
        return mount;
    }

    private final LockHostFinder lockHost = new LockHostFinder(
            () -> statusRef.get(), () -> lockRef.get(), () -> runtime.overlayView());

    private void hookStatusBarTint(ClassLoader cl) {
        hookAppearanceRegions(cl);
        hookContentRootDraw(cl);
        hookBatteryBinder(cl);
        ComposeBatteryClip composeBattery = ComposeBatteryClip.install(module, cl);
        composeBatteryClip = composeBattery;
        composeCarrierClip = ComposeCarrierClip.install(module, cl);
        if (composeBattery == null) {
            // 反射链对 Compose 版本敏感；失败要让排障能看到，而不是静默降级。
            Log.diag("POEM compose battery clip unavailable");
        }
        iconScanner.setComposeBattery(composeBattery);
        SelectiveClip.setComposeBatteryAdapter(composeBattery);
        nativeCarrierClip = new NativeCarrierClip(module);
        SelectiveClip.setCarrierAdapters(nativeCarrierClip, composeCarrierClip);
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
                        if (windowsExhausted) return;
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
        if (hookedClasses.contains(owner)) return;
        try {
            var target = owner.getDeclaredMethod("dispatchDraw", android.graphics.Canvas.class);
            if (hookDrawMethod(owner, target, "dispatchDraw")) hookedClasses.add(owner);
        } catch (ReflectiveOperationException | RuntimeException | LinkageError unavailable) {
            // A failed reflection/installation is not a drawable target on a later scan.
            Log.w("POEM dispatchDraw unavailable: " + owner.getName());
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
        if (statusRef.get() != window && !screen.locked()) clearIconScan();
        statusRef = new WeakReference<>(window);
        Context ctx = window.getContext();
        LogSink.init(ctx);
        if (Log.debug()) Log.diag("POEM status window attached");
        if (context == null) {
            Context app = ctx.getApplicationContext();
            context = app != null ? app : ctx; // register/unregister against the same context across window rebuilds
            registerScreenReceiver();
            registerKeyguardCallback();
            registerForegroundTracker();
            registerConfigCallbacks();
            registerConfigObserver();
        }
        scheduleHeartbeat();
        uiStateChanged();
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
        if (Log.setRecording(parsed.debugLog, parsed.debugSession, this::diagnosticCounters)) {
            if (uiRecorder != null) uiRecorder.setActive(false);
            uiRecorder = Log.debug() ? new UiSampleRecorder(mainTimer, Log::recordingElapsedMs,
                    this::collectUiRows, Log::recordOnly) : null;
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
            lastBarWindowVisibility = -1;
            if (Log.debug()) Log.diag(PillProbe.describe(bootClassLoader));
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
        scheduleHeartbeat();
        uiStateChanged();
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
        } catch (Throwable t) {
            Log.w("POEM screen receiver failed: " + t.getClass().getSimpleName());
        }
    }

    private Runnable removeKeyguardCallback;

    // Lint checks the settings APK. Both calls run in SystemUI with its own permission.
    // Only a successful registration owns a removal, using the same manager and listener.
    @android.annotation.SuppressLint("MissingPermission")
    private void registerKeyguardCallback() {
        if (windowsExhausted || removeKeyguardCallback != null) return;
        try {
            android.app.KeyguardManager km =
                    (android.app.KeyguardManager) context.getSystemService(Context.KEYGUARD_SERVICE);
            if (km == null || context.checkSelfPermission(android.Manifest.permission.SUBSCRIBE_TO_KEYGUARD_LOCKED_STATE)
                    != android.content.pm.PackageManager.PERMISSION_GRANTED) {
                return;
            }
            // 监听只负责触发重算：locked 的值由 ScreenState.refreshLocked 从系统读取。
            android.app.KeyguardManager.KeyguardLockedStateListener listener = locked -> {
                if (windowsExhausted) return;
                refreshLockscreenState();
                if (Log.debug()) Log.diag("POEM keyguard resolved locked=" + screen.locked());
                markDirty();
            };
            Runnable remove = () -> km.removeKeyguardLockedStateListener(listener);
            km.addKeyguardLockedStateListener(context.getMainExecutor(), listener);
            removeKeyguardCallback = remove;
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
            clearIconScan();
            Log.w("POEM tick failed: " + t.getClass().getSimpleName());
        } finally {
            checkedBatteryTunnel = null;
        }
    }

    private void tickInner() {
        runtime.releaseIfDetached();
        refreshScreenInteractive();
        refreshLockscreenState();
        noteScreenForRecording();
        maybeReloadConfig();
        String primaryPause = screen.primaryPauseReason(config.enabled, config.lockscreenPause);
        if (primaryPause == null && enabledPoems.isEmpty()) primaryPause = "empty-library";
        if (primaryPause != null) {
            lockBar.clear();
            engine.tick(true, primaryPause);
            clearIconScan();
            return;
        }
        View container = activeHost();
        if (container != null && container.isAttachedToWindow()
                && screen.refreshOrientation(container.getResources().getConfiguration())) hostConfigurationChanged = true;
        // Keep watching the real native header even while it is hidden or replaced under the same mount.
        View header = screen.locked() ? lockHost.lockStatusBar(container) : null;
        lockBar.bind(header);
        String reason = pauseReason(container);
        if (reason != null) {
            engine.tick(true, reason);
            clearIconScan();
            return;
        }
        if (container == null || !container.isAttachedToWindow() || !container.isShown()
                || container.getWidth() <= 0 || container.getHeight() <= 0) {
            engine.pause("view-unavailable");
            clearIconScan();
            // With no bound window, its next attach event wakes playback.
            if (windowMatch != null || container != null) scheduleTick(250L);
            return;
        }
        runtime.setForceWindowMode(screen.locked());
        if (runtime.hostChanged(container)) {
            engine.pause("view-replaced");
            clearIconScan();
            if (!runtime.setStatusContainer(container)) {
                scheduleTick(1_000L);
                return;
            }
        }
        updateGeometry(container);
        refreshIconInventory(screen.locked() ? lockHost.lockIconRoot(container, header) : container);
        refreshCutout(container);
        // A transparent lockscreen poetry layer must not cover an unselected battery.
        if (screen.locked() && iconScan != null && iconScan.composeBattery() != null
                && !IconOcclusion.selected(iconChoices, IconOcclusion.BATTERY)) {
            checkedBatteryTunnel = composeBatteryClip == null ? null : composeBatteryClip.tunnel(iconScan.composeBattery());
            if (checkedBatteryTunnel == null) {
                engine.tick(true, "icon-bounds-unavailable");
                SelectiveClip.clear();
                runtime.setIconTunnels(List.of());
                scheduleTick(1_500L);
                return;
            }
        }
        // CLOCK may inventory the native bar, but it has no drawing targets. startCrawl primes the first frame.
        if (runtime.isRunning()) prepareOcclusion(container);
        if (Log.debug()) noteStatusBarVisibility(container);
        maybeLogStats();
        engine.tick(false, "");
        engine.onClockElapsed();
        if (engine.state() == PoemEngine.State.PAUSED
                && "view-unavailable".equals(engine.lastPauseReason())) {
            scheduleTick(1_000L);
        }
    }

    private String pauseReason(View host) {
        boolean lockedNow = screen.locked();
        if (lockedNow && lockBar.hidden()) return "statusbar-hidden";
        if (shade.coversPoem(lockedNow)) return "notification-shade";
        // Unlocked fullscreen is read from the window context's metrics, not from the insets provider View.
        if (!lockedNow) {
            Boolean fullscreen = FullscreenWatcher.statusBarHidden(host == null ? null : host.getContext());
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

    /** 只信 isInteractive()：按窗口可见性翻回 true 曾让熄屏期间继续跑动画。 */
    private void refreshScreenInteractive() {
        if (screen.refreshInteractive()) {
            syncForegroundPolling();
            scheduleHeartbeat();
            syncLayerSizeSample();
            syncUiSampling();
        }
    }

    private void noteScreenForRecording() {
        if (playbackTrace != null) playbackTrace.screen(screen.interactive(), screen.locked());
    }

    private void refreshLockscreenState() {
        if (!screen.refreshLocked()) return;
        if (runtime.isRunning()) {
            String pause = screen.primaryPauseReason(config.enabled, config.lockscreenPause);
            engine.pause(pause == null ? "view-replaced" : pause);
        }
        lockMount.clear();
        lockBar.clear();
        clearIconScan();
        if (!screen.locked()) shade.reset();
        lastShadeCovered = shade.coversPoem(screen.locked());
        tint.setLockedMode(screen.locked());
        // 仅在正在滚动时切换取色宿主；暂停态不重启采样，避免无意义轮询。
        if (runtime.isRunning() && !runtime.hasSuspendedCrawl()) {
            View host = runtime.boundHost();
            if (screen.locked()) {
                View lockStatus = lockHost.lockStatusBar(host);
                if (lockStatus != null) host = lockStatus;
            }
            try {
                colorSampler.startTracking(host);
            } catch (RuntimeException e) {
                Log.w("POEM tint unavailable: " + e.getClass().getSimpleName());
            }
        }
        syncUiSampling();
    }

    private void updateGeometry(View container) {
        int w = container.getWidth();
        int h = container.getHeight();
        boolean resized = w != lastStatusBarWidth || h != lastStatusBarHeight;
        if (resized || hostConfigurationChanged) {
            lastStatusBarWidth = w;
            lastStatusBarHeight = h;
            hostConfigurationChanged = false;
            runtime.requestGeometryLayout();
            lastHolesJson = null;
        }
    }

    private void refreshIconInventory(View root) {
        if (root == null || !root.isAttachedToWindow() || !root.isShown()
                || root.getWidth() <= 0 || root.getHeight() <= 0) {
            clearIconScan();
            scheduleTick(500L);
            return;
        }
        if (iconLayoutWatch.get() != root) clearIconScan(); // Don't throttle a replacement behind its predecessor.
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
            clearIconScan();
            // Keep a bounded retry for this same tree, not a tight scan on every event.
            watchIconLayout(root);
            nextIconScanAt = now + 1_500L;
            scheduleTick(1_500L);
            if (Log.debug()) Log.diag("POEM icon scan failed: " + t.getClass().getSimpleName());
        }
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
        checkedBatteryTunnel = null;
        SelectiveClip.resetCarriers();
        unwatchIconLayout();
        iconScan = null;
        nextIconScanAt = 0;
        SelectiveClip.clear();
        runtime.setIconTunnels(List.of());
        lockCarrierRoute = "none";
        if (lastIconInventory != null) {
            lastIconInventory = null;
            playbackStatus.reportIcons(context, null); // Remove live capabilities, not the persisted catalog.
        }
    }

    private void prepareOcclusion(View container) {
        View lockContent = screen.locked() ? lockHost.lockOccludeRoot(container, iconLayoutWatch.get()) : null;
        runtime.setOccludeHost(screen.locked() ? lockContent : container);
        // A child may move or fade without a root layout callback. Recheck on each playback event.
        refreshSelectiveTargets(container);
    }

    private void refreshSelectiveTargets(View container) {
        List<View> nativeCarriers = screen.locked() && nativeCarrierClip != null
                ? nativeCarrierClip.find(container, runtime.overlayView()) : List.of();
        ComposeCarrierClip.Target composeCarrier = screen.locked() && composeCarrierClip != null
                ? composeCarrierClip.findInTree(container, runtime.overlayView()) : null;
        boolean enabled = container != null && (composeCarrier != null || !nativeCarriers.isEmpty()
                || iconScan != null && (!iconScan.targets().isEmpty() || iconScan.composeBattery() != null
                        || iconChoices.length() > 0));
        runtime.setSelectiveClipEnabled(enabled);
        lockCarrierRoute = "none";
        if (!enabled) {
            if (screen.locked()) lockCarrierRoute = "unsupported-preserved";
            SelectiveClip.clear();
            runtime.setIconTunnels(List.of());
            return;
        }
        var selected = new java.util.ArrayList<View>();
        var iconTunnels = new java.util.ArrayList<HoleRects.Hole>();
        int[] loc = new int[2];
        var clippedCarriers = new java.util.ArrayList<View>();
        for (View carrier : nativeCarriers) {
            if (nativeCarrierClip.canClip(carrier)) {
                clippedCarriers.add(carrier);
            } else {
                carrier.getLocationOnScreen(loc);
                iconTunnels.add(new HoleRects.Hole(loc[0], loc[0] + carrier.getWidth(),
                        HoleRects.Mode.TUNNEL, -1, true));
            }
        }
        for (StatusIconScanner.Target target : iconScan == null ? List.<StatusIconScanner.Target>of() : iconScan.targets()) {
            View view = target.view();
            if (!view.isAttachedToWindow() || !view.isShown() || !(view.getAlpha() > 0f)
                    || HolePuncher.isAncestorOfOverlay(view, container)
                    || HolePuncher.isAncestorOfOverlay(view, runtime.overlayView())) continue;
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
        boolean batterySelected = IconOcclusion.selected(iconChoices, IconOcclusion.BATTERY);
        if (!batterySelected && iconScan != null && iconScan.composeBattery() != null
                && composeBatteryClip != null) {
            HoleRects.Hole tunnel = screen.locked() ? checkedBatteryTunnel : composeBatteryClip.tunnel(iconScan.composeBattery());
            if (tunnel != null) iconTunnels.add(tunnel);
        }
        if (screen.locked()) {
            // Carrier text has its own onDraw hook. Never add a top-bar/Scene root to icon targets.
            lockCarrierRoute = !clippedCarriers.isEmpty() ? "native-text:" + clippedCarriers.size()
                    : composeCarrier != null ? "compose-paragraph" : "unsupported-preserved";
        }
        if (nativeCarrierClip != null) nativeCarrierClip.select(clippedCarriers);
        if (composeCarrierClip != null) composeCarrierClip.select(composeCarrier);
        SelectiveClip.setTargets(selected);
        SelectiveClip.selectComposeBattery(batterySelected && iconScan != null ? iconScan.composeBattery() : null);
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
        if (Log.debug()) Log.diag("POEM holes n=" + holes.size());
    }

    private String frameDiagnostic() {
        return "FRAME sample rendered=" + runtime.frameCount() + " skipped=" + runtime.skippedFrames()
                + " avgUpdateUs=" + runtime.avgFrameCostUs();
    }

    private String diagnosticCounters() {
        String counters = frameDiagnostic();
        if (foreground != null) counters = foreground.diagnosticSummary() + "\n" + counters;
        return uiRecorder == null ? counters : counters + "\n\n" + uiRecorder.latest();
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
                prepareOcclusion(runtime.boundHost());
                if (!runtime.start(poem.text, speedPx, config.bobEnabled, runtimeListener)) {
                    return false;
                }
            } catch (Throwable t) {
                runtime.stop(); // Never resume a half-initialised frame.
                Log.w("POEM start failed: " + t.getClass().getSimpleName());
                return false;
            }
            try {
                View host = runtime.boundHost();
                if (screen.locked()) {
                    View lockStatus = lockHost.lockStatusBar(host);
                    if (lockStatus != null) host = lockStatus;
                }
                colorSampler.startTracking(host);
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
            lockCarrierRoute = "none";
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
            if (uiRecorder != null) uiRecorder.request();
        }

        @Override
        public void onPaused(String reason) {
            clearIconScan();
            if (playbackTrace != null) playbackTrace.pause(reason, runtime.diagnosticProgressPercent());
            if (uiRecorder != null) uiRecorder.request();
        }

        @Override
        public void onClockPhase(boolean resumed, long remainingMs) {
            if (playbackTrace != null) playbackTrace.clock(resumed, remainingMs);
        }
    }

    private float frameL, frameT, frameR, frameB;

    private final FeatureGuard.Body occludeBody = () -> runtime.updateOcclusion(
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
                selectiveGuard.guardFast("selective-occlude", occludeBody);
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
            engine.pause("view-detached"); // Save the same poem before clearing its old host's geometry.
            clearIconScan();
            colorSampler.stopTracking();
            handler.removeCallbacks(layerSizeSample);
            uiStateChanged();
        }
    }
}
