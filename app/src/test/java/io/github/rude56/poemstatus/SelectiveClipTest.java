package io.github.rude56.poemstatus;

import org.junit.Test;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/** Source-level guard for selective draw clipping, which is only a fallback layer. */
public class SelectiveClipTest {
    private static String bodyOf(String text, String signature) {
        int idx = text.indexOf(signature);
        if (idx < 0) throw new AssertionError("signature not found: " + signature);
        int open = text.indexOf('{', idx);
        int depth = 0;
        for (int i = open; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == '{') depth++;
            else if (c == '}') {
                depth--;
                if (depth == 0) return text.substring(open + 1, i);
            }
        }
        throw new AssertionError("unbalanced signature: " + signature);
    }


    private static String source(String name) throws java.io.IOException {
        return new String(java.nio.file.Files.readAllBytes(
                java.nio.file.Paths.get("src/main/java/io/github/rude56/poemstatus/" + name)),
                java.nio.charset.StandardCharsets.UTF_8);
    }


    @Test
    public void targetsStayWeaklyHeldAndClearingDeactivates() throws Exception {
        String text = source("SelectiveClip.java");
        assertTrue(text.contains("WeakReference<View>"));
        String setTargets = bodyOf(text, "static void setTargets(");
        assertTrue(setTargets.contains("new WeakReference<>(view)"));
        assertTrue(setTargets.contains("invalidateAll(previous)"));
        String clear = bodyOf(text, "static void clear()");
        assertTrue(clear.contains("segCount = 0"));
        assertTrue(clear.contains("setTargets(List.of())"));
        assertTrue(clear.contains("selectComposeBattery(null)"));
    }

    /** 绘制热路径的 isTarget 必须是 O(1) 表查询，不允许线性扫列表。 */
    @Test
    public void targetCheckIsConstantTimeOnTheDrawPath() throws Exception {
        String text = source("SelectiveClip.java");
        String isTarget = bodyOf(text, "static boolean isTarget(");
        assertTrue(isTarget.contains("targetSet"));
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
    public void segmentsAreThrottledByExistingFrameDataNotTreeScans() throws Exception {
        String text = source("SelectiveClip.java");
        String update = bodyOf(text, "static void updateSegments(");
        assertFalse(update.contains("ViewGroup"));
        assertFalse(update.contains("Class.forName"));
        assertTrue(update.contains("segCount = 0"));
    }

    @Test
    public void controllerPairsLayerModeWithExplicitReset() throws Exception {
        String ctl = source("SystemUiController.java");
        String targets = bodyOf(ctl, "private void refreshSelectiveTargets(View container)");
        assertTrue(targets.contains("iconScan != null"));
        assertTrue(targets.contains("iconScan.targets()"));
        assertTrue(targets.contains("runtime.setSelectiveClipEnabled(enabled)"));
        String runtime = source("PoemRuntime.java");
        String reset = bodyOf(runtime, "void restoreModules()");
        assertTrue(reset.contains("SelectiveClip.clear()"));
        assertTrue(reset.contains("raiseAboveSiblings()"));
        assertFalse(bodyOf(runtime, "private void lowerBelowSiblings()").contains("removeView"));
        String setStatus = bodyOf(runtime, "boolean setStatusContainer(View host)");
        assertTrue("换宿主必须走统一的 setter 复位路径", setStatus.contains("setSelectiveClipEnabled(false)"));
    }

    @Test
    public void refreshScansOutsideOfAnimationFrameAndKeepsEmptySelectionSelective() throws Exception {
        String ctl = source("SystemUiController.java");
        String refresh = bodyOf(ctl, "private void refreshIconInventory()");
        assertTrue(refresh.contains("iconScanner.scan(root"));
        assertFalse(bodyOf(ctl, "public void onFrame(").contains("refreshIconInventory"));
        String apply = bodyOf(ctl, "private void refreshSelectiveTargets(View container)");
        assertTrue(apply.contains("iconChoices.length() > 0"));
        assertFalse(apply.contains("!selected.isEmpty()"));
        assertTrue(apply.contains("SelectiveClip.setTargets(selected)"));
    }

    /** H11 回归：暂停态不得扫描上报；布局监听是防抖不是清零节流；被推迟的扫描要有人调度。 */
    @Test
    public void iconScanIsSkippedWhilePausedAndDebouncedOnLayout() throws Exception {
        String ctl = source("SystemUiController.java");
        String refresh = bodyOf(ctl, "private void refreshIconInventory()");
        assertTrue("暂停态必须先于扫描返回", refresh.contains("iconScanPaused(lockedNow)"));
        assertTrue("节流未到期必须补排到期 tick，防抖后的扫描不能依赖下一次心跳",
                refresh.contains("scheduleTick(nextIconScanAt - now)"));
        String listener = bodyOf(ctl, "private final View.OnLayoutChangeListener iconLayoutListener =");
        assertFalse("布局监听不得清零节流（会变成每帧一次全树扫描）",
                listener.contains("nextIconScanAt = 0"));
        assertTrue("布局防抖必须有最小间隔常量", ctl.contains("ICON_LAYOUT_DEBOUNCE_MS"));
        String gate = bodyOf(ctl, "private boolean iconScanPaused(");
        assertTrue("扫描暂停判据必须覆盖主暂停原因（禁用/熄屏/锁屏暂停）",
                gate.contains("primaryPauseReason"));
        assertTrue("扫描暂停判据必须覆盖全屏", gate.contains("FullscreenWatcher.statusBarHidden()"));
        assertTrue("扫描暂停判据必须覆盖白名单", gate.contains("isWhitelisted"));
    }

    /** 暂停/清理路径必须清残留裁剪并摘掉布局监听，旧目标不得作用到新画面。 */
    @Test
    public void pausedAndCleanupPathsClearResidualTargetsAndUnwatchLayout() throws Exception {
        String ctl = source("SystemUiController.java");
        String refresh = bodyOf(ctl, "private void refreshIconInventory()");
        assertTrue("暂停分支必须清 SelectiveClip 残留", refresh.contains("SelectiveClip.clear()"));
        assertTrue("暂停分支必须清图标隧道残留", refresh.contains("runtime.setIconTunnels(List.of())"));
        String clearScan = bodyOf(ctl, "private void clearIconScan()");
        assertTrue("清理扫描必须摘掉布局监听", clearScan.contains("unwatchIconLayout()"));
        String watch = bodyOf(ctl, "private void watchIconLayout(View root)");
        assertTrue("换根也要先摘旧监听", watch.contains("unwatchIconLayout()"));
    }

    /** 隧道重建要有等值去重；窗口更新与诊断状态不得静默失真。 */
    @Test
    public void tunnelRebuildAndWindowUpdateAreGuarded() throws Exception {
        String rt = source("PoemRuntime.java");
        String tunnels = bodyOf(rt, "void setIconTunnels(List<HoleRects.Hole> iconHoles)");
        assertTrue("setIconTunnels 必须等值去重，避免每 tick 重建", tunnels.contains("sameHoles(iconTunnelCache, iconHoles)"));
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

    /** 隧道生成审计：未勾选 → 屏幕系 TUNNEL 洞（slot -1、enabled）；勾选 → 进 setTargets。 */
    @Test
    public void unselectedIconsBecomeTunnelsAndSelectedOnesEnterTargets() throws Exception {
        String ctl = source("SystemUiController.java");
        String targets = bodyOf(ctl, "private void refreshSelectiveTargets(View container)");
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
        String hook = bodyOf(ctl, "private boolean hookDrawMethod(");
        assertTrue(hook.contains("SelectiveClip.isTarget(view)"));
        assertTrue(hook.contains("HolePuncher.isRootFast(view)"));
        assertTrue(hook.contains("HolePuncher.beginClip(canvas, view)"));
        assertTrue(hook.contains("HolePuncher.endClip(canvas, saved)"));
    }

    @Test
    public void clipBoundsUseTargetOrigin() throws Exception {
        String text = source("SelectiveClip.java");
        String begin = bodyOf(text, "static int beginClip(");
        assertTrue(begin.contains("getLocationOnScreen"));
        assertTrue(begin.contains("targetLocation[0]"));
    }
}
