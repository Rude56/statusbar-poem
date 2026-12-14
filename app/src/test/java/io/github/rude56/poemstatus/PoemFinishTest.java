package io.github.rude56.poemstatus;

import org.junit.Test;

import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class PoemFinishTest {
    private static final int BAR_W = 1440;
    private static final int CAP = 32;
    private static final float[] S = new float[CAP];
    private static final float[] T = new float[CAP];
    private static final float[] W = new float[CAP];
    private static boolean hasVisiblePixel(List<HoleRects.Hole> holes, float left, float textWidth) {
        int n = HoleRects.wormholeSegments(holes, left, left + textWidth, 0, S, T, W, CAP);
        if (n <= 0) {
            return left + textWidth > 0f && left < BAR_W;
        }
        for (int i = 0; i < n; i++) {
            if (W[i] <= 0f) {
                continue;
            }
            float l = Math.max(S[i], 0f);
            float r = Math.min(S[i] + W[i], (float) BAR_W);
            if (r > l) {
                return true;
            }
        }
        return false;
    }

    private static void assertFinishMatchesReality(String holesRaw, float textWidth) {
        List<HoleRects.Hole> holes = HoleRects.parse(holesRaw);
        float predicted = HoleRects.finishLeft(holes, textWidth);

        float lastVisible = Float.NaN;
        for (float left = BAR_W; left > -textWidth - 400f; left -= 0.5f) {
            if (hasVisiblePixel(holes, left, textWidth)) {
                lastVisible = left;
            } else if (!Float.isNaN(lastVisible)) {
                break;
            }
        }
        assertTrue("这条配置下应当能扫到可见帧", !Float.isNaN(lastVisible));
        assertEquals("结束判据与实际最后一个可见帧不一致（洞=" + holesRaw
                        + "，文字宽=" + textWidth + "）",
                lastVisible, predicted, 1.0f);
    }
    @Test public void finishMatchesLastVisibleTextAcrossHoleLayouts() {
        for (String raw : List.of("", "170:270:wormhole", "200:1200:wormhole",
                "100:300:wormhole,900:1200:wormhole", "670:1280:wormhole,100:300:tunnel")) {
            assertFinishMatchesReality(raw, 800f);
        }
        assertFinishMatchesReality("670:1280:wormhole", 60f);
    }

    @Test public void tunnelsDoNotShortenTheCrawl() {
        assertEquals(-800f, HoleRects.finishLeft(HoleRects.parse("100:900:tunnel"), 800f), 0f);
        assertEquals(0f, HoleRects.finishLeft(null, 0f), 0f);
    }
}
