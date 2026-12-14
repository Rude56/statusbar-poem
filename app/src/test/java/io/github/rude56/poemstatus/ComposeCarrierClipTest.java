package io.github.rude56.poemstatus;

import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.Assert.*;

public class ComposeCarrierClipTest {
    private static String source() throws Exception {
        return Files.readString(Path.of("src/main/java/io/github/rude56/poemstatus/ComposeCarrierClip.java"),
                StandardCharsets.UTF_8);
    }

    private static String body(String source, String signature) {
        int start = source.indexOf(signature);
        assertTrue("Missing " + signature, start >= 0);
        int open = source.indexOf('{', start), depth = 1, end = open + 1;
        for (; depth > 0 && end < source.length(); end++) {
            if (source.charAt(end) == '{') depth++;
            if (source.charAt(end) == '}') depth--;
        }
        return source.substring(open + 1, end - 1);
    }

    @Test public void affineSamplesPreserveRotationScaleAndTranslation() {
        float[] matrix = new float[9];
        assertTrue(ComposeCarrierClip.affineValues(new float[]{100, 200, 100, 202,
                97, 200, 97, 202}, matrix));
        assertArrayEquals(new float[]{0, -3, 100, 2, 0, 200, 0, 0, 1}, matrix, 0);
        assertTrue(ComposeCarrierClip.affineValues(new float[]{0, 0, 1, 0, 0, 1, 1, 1}, matrix));
        assertArrayEquals(new float[]{1, 0, 0, 0, 1, 0, 0, 0, 1}, matrix, 0);
    }

    @Test public void nonAffineNonFiniteAndSingularTransformsAreRejected() {
        float[] matrix = new float[9];
        assertFalse(ComposeCarrierClip.affineValues(new float[]{0, 0, 1, 0, 0, 1, 2, 1}, matrix));
        assertFalse(ComposeCarrierClip.affineValues(new float[]{Float.NaN, 0, 1, 0, 0, 1, 1, 1}, matrix));
        assertFalse(ComposeCarrierClip.affineValues(new float[]{0, 0, 1, 0, 0, 1,
                Float.POSITIVE_INFINITY, 1}, matrix));
        assertFalse(ComposeCarrierClip.affineValues(new float[]{0, 0, 1, 1, 2, 2, 3, 3}, matrix));
    }

    @Test public void identityUsesVirtualNodeResourceAndAlwaysRecycles() throws Exception {
        String text = source();
        String resource = body(text, "boolean carrierResource(");
        assertTrue(resource.contains("host.getAccessibilityNodeProvider()"));
        assertTrue(resource.contains("createAccessibilityNodeInfo(semanticsId.getInt(node))"));
        assertTrue(resource.contains("CarrierIdentity.resourceId(info.getViewIdResourceName())"));
        assertTrue(resource.contains("finally"));
        assertTrue(resource.contains("if (info != null) info.recycle()"));
        assertFalse(resource.contains("TestTag"));
        assertTrue("Absent TestTag must reach the resource identity check",
                text.contains("tag != null && tags.contains(tag)"));
        assertFalse(text.contains("drawContext"));
        assertFalse(text.contains("getCanvas"));
    }

    @Test public void discoveryRejectsAmbiguityTruncationAndExcludesOverlay() throws Exception {
        String text = source(), find = body(text, "Target findInTree(");
        assertTrue(text.contains("VIEW_LIMIT = 384"));
        assertTrue(find.contains("queue.remove()"));
        assertTrue(find.contains("visited++ >= VIEW_LIMIT"));
        assertTrue(find.contains("visited + queue.size() >= VIEW_LIMIT"));
        assertTrue(find.contains("view == overlay"));
        assertTrue(find.contains("child.getVisibility() != View.VISIBLE"));
        assertTrue(find.contains("!child.isShown()"));
        assertTrue(find.contains("Target candidate = find(view)"));
        assertTrue(find.contains("if (discoveryRejected) return cache(mount, overlay, null, now)"));
        assertTrue(find.contains("if (found != null) return cache(mount, overlay, null, now)"));
        assertTrue(text.contains("SEMANTICS_LIMIT - (i + 1) - queue.size()"));
    }

    @Test public void cacheIsWeakAndResetDiffersFromSelectionClear() throws Exception {
        String text = source(), find = body(text, "Target findInTree(");
        assertTrue(text.contains("CACHE_MS = 1500"));
        assertTrue(text.contains("WeakReference<View> cachedMount"));
        assertTrue(text.contains("WeakReference<Target> cachedTarget"));
        assertTrue(find.contains("now - cachedAt < CACHE_MS"));
        assertTrue(find.contains("usable(cached, mount, overlay)"));
        assertEquals("select(null);", body(text, "void clear()").trim());
        String reset = body(text, "void reset()");
        assertTrue(reset.contains("clear()"));
        assertTrue(reset.contains("cachedMount.clear()"));
        assertTrue(reset.contains("cachedTarget.clear()"));
        assertTrue(reset.contains("cacheValid = false"));
    }

    @Test public void onlyExactParagraphPaintGetsTransformedClip() throws Exception {
        String text = source();
        assertTrue(text.contains("paragraphField.get(cache) == chain.getThisObject()"));
        assertTrue(text.contains("coord == target.coordinator.get()"));
        assertTrue(text.contains("SelectiveClip.beginClipWithTransform(canvas, textToScreen)"));
        assertTrue(text.contains("SelectiveClip.endClip(canvas, saved)"));
        assertFalse(text.contains("SelectiveClip.beginClipAt("));
        String drawHook = text.substring(text.indexOf("module.hook(draw).intercept"),
                text.indexOf("private boolean discoveryRejected"));
        assertFalse(drawHook.contains("beginClip"));
    }
}
