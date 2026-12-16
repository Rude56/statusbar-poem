package io.github.rude56.poemstatus;

import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/** Shared geometry behavior plus Android/SystemUI draw-hook integration contracts. */
public class SelectiveClipTest {
    private static String bodyOf(String text, String signature) {
        return SourceContracts.body(text, signature);
    }

    private static String source(String name) {
        return SourceContracts.code(SourceContracts.source(name));
    }


    @Test
    public void targetsStayWeaklyHeldAndClearingDeactivates() throws Exception {
        String text = source("SelectiveClip.java");
        assertTrue(text.contains("WeakReference<View>"));
        String setTargets = bodyOf(text, "static void setTargets(");
        assertTrue(setTargets.contains("new WeakReference<>(view)"));
        assertTrue(setTargets.contains("invalidateAll(previous)"));
        String clear = bodyOf(text, "static void clear()");
        SelectiveClip.updateSegments(new float[]{1}, new float[]{2}, 1, 0, 10);
        assertTrue(SelectiveClip.hasSegments());
        SelectiveClip.clear();
        assertFalse(SelectiveClip.hasSegments());
        assertTrue(clear.contains("setTargets(List.of())"));
        assertTrue(clear.contains("selectComposeBattery(null)"));
        assertTrue(clear.contains("carrier.clear()"));
        assertTrue(bodyOf(source("SystemUiController.java"), "private void clearIconVisualState()")
                .contains("SelectiveClip.resetCarriers()"));
    }

    /** 绘制热路径的 isTarget 必须是 O(1) 表查询，不允许线性扫列表。 */
    @Test
    public void targetCheckIsConstantTimeOnTheDrawPath() throws Exception {
        String text = source("SelectiveClip.java");
        String isTarget = bodyOf(text, "static boolean isTarget(");
        assertTrue(isTarget.contains("targetSet.isEmpty()"));
        assertTrue(isTarget.contains("targetSet.containsKey(view)"));
        assertFalse("热路径不得线性扫描", isTarget.contains("for ("));
        String setTargets = bodyOf(text, "static void setTargets(");
        assertTrue("判定表必须随目标一起重建", setTargets.contains("targetSet = set"));
    }

    @Test
    public void clippingUsesLocalSaveAndRestore() throws Exception {
        String text = source("SelectiveClip.java");
        String begin = bodyOf(text, "static int beginClipAt(");
        assertTrue(begin.contains("canvas.save()"));
        assertTrue(begin.contains("clipOutRect"));
        String end = bodyOf(text, "static void endClip(");
        assertTrue(end.contains("restoreToCount"));
    }

    @Test
    public void textDrawingRestoresOuterAndSegmentCanvasOnFailure() throws Exception {
        String draw = bodyOf(source("PoemRuntime.java"), "private void drawTextWithHoles(");
        assertTrue(draw.matches("(?s).*int saveCount = canvas.save\\(\\);\\s*try \\{.*"));
        assertTrue(draw.contains("finally {\n                canvas.restoreToCount(saveCount);"));
        assertTrue(draw.contains("int segmentSaveCount = canvas.save();"));
        assertTrue(draw.contains("finally {\n                            canvas.restoreToCount(segmentSaveCount);"));
    }

    @Test
    public void bothBackendsUseVisibleUserAndIconHolesAtTheRealOrigin() {
        var users = new ArrayList<HoleRects.Hole>();
        users.add(new HoleRects.Hole(40, 120)); // Only 20px of the wormhole fall inside [100, 300).
        users.add(tunnel(240, 260));
        for (int i = users.size(); i < HoleRects.MAX_HOLES; i++) users.add(tunnel(1000 + i * 10, 1005 + i * 10));
        var holes = new ArrayList<HoleRects.Hole>();
        PoemRuntime.combineHoles(users, List.of(tunnel(185, 205), tunnel(141, 151), tunnel(190, 215)), holes);
        var layout = new CrawlLayout(new CrawlLayout.Font() {
            public float resolvePx(float sp) { return sp; }
            public CrawlLayout.Line measureLine(String s, float px) { return new CrawlLayout.Line(190.5f, -10, 3); }
        });
        layout.update("line", 1, 1, 200, 42, 100, 9, holes);
        assertEquals(-170.5f, layout.finishLeft, 0f);
        float left = -.25f, right = layout.right(left);
        float[] s = new float[9], t = new float[9], w = new float[9];
        int n = HoleRects.wormholeSegments(layout.visibleHoles, left, right, layout.screenOriginX, s, t, w, s.length);
        float[] clipL = new float[9], clipR = new float[9];
        int visible = HoleRects.visibleSegments(layout.visibleHoles, s, w, n, left, right, layout.screenOriginX,
                layout.width, clipL, clipR);
        var rootBand = new HolePuncher.Band();
        rootBand.set(clipL, clipR, visible, layout.screenOriginY, layout.screenOriginY + layout.height);
        assertEquals("segs=4 screenX=120..141,151..185,215..240,260..291 bandY=9.0..51.0", rootBand.describe());
        var runtime = new PoemRuntime(() -> 0);
        try {
            runtime.setSelectiveClipEnabled(true);
            SelectiveClip.updateSegments(clipL, clipR, visible,
                    layout.screenOriginY, layout.screenOriginY + layout.height);
            assertEquals("backend=selective viewTargets=0 " + rootBand.describe(), runtime.diagnosticClip());
            runtime.setSelectiveClipEnabled(false);
            assertFalse(SelectiveClip.hasSegments());
            assertEquals("backend=root root=null", runtime.diagnosticClip());
        } finally {
            runtime.stop();
        }
    }

    private static HoleRects.Hole tunnel(int left, int right) {
        return new HoleRects.Hole(left, right, HoleRects.Mode.TUNNEL);
    }

    @Test
    public void controllerPairsLayerModeWithExplicitReset() throws Exception {
        String ctl = source("SystemUiController.java");
        String targets = bodyOf(ctl, "private void refreshSelectiveTargets(");
        assertTrue(targets.contains("iconScan != null"));
        assertTrue(targets.contains("iconScan.targets()"));
        assertTrue(targets.contains("runtime.setSelectiveClipEnabled(enabled)"));
        String runtime = source("PoemRuntime.java");
        String reset = bodyOf(runtime, "void restoreModules()");
        assertTrue(reset.contains("SelectiveClip.clear()"));
        assertTrue(reset.contains("raiseAboveSiblings()"));
        assertFalse(bodyOf(runtime, "private void lowerBelowSiblings()").contains("removeView"));
        String setStatus = bodyOf(runtime, "boolean setStatusContainer(View host)");
        assertTrue("先保存进度并清旧后端，再主动解绑", setStatus.indexOf("suspend()") >= 0
                && setStatus.indexOf("suspend()") < setStatus.indexOf("detachOverlayView("));
        assertTrue(reset.contains("setIconTunnels(List.of())"));
        assertTrue("重用已附着的诗句层仍须恢复所选 Z", bodyOf(runtime, "boolean start(").contains("lowerBelowSiblings()"));
    }

    @Test
    public void refreshScansOutsideOfAnimationFrameAndKeepsEmptySelectionSelective() throws Exception {
        String ctl = source("SystemUiController.java");
        String tracker = source("IconInventoryTracker.java");
        assertTrue(bodyOf(tracker, "void refresh(View root)").contains("scanner.scan(root"));
        assertTrue("扫描必须在播放 tick 里发起", bodyOf(ctl, "private void tickInner()")
                .contains("iconInventory.refresh(iconRoot)"));
        assertFalse(bodyOf(ctl, "public void onFrame(").contains("iconInventory.refresh("));
        String apply = bodyOf(ctl, "private void refreshSelectiveTargets(");
        assertTrue(apply.contains("iconChoices.length() > 0"));
        assertFalse(apply.contains("!selected.isEmpty()"));
        assertTrue(apply.contains("SelectiveClip.setTargets(selected)"));
    }

    /** H11 回归：暂停态不得扫描上报；布局监听是防抖不是清零节流；被推迟的扫描要有人调度。 */
    @Test
    public void iconScanIsSkippedWhilePausedAndDebouncedOnLayout() throws Exception {
        String ctl = source("SystemUiController.java");
        String tracker = source("IconInventoryTracker.java");
        String refresh = bodyOf(tracker, "void refresh(View root)");
        String tick = bodyOf(ctl, "private void tickInner()");
        String beforeScan = tick.substring(0, tick.indexOf("iconInventory.refresh("));
        assertTrue("暂停态必须先于扫描返回", bodyOf(beforeScan, "if (primaryPause != null)").contains("return;"));
        assertTrue(bodyOf(beforeScan, "if (reason != null)").contains("return;"));
        assertTrue(beforeScan.contains("screen.primaryPauseReason("));
        assertTrue(beforeScan.contains("pauseReason(container)"));
        assertTrue("节流未到期必须补排到期 tick，防抖后的扫描不能依赖下一次心跳",
                refresh.contains("scheduleTick.accept(nextScanAt - now)"));
        String layout = bodyOf(tracker, "private void onLayoutChanged()");
        assertFalse("布局监听不得清零节流（会变成每帧一次全树扫描）",
                layout.contains("nextScanAt = 0"));
        assertTrue("布局防抖必须有最小间隔常量", layout.contains("LAYOUT_DEBOUNCE_MS"));
        assertTrue("扫描节流间隔须独立于布局防抖", refresh.contains("SCAN_INTERVAL_MS"));
        String gate = bodyOf(ctl, "private String pauseReason(");
        assertTrue("扫描暂停判据须读取窗口上下文的全屏状态", gate.contains("FullscreenWatcher.statusBarHidden(host == null ? null : host.getContext())"));
        assertTrue(gate.contains("lockBar.hidden()") && gate.contains("shade.coversPoem("));
        assertTrue("扫描暂停判据必须覆盖白名单", gate.contains("isWhitelisted"));
    }

    /** 暂停/清理路径必须清残留裁剪并摘掉布局监听，旧目标不得作用到新画面。 */
    @Test
    public void pausedAndCleanupPathsClearResidualTargetsAndUnwatchLayout() throws Exception {
        String ctl = source("SystemUiController.java");
        String tick = bodyOf(ctl, "private void tickInner()");
        assertTrue(bodyOf(tick, "if (primaryPause != null)").contains("clearIconScan()"));
        assertTrue(bodyOf(tick, "if (reason != null)").contains("clearIconScan()"));
        String tracker = source("IconInventoryTracker.java");
        String clearScan = bodyOf(ctl, "private void clearIconScan()");
        String visual = bodyOf(ctl, "private void clearIconVisualState()");
        assertTrue("清理扫描必须委派给跟踪器", clearScan.contains("iconInventory.clear()"));
        assertTrue("暂停分支必须清 SelectiveClip 残留", visual.contains("SelectiveClip.clear()"));
        assertTrue("暂停分支必须清图标隧道残留", visual.contains("runtime.setIconTunnels(List.of())"));
        String clear = bodyOf(tracker, "void clear()");
        assertTrue("清理扫描必须摘掉布局监听", clear.contains("unwatch()"));
        assertTrue("清理扫描必须撤销实时报告", clear.contains("reportChanged.accept(null)"));
        String watch = bodyOf(tracker, "private void watch(View root)");
        assertTrue("换根也要先摘旧监听", watch.contains("unwatch()"));
    }

    /** 隧道重建要有等值去重；窗口更新与诊断状态不得静默失真。 */
    @Test
    public void tunnelRebuildAndWindowUpdateAreGuarded() throws Exception {
        String rt = source("PoemRuntime.java");
        String tunnels = bodyOf(rt, "boolean setIconTunnels(");
        int gate = tunnels.indexOf("sameHoles(iconTunnelCache, iconHoles)");
        assertTrue(gate >= 0 && gate < tunnels.indexOf("new ArrayList")
                && gate < tunnels.indexOf("HoleRects.collectDynamicTunnels("));
        String sync = bodyOf(rt, "private boolean syncWindowBounds()");
        assertTrue("updateViewLayout 必须捕获 RuntimeException 交回重试",
                sync.contains("updateViewLayout") && sync.contains("catch (RuntimeException"));
        String clear = bodyOf(source("HolePuncher.java"), "static void clear()");
        assertTrue("clear 必须复位 appliedClip，诊断不得误报已裁剪", clear.contains("appliedClip = false"));
        String tint = bodyOf(source("SystemUiController.java"), "private void hookStatusBarTint(ClassLoader cl)");
        assertTrue("电池裁剪安装失败必须有日志，不得静默降级", tint.contains("composeBattery == null"));
    }

    /** 图标目录合并必须单入口原子完成：Provider（Binder 线程）与设置页（主线程）各自读改写会互相覆盖丢条目。 */
    @Test
    public void iconCatalogMergesThroughOneAtomicEntry() throws Exception {
        String store = source("ConfigStore.java");
        String merge = bodyOf(store, "public static synchronized String mergeIconCatalog(");
        assertTrue("合并入口必须在锁内先读", merge.contains("readIconCatalog(ctx)"));
        assertTrue("合并入口必须在锁内落盘", merge.contains("saveIconCatalog(ctx, merged)"));
        String provider = source("ConfigProvider.java");
        assertTrue("Provider 上报必须走原子合并入口", provider.contains("ConfigStore.mergeIconCatalog(ctx, cleaned)"));
        assertFalse("Provider 不得再自行 read+save 合并",
                provider.contains("IconOcclusion.mergeCatalog(ConfigStore.readIconCatalog"));
        String screen = source("ui/screen/settings/IconOcclusionScreen.kt");
        assertTrue("设置页必须走原子合并入口", screen.contains("ConfigStore.mergeIconCatalog(context, liveIcons"));
        assertFalse("设置页不得再自行 read+save 合并", screen.contains("saveIconCatalog"));
    }

    /** hook 降级要留诊断；锁屏候选全挂；start 重入不得沿用旧计时起点。 */
    @Test
    public void hookFallbacksAndStartReentryAreGuarded() throws Exception {
        String ctl = source("SystemUiController.java");
        String lockHook = bodyOf(ctl, "private void hookLockWindow(ClassLoader cl)");
        assertFalse("锁屏候选必须全部挂，不得首个命中即返回",
                lockHook.contains("Log.diag(\"POEM lock hook=\" + name);\n                return;"));
        String battery = bodyOf(ctl, "private void hookBatteryBinder(ClassLoader cl)");
        assertTrue("电池 binder hook 失败必须留诊断",
                battery.contains("Log.diag(\"POEM battery binder hook unavailable"));
        String rt = source("PoemRuntime.java");
        String start = bodyOf(rt, "boolean start(String text, int speedPx, boolean bob, Listener l)");
        assertTrue("start 必须先停帧再 begin，防重入沿用旧 startNs", start.contains("overlay.stopFrame()"));
    }

    /** 模块不可用后注册过的监听必须统一注销，不能只停一半。 */
    @Test
    public void windowsExhaustedUnregistersEveryListener() throws Exception {
        String ctl = source("SystemUiController.java");
        String exhausted = bodyOf(ctl, "private void onWindowsExhausted()");
        assertTrue("耗尽路径必须注销接收器/回调/观察者", exhausted.contains("unregisterConfigListeners()"));
        String teardown = bodyOf(ctl, "private void unregisterConfigListeners()");
        assertTrue(teardown.contains("unregisterReceiver(screenReceiver)"));
        assertTrue(teardown.contains("unregisterComponentCallbacks(configCallbacks)"));
        assertTrue(teardown.contains("unregisterContentObserver(configObserver)"));
        String observer = bodyOf(ctl, "private final ContentObserver configObserver = ");
        assertTrue("观察者回调必须被 windowsExhausted 门控", observer.contains("if (windowsExhausted) return;"));
        String keyguard = bodyOf(ctl, "private void registerKeyguardCallback()");
        assertTrue("keyguard 回调必须被 windowsExhausted 门控",
                keyguard.contains("if (windowsExhausted) return;"));
    }

    @Test public void keyguardCleanupUsesTheRegisteredManagerAndListenerExactlyOnce() throws Exception {
        String ctl = source("SystemUiController.java");
        String setup = bodyOf(ctl, "private void registerKeyguardCallback()");
        assertTrue(setup.contains("if (windowsExhausted || removeKeyguardCallback != null) return;"));
        int permission = setup.indexOf("checkSelfPermission(android.Manifest.permission.SUBSCRIBE_TO_KEYGUARD_LOCKED_STATE)");
        int add = setup.indexOf("km.addKeyguardLockedStateListener(context.getMainExecutor(), listener)");
        assertTrue(permission >= 0 && permission < add && add < setup.indexOf("removeKeyguardCallback = remove;"));
        assertTrue(setup.contains("Runnable remove = () -> km.removeKeyguardLockedStateListener(listener)"));
        String teardown = bodyOf(ctl, "private void unregisterConfigListeners()");
        int clear = teardown.indexOf("removeKeyguardCallback = null;");
        int run = teardown.indexOf("remove.run()");
        assertTrue(clear >= 0 && clear < run && run < teardown.indexOf("context.unregisterReceiver("));
        assertTrue(bodyOf(teardown, "if (remove != null)").contains("catch (RuntimeException | LinkageError"));
        assertFalse(teardown.contains("getSystemService("));
    }

    /** 隧道生成审计：未勾选 → 屏幕系 TUNNEL 洞（slot -1、enabled）；勾选 → 进 setTargets。 */
    @Test
    public void unselectedIconsBecomeTunnelsAndSelectedOnesEnterTargets() throws Exception {
        String ctl = source("SystemUiController.java");
        String targets = bodyOf(ctl, "private void refreshSelectiveTargets(");
        assertFalse("运营商遮挡不得扩大到顶栏或背景", targets.contains("selected.add(lockContent)"));
        assertTrue("运营商单独选择文字目标", targets.contains("nativeCarrierClip.select(clippedCarriers)"));
        assertTrue(targets.contains("composeCarrierClip.select(composeCarrier)"));
        assertTrue(bodyOf(targets, "if (nativeCarrierClip.canClip(carrier))").contains("clippedCarriers.add(carrier)"));
        assertTrue(bodyOf(targets, "for (View carrier : nativeCarriers)").contains("carrier.getLocationOnScreen(loc)"));
        String lockRoot = bodyOf(source("LockHostFinder.java"), "View lockOccludeRoot(");
        assertTrue("锁屏必须禁用整根裁剪", lockRoot.contains("return null;"));
        assertFalse("不得以尺寸推断安全背景", lockRoot.contains("return iconRoot"));
        assertFalse("禁止向上寻找整屏 Compose 背景", lockRoot.contains("getParent()"));
        assertFalse("禁止扫描 Scene 背景充当顶栏", lockRoot.contains("findBarCompose"));
        assertTrue("未勾选图标必须生成 TUNNEL 隧道洞", targets.contains("HoleRects.Mode.TUNNEL"));
        assertTrue("隧道洞必须用屏幕系坐标（getLocationOnScreen）",
                targets.contains("getLocationOnScreen(loc)"));
        assertTrue("隧道 slot 保持 -1 且 enabled",
                targets.contains("HoleRects.Mode.TUNNEL, -1, true)"));
        assertTrue("勾选的图标必须进 setTargets", targets.contains("SelectiveClip.setTargets(selected)"));
    }

    /** 损坏的图标选择集不得回默认（状态图标会被重新盖住），必须保留上次有效值并留痕。 */
    @Test
    public void corruptIconChoicesKeepPreviousSelection() throws Exception {
        String ctl = source("SystemUiController.java");
        String apply = bodyOf(ctl, "private void applyConfig(ConfigSnapshot snapshot)");
        assertTrue("applyConfig 必须用 tryRead 区分损坏配置",
                apply.contains("IconOcclusion.tryRead(parsed.iconOcclusion)"));
        assertTrue("损坏时必须保留上次有效值并留痕", apply.contains("keeping previous selection"));
    }

    @Test
    public void drawHookStillPreservesLegacyPath() throws Exception {
        String ctl = source("SystemUiController.java");
        String hook = bodyOf(source("DrawHookInstaller.java"), "private boolean hookDrawMethod(");
        assertTrue(hook.contains("SelectiveClip.isTarget(view)"));
        assertTrue(hook.contains("HolePuncher.isRootFast(view)"));
        assertTrue(hook.contains("HolePuncher.beginClip(canvas, view)"));
        assertTrue(hook.contains("HolePuncher.endClip(canvas, saved)"));
        String update = bodyOf(source("PoemRuntime.java"), "void updateOcclusion(");
        assertTrue(update.contains("HoleRects.visibleSegments(o.layout.visibleHoles"));
        assertTrue(update.contains("SelectiveClip.updateSegments(visSegLeft, visSegRight, visible,"));
        assertTrue(update.contains("HolePuncher.updatePoemSegments(visSegLeft, visSegRight, visible,"));
        assertTrue("垂直范围覆盖整个宿主状态栏", update.contains("fullBottom = originY + o.layout.height"));
        assertTrue(update.contains("originY, fullBottom"));
        assertFalse("不得随字形浮动缩窄裁剪带", update.contains("t + originY") || update.contains("b + originY"));
        assertFalse(update.contains("ViewTree."));
        assertFalse(update.contains("Log."));
    }

    @Test public void lockscreenUsesOnlyTheBatteryBoundsCheckedInThisTick() throws Exception {
        String ctl = source("SystemUiController.java");
        String tick = bodyOf(ctl, "private void tickInner()");
        assertTrue(tick.indexOf("checkedBatteryTunnel =") >= 0
                && tick.indexOf("checkedBatteryTunnel =") < tick.indexOf("prepareOcclusion(container)"));
        String unavailable = bodyOf(tick, "if (checkedBatteryTunnel == null)");
        assertTrue(unavailable.contains("icon-bounds-unavailable") && unavailable.contains("scheduleTick(1_500L)")
                && unavailable.contains("return;"));
        assertTrue(bodyOf(ctl, "private void refreshSelectiveTargets(").contains("screen.locked() ? checkedBatteryTunnel"));
        assertTrue(bodyOf(bodyOf(ctl, "private void tick()"), "finally").contains("checkedBatteryTunnel = null"));
        assertTrue(bodyOf(ctl, "private void clearIconVisualState()").contains("checkedBatteryTunnel = null"));
    }

    @Test public void bothCarriersReceiveBandChangesAndCanBeRetiredAndReplaced() {
        class Adapter implements CarrierClip {
            int clears, resets, invalidations;
            public void clear() { clears++; }
            public void reset() { resets++; clear(); }
            public void invalidateSelected() { invalidations++; }
        }
        Adapter first = new Adapter(), second = new Adapter();
        float[] left = {10}, right = {20};
        SelectiveClip.clear();
        SelectiveClip.setCarrierAdapters(first, second);
        try {
            SelectiveClip.updateSegments(left, right, 1, 0, 10);
            left[0] = 12;
            SelectiveClip.updateSegments(left, right, 1, 0, 10);
            SelectiveClip.updateSegments(left, right, 0, 0, 10);
            SelectiveClip.updateSegments(left, right, 0, 0, 10);
            assertEquals(3, first.invalidations);
            assertEquals(3, second.invalidations);
            SelectiveClip.clear();
            assertEquals(1, first.clears);
            assertEquals(1, second.clears);
            assertEquals(0, first.resets);
            SelectiveClip.setCarrierAdapters(first, null);
            assertEquals(1, first.resets);
            assertEquals(1, second.resets);
            SelectiveClip.updateSegments(left, right, 1, 0, 10);
            assertEquals(4, first.invalidations);
            assertEquals(3, second.invalidations);
        } finally {
            SelectiveClip.clear();
            SelectiveClip.setCarrierAdapters();
        }
    }

    @Test
    public void clipBoundsUseTargetOrigin() throws Exception {
        String text = source("SelectiveClip.java");
        String begin = bodyOf(text, "static int beginClip(");
        assertTrue(begin.contains("getLocationOnScreen"));
        assertTrue(begin.contains("targetLocation[0]"));
    }
}
