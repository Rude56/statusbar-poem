package io.github.rude56.poemstatus;

import org.junit.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Properties;
import java.util.regex.Pattern;

import static org.junit.Assert.*;

/** Android / Xposed integration contracts not exercised by host-side behavior tests. */
public class ArchitectureGuardTest {
    private static final Path SRC = Path.of("src/main/java/io/github/rude56/poemstatus");
    private static final Path XPOSED = Path.of("src/main/resources/META-INF/xposed");

    @Test public void moduleDeclaresOnlySystemUiAndNoNetworkPermission() throws IOException {
        assertEquals(List.of("com.android.systemui"), Files.readAllLines(XPOSED.resolve("scope.list")));
        assertEquals(List.of("io.github.rude56.poemstatus.ModuleMain"), Files.readAllLines(XPOSED.resolve("java_init.list")));
        Properties props = new Properties();
        try (var in = Files.newInputStream(XPOSED.resolve("module.prop"))) { props.load(in); }
        assertEquals("true", props.getProperty("staticScope"));
        assertEquals("101", props.getProperty("minApiVersion"));
        assertEquals("102", props.getProperty("targetApiVersion"));
        assertEquals("com.android.systemui", FeatureAudit.SCOPE_PACKAGE);
        assertFalse(Files.readString(Path.of("src/main/AndroidManifest.xml")).contains("android.permission.INTERNET"));
    }

    @Test public void iconSettingsAreReachableAndPlayingCardUsesTheActivePalette() throws IOException {
        assertTrue(source("MainActivity.kt").contains("entry<Route.IconOcclusion>"));
        assertTrue(source("ui/screen/settings/SettingsScreen.kt").contains("navigator.push(Route.IconOcclusion)"));
        String card = method(source("ui/screen/home/HomeMiuix.kt"), "fun StatusCardMiuix(");
        assertTrue(card.contains("val monet = isDynamicColor"));
        assertTrue(card.contains("if (monet) colorScheme.primaryContainer"));
        assertTrue(card.contains("if (monet) colorScheme.onPrimaryContainer"));
    }

    @Test public void settingsParseTheCatalogAndChoicesOutsideLazyRows() throws IOException {
        String screen = method(source("ui/screen/settings/IconOcclusionScreen.kt"), "fun IconOcclusionScreen()");
        assertTrue(method(screen, "remember(savedCatalog, liveIcons)").contains("IconOcclusion.displayCatalog("));
        assertTrue(method(screen, "remember(choices)").contains("IconOcclusion.selection(choices)"));
        String rows = method(screen, "LazyColumn(");
        assertTrue(rows.contains("selection.test(key)"));
        assertFalse(rows.contains("IconOcclusion.selected(choices,"));
        assertTrue(rows.contains("IconOcclusion.withChoice(next.iconOcclusion, key, enabled)"));
    }

    @Test public void frameAndDrawReadPreparedState() throws IOException {
        String runtime = source("PoemRuntime.java");
        String clip = source("SelectiveClip.java");
        String hot = method(runtime, "void updateFrame(") + method(runtime, "void publishPosition(")
                + method(runtime, "void onDraw(") + method(source("SystemUiController.java"), "void onFrame(")
                + method(runtime, "void updateOcclusion(") + method(clip, "void updateSegments(")
                + method(clip, "void invalidateRange(") + method(clip, "void invalidateViews(");
        for (String eventOnly : List.of("prepareOcclusion(", "refreshSelectiveTargets(", "iconScanner.scan(",
                "collectDynamicTunnels(", "findInTree(", "setIconTunnels(")) {
            assertFalse("Event-only operation on the frame path: " + eventOnly, hot.contains(eventOnly));
        }
        assertTrue(method(clip, "void invalidateViews(").contains("getLocationOnScreen("));
        String both = method(method(clip, "void invalidateRange("), "if (had && valid)");
        assertTrue(both.contains("invalidateBand(Math.min(prevLeft, left), Math.max(prevRight, right), top, bottom)"));
        assertTrue(both.contains("return;"));
        assertFalse("No allocation, logging or tree search in frame callbacks",
                Pattern.compile("\\b(new\\s+|Log\\.|ViewTree\\.|findViewById\\s*\\()").matcher(hot).find());
        assertTrue(method(runtime, "void onDraw(").contains("inkColor.getAsInt()"));
    }

    @Test public void clipIsPerRootRestoredAndInvalidatedEveryPublishedFrame() throws IOException {
        String hook = method(source("SystemUiController.java"), "boolean hookDrawMethod(");
        assertTrue(hook.contains("HolePuncher.isRootFast(view)"));
        assertTrue(hook.matches("(?s).*finally\\s*\\{[^}]*HolePuncher\\.endClip\\(.*"));
        String hole = source("HolePuncher.java");
        assertTrue(method(hole, "int beginClip(").contains("clipOutRect"));
        assertTrue(method(hole, "void updatePoemSegments(").contains("invalidateBox("));
        assertFalse(hole.contains("INVALIDATE_INTERVAL_MS"));
    }

    @Test public void fullscreenReadsConsumerInsetsNotTheProviderView() throws IOException {
        String watcher = method(source("FullscreenWatcher.java"), "Boolean statusBarHidden(");
        assertTrue(watcher.contains("getCurrentWindowMetrics()"));
        assertTrue(watcher.contains("isVisible(WindowInsets.Type.statusBars())"));
        assertFalse(watcher.contains("getRootWindowInsets()"));
    }

    @Test public void pushTintSuppressesFallbackSamplingNotLockscreenSampling() throws IOException {
        String sampler = source("ColorSampler.java");
        assertTrue(method(sampler, "void startTracking(").matches("(?s).*!system\\.needsFallback\\(\\).*?return;.*?sampleFallback\\(\\);.*"));
        String sample = method(sampler, "void sampleFallback(");
        String locked = method(sample, "if (system.isLockedMode())");
        assertTrue("Locked hosts must be sampled before the desktop signal check",
                sample.indexOf("if (system.isLockedMode())") < sample.indexOf("if (system.hasSignal())"));
        assertTrue(locked.contains("readClockColor(host)"));
        assertFalse(locked.contains("readLightStatusBars("));
        assertTrue(locked.matches("(?s).*postDelayed\\(fallbackSample, SAMPLE_INTERVAL_MS\\);\\s*return;\\s*"));
        String signalled = method(sample, "if (system.hasSignal())");
        assertTrue(signalled.matches("\\s*stopTracking\\(\\);\\s*return;\\s*"));
        assertTrue(sample.indexOf("if (system.hasSignal())") < sample.indexOf("ColorResolver.resolveFallback("));
        assertTrue(method(sampler, "void stopTracking(").contains("removeCallbacks(fallbackSample)"));
    }

    private static String source(String name) throws IOException {
        return Files.readString(SRC.resolve(name)).replaceAll("(?s)/\\*.*?\\*/|(?m)//[^\\n]*", " ");
    }

    private static String method(String source, String signature) {
        int start = source.indexOf(signature);
        assertTrue("Missing " + signature, start >= 0);
        int open = source.indexOf('{', start), depth = 1;
        assertTrue("Missing method body", open >= 0);
        for (int i = open + 1; i < source.length(); i++) {
            if (source.charAt(i) == '{') depth++;
            if (source.charAt(i) == '}' && --depth == 0) return source.substring(open + 1, i);
        }
        throw new AssertionError("Unclosed " + signature);
    }
}
