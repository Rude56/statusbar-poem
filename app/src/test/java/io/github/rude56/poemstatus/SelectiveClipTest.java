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
        assertTrue(setStatus.contains("SelectiveClip.clear()"));
        assertTrue(setStatus.contains("selectiveClipEnabled = false"));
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
