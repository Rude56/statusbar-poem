package io.github.rude56.poemstatus;

import org.junit.Test;

import static org.junit.Assert.*;

public class HoleGeometryTest {
    @Test public void twoPortalsSplitWithoutLosingOrOverlappingText() {
        var holes = HoleRects.parse("400:500:wormhole,900:1000:wormhole");
        float[] s = new float[3], t = new float[3], w = new float[3];
        for (float left = 1150; left >= -1000; left -= 5) {
            int n = HoleRects.wormholeSegments(holes, left, left + 1000, 0, s, t, w, s.length);
            float cursor = left;
            for (int i = 0; i < n; i++) {
                assertEquals(cursor, t[i], 0f);
                assertTrue(w[i] > 0);
                float shift = (t[i] < 1000 ? 100 : 0) + (t[i] < 600 ? 100 : 0);
                assertEquals(t[i] - shift, s[i], 0f);
                for (var h : holes) assertTrue(s[i] + w[i] <= h.left || s[i] >= h.right);
                if (i > 0) assertTrue(s[i - 1] + w[i - 1] <= s[i]);
                cursor += w[i];
            }
            assertEquals(left + 1000, cursor, 0f);
        }
    }

    @Test public void disabledHoleStillReservesItsSavedRange() {
        var holes = HoleRects.parse("10:20:tunnel:3:0,40:50:wormhole:1:1");
        assertEquals(3, HoleRects.firstOverlap(holes, 12, 25, -1).slot);
        assertNull(HoleRects.firstOverlap(holes, 12, 25, 3));
        assertNull(HoleRects.firstOverlap(holes, 20, 40, -1));
    }
}
