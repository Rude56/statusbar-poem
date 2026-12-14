package io.github.rude56.poemstatus;

import org.junit.Test;

import java.util.List;

import static org.junit.Assert.*;

public class CrawlLayoutTest {
    private static final String TEXT = "同一句诗";
    private static final float DELTA = .001f;

    // The font adapter stands in for Android Resources and Paint, not the layout or progress logic.
    private static final class HostFont implements CrawlLayout.Font {
        final CrawlLayout layout = new CrawlLayout(this);
        int conversions, measurements;
        float hostPx = 52, density = 4, scale = 1;
        int width = 1440, height = 112, originX;

        @Override public float resolvePx(float sp) {
            assertEquals(13f, sp, 0f);
            conversions++;
            return hostPx;
        }

        @Override public CrawlLayout.Line measureLine(String text, float px) {
            measurements++;
            return new CrawlLayout.Line(px * text.length(), -.75f * px, .25f * px);
        }

        void compact() { hostPx = 39; density = 3; width = 1080; height = 84; }
        void desktop() { hostPx = 52; density = 4; width = 1440; height = 112; }

        boolean update(String text) {
            return layout.update(text, density, scale, width, height, originX, 0, List.of());
        }
    }

    @Test public void densityRoundTripPreservesProgressAndUpdatesBothClippingEdges() {
        HostFont host = new HostFont();
        CrawlLayout layout = host.layout;
        host.update(TEXT);
        assertEquals(1440, layout.leftFor(null), DELTA);
        ScrollPosition desktop = layout.position(616f, .5f); // Halfway, including the text's tail.
        host.compact();
        assertTrue(host.update(TEXT));
        float left = layout.leftFor(desktop);
        assertEquals(462f, left, DELTA);
        assertEquals(-156f, layout.finishLeft, DELTA);
        assertEquals(618f, layout.right(left), DELTA);
        float baseline = layout.baseline(desktop.bobOffsetPx());
        assertEquals(23f, layout.top(baseline), DELTA);
        assertEquals(62f, layout.bottom(baseline), DELTA);
        ScrollPosition compact = layout.position(left, desktop.bobOffsetPx());
        host.desktop();
        host.update(TEXT);
        assertEquals(616f, layout.leftFor(compact), DELTA);
        assertEquals(824f, layout.right(616f), DELTA);
        assertEquals(30.5f, layout.top(layout.baseline(.5f)), DELTA);
        assertEquals(82.5f, layout.bottom(layout.baseline(.5f)), DELTA);
    }

    @Test public void fontScaleOnlyUsesSystemResultAndSameWidthKeepsScreenCoordinate() {
        HostFont host = new HostFont();
        host.update(TEXT);
        ScrollPosition before = host.layout.position(300, 0);
        host.scale = 1.5f;
        host.hostPx = 68.5f; // A platform-supplied, non-linear SP result, not 52 * 1.5.
        assertTrue(host.update(TEXT));
        assertEquals(300, host.layout.leftFor(before), DELTA);
        assertEquals(574, host.layout.right(300), DELTA);
        assertEquals((112 - 68.5f) / 2, host.layout.top(host.layout.baseline(0)), DELTA);
        host.originX = 12;
        assertTrue(host.update(TEXT));
        assertEquals(300, host.layout.leftFor(before) + host.originX, DELTA);
        assertEquals(2, host.measurements);
    }

    @Test public void duplicateEventsAndUnchangedStyleDoNotRemeasureOrRebase() {
        HostFont host = new HostFont();
        assertTrue(host.update(TEXT));
        assertFalse(host.update(TEXT));
        host.width -= 100;
        assertTrue(host.update(TEXT));
        assertFalse(host.update(TEXT));
        assertEquals(1, host.conversions);
        assertEquals(1, host.measurements);
        assertTrue(host.update("另一首"));
        assertEquals(1, host.conversions);
        assertEquals(2, host.measurements);
        host.layout.hostChanged();
        assertFalse(host.update("另一首")); // Re-read the new host, no rebase if the result is identical.
        assertEquals(2, host.conversions);
        assertEquals(2, host.measurements);
    }

    @Test public void finishAndClippingUseOnlyThePartOfAWormholeInsideTheHost() {
        HostFont host = new HostFont();
        CrawlLayout layout = host.layout;
        var holes = HoleRects.parse("0:120:wormhole,350:99999:wormhole");
        layout.update(TEXT, 4, 1, 300, 84, 100, 0, holes); // Screen [100, 400).
        assertEquals(20 + 50 - 208, layout.finishLeft, DELTA);
        ScrollPosition before = layout.position(200, 0);
        host.hostPx = 39;
        layout.update(TEXT, 3, 1, 300, 84, 100, 0, holes);
        assertEquals(20 + 50 - 156, layout.finishLeft, DELTA);
        float left = layout.leftFor(before);
        float[] s = new float[3], t = new float[3], w = new float[3];
        int n = HoleRects.wormholeSegments(layout.visibleHoles, left, layout.right(left),
                layout.screenOriginX, s, t, w, s.length);
        float[] clipL = new float[3], clipR = new float[3];
        assertEquals(1, HoleRects.visibleSegments(layout.visibleHoles, s, w, n, left, layout.right(left),
                layout.screenOriginX, layout.width, clipL, clipR));
        assertEquals(250, clipL[0], DELTA);
        assertEquals(350, clipR[0], DELTA);

        layout.update(TEXT, 3, 1, 300, 84, 0, 0, holes);
        assertEquals(120 - 156, layout.finishLeft, DELTA); // Right hole is now entirely outside.
        layout.update(TEXT, 3, 1, 300, 84, 100, 0, holes);
        assertEquals(20 + 50 - 156, layout.finishLeft, DELTA);
    }

    @Test public void pausedDensityChangeResumesSamePoemAtNewSizeWithoutAnExtraStart() {
        HostFont font = new HostFont();
        class PlaybackHost implements PoemEngine.Host {
            int starts;
            float left;
            ScrollPosition frozen;
            @Override public boolean startCrawl(PoemItem poem, int speedPx) {
                starts++;
                font.update(poem.text);
                left = font.layout.leftFor(frozen);
                return true;
            }
            @Override public void suspendCrawl() { frozen = font.layout.position(left, 0); }
            @Override public void stopCrawl() { frozen = null; }
            @Override public void restoreModules() {}
            @Override public void requestPlaybackCheck() {}
            @Override public void scheduleClock(long ms) {}
            @Override public void cancelClock() {}
            @Override public void onStateChanged(PoemEngine.State state) {}
        }
        PlaybackHost host = new PlaybackHost();
        PoemEngine engine = new PoemEngine(host, () -> 0);
        PoemConfig config = new PoemConfig();
        config.enabled = true;
        config.orderMode = "sequential";
        engine.configure(config, List.of(new PoemItem("a", TEXT, true), new PoemItem("b", "别的诗", true)));
        engine.tick(false, "");
        host.left = 616;
        engine.tick(true, "screen-off");
        font.compact();
        engine.tick(true, "screen-off");
        assertFalse(engine.frameCallbackActive());
        assertEquals(1, font.measurements);
        assertEquals(1, host.starts);
        engine.tick(false, "");
        engine.tick(false, "");
        assertEquals("a", engine.currentPoem().id);
        assertEquals(2, host.starts);
        assertEquals(462, host.left, DELTA);
        assertEquals(156, font.layout.right(host.left) - host.left, DELTA);
    }
}
