package io.github.rude56.poemstatus;

import org.junit.Test;
import java.util.List;
import static org.junit.Assert.*;

public class OcclusionCoverageTest {
    private static final int BAR = 1440, TEXT = 1284;
    private static final int CAP = (HoleRects.MAX_HOLES + 1) * (HoleRects.MAX_HOLES + 1);
    private final float[] screen = new float[CAP], text = new float[CAP], widths = new float[CAP];
    private final float[] left = new float[CAP], right = new float[CAP];
    private final float[] drawnLeft = new float[CAP], drawnRight = new float[CAP];

    @Test public void occlusionMatchesDrawingAcrossOriginsAndHoleModes() {
        for (String spec : List.of("", "170:270:wormhole", "150:450:wormhole", "600:900:tunnel",
                "170:270:wormhole,1070:1170:tunnel", "200:300:wormhole,900:1000:wormhole,1200:1300:tunnel")) {
            List<HoleRects.Hole> holes = HoleRects.parse(spec);
            for (int x : new int[]{0, 137, 320}) {
                for (float track = BAR; track > -TEXT - 8; track -= 7.3f) checkFrame(holes, x, track);
            }
        }
    }

    private void checkFrame(List<HoleRects.Hole> holes, int origin, float track) {
        int segments = HoleRects.wormholeSegments(holes, track, track + TEXT, origin, screen, text, widths, CAP);
        int n = HoleRects.visibleSegments(holes, screen, widths, segments, track, track + TEXT,
                origin, BAR, left, right);
        float actualWidth = 0;
        for (int i = 0; i < n; i++) {
            assertTrue(left[i] >= origin && right[i] <= origin + BAR && right[i] > left[i]);
            if (i > 0) assertTrue(left[i] >= right[i - 1] - 0.01f);
            actualWidth += right[i] - left[i];
        }
        int drawn = 0;
        for (int i = 0; i < Math.max(1, segments); i++) {
            float l = origin + (segments > 0 ? screen[i] : track);
            float r = l + (segments > 0 ? widths[i] : TEXT);
            drawn = HoleRects.subtractTunnels(holes, l, r, drawnLeft, drawnRight, drawn);
        }
        float expectedWidth = 0;
        for (int i = 0; i < drawn; i++) {
            float l = Math.max(origin, drawnLeft[i]), r = Math.min(origin + BAR, drawnRight[i]);
            if (r <= l) continue;
            float covered = 0;
            for (int j = 0; j < n; j++) covered += Math.max(0f, Math.min(r, right[j]) - Math.max(l, left[j]));
            assertEquals(r - l, covered, 0.01f);
            expectedWidth += r - l;
        }
        assertEquals(expectedWidth, actualWidth, 0.01f);
    }

    @Test public void tunnelLeavesNativeContentVisibleAndOffscreenTextCutsNothing() {
        var holes = List.of(new HoleRects.Hole(600, 900, HoleRects.Mode.TUNNEL));
        int n = HoleRects.visibleSegments(holes, null, null, 0, 100f, 1000f, 0, BAR, left, right);
        assertEquals(2, n);
        assertEquals(100f, left[0], 0f); assertEquals(600f, right[0], 0f);
        assertEquals(900f, left[1], 0f); assertEquals(1000f, right[1], 0f);
        assertEquals(0, HoleRects.visibleSegments(holes, null, null, 0, -TEXT, 0, 0, BAR, left, right));
    }
}
