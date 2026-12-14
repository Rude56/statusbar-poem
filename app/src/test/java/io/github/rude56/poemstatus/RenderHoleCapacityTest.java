package io.github.rude56.poemstatus;

import org.junit.Test;
import java.util.ArrayList;
import java.util.List;
import static org.junit.Assert.*;

public class RenderHoleCapacityTest {
    private static HoleRects.Hole tunnel(int l, int r) {
        return new HoleRects.Hole(l, r, HoleRects.Mode.TUNNEL);
    }

    private static CrawlLayout layout(List<HoleRects.Hole> holes, int width) {
        CrawlLayout result = new CrawlLayout(new CrawlLayout.Font() {
            public float resolvePx(float sp) { return sp; }
            public CrawlLayout.Line measureLine(String s, float px) {
                return new CrawlLayout.Line(width, -10, 3);
            }
        });
        result.update("poem", 1, 1, width, 30, 0, 0, holes);
        return result;
    }

    @Test public void eightUserHolesDoNotDiscardAnyDynamicProtectionOrBandSegments() {
        List<HoleRects.Hole> users = new ArrayList<>();
        for (int i = 0; i < HoleRects.MAX_HOLES; i++) users.add(tunnel(i * 10 + 2, i * 10 + 5));
        List<HoleRects.Hole> icons = new ArrayList<>();
        // Includes a final battery beyond all 128 normal icon targets.
        for (int i = 0; i < HoleRects.MAX_DYNAMIC_HOLES; i++) icons.add(tunnel(100 + i * 10, 103 + i * 10));
        List<HoleRects.Hole> normalized = new ArrayList<>(), combined = new ArrayList<>();
        HoleRects.collectDynamicTunnels(icons, normalized);
        PoemRuntime.combineHoles(users, normalized, combined);
        CrawlLayout result = layout(combined, 1500);
        assertEquals(HoleRects.MAX_RENDER_HOLES, result.visibleHoles.size());
        float[] left = new float[HoleRects.MAX_RENDER_SEGMENTS];
        float[] right = new float[left.length];
        int count = HoleRects.visibleSegments(result.visibleHoles, null, null, 0, 0, 1500,
                0, 1500, left, right);
        assertEquals(HoleRects.MAX_RENDER_HOLES + 1, count);
        HolePuncher.Band band = new HolePuncher.Band();
        band.set(left, right, count, 0, 30);
        assertEquals(count, band.count);
        for (HoleRects.Hole icon : icons) {
            for (int i = 0; i < count; i++) {
                assertTrue("poem overlaps a protected icon", right[i] <= icon.left || left[i] >= icon.right);
            }
        }
    }

    @Test public void capacityPressureMergesProtectionWithoutDroppingAnyOriginalRange() {
        List<HoleRects.Hole> input = new ArrayList<>(), normalized = new ArrayList<>();
        for (int i = 0; i < 600; i++) input.add(tunnel(i * 10, i * 10 + 3));
        HoleRects.collectDynamicTunnels(input, normalized);
        assertEquals(HoleRects.MAX_DYNAMIC_HOLES, normalized.size());
        for (HoleRects.Hole original : input) {
            assertTrue(normalized.stream().anyMatch(h -> h.left <= original.left && h.right >= original.right));
        }
        for (int i = 1; i < normalized.size(); i++) assertTrue(normalized.get(i - 1).right < normalized.get(i).left);
    }

    @Test public void repeatedOrResegmentedTunnelsPublishOnlyChangesInCoverage() {
        PoemRuntime runtime = new PoemRuntime(() -> 0);
        var input = new ArrayList<>(List.of(tunnel(20, 30), tunnel(0, 10), tunnel(10, 20)));
        assertTrue(runtime.setIconTunnels(input));
        assertFalse(runtime.setIconTunnels(List.of(tunnel(20, 30), tunnel(0, 10), tunnel(10, 20))));
        assertFalse(runtime.setIconTunnels(List.of(tunnel(0, 30))));
        assertFalse(runtime.setIconTunnels(input));
        input.set(0, tunnel(25, 35));
        assertTrue(runtime.setIconTunnels(input));
        assertFalse(runtime.setIconTunnels(List.of(tunnel(0, 20), tunnel(25, 35))));
        input.clear();
        assertTrue(runtime.setIconTunnels(input));
        assertFalse(runtime.setIconTunnels(null));
        assertTrue(runtime.setIconTunnels(List.of(tunnel(0, 30))));
        runtime.restoreModules();
        assertTrue(runtime.setIconTunnels(List.of(tunnel(0, 30))));
    }

    @Test public void disabledAndInvalidRangesDoNotKeepOldProtection() {
        PoemRuntime runtime = new PoemRuntime(() -> 0);
        HoleRects.Hole active = tunnel(5, 15);
        assertTrue(runtime.setIconTunnels(List.of(active)));
        assertTrue(runtime.setIconTunnels(List.of(active.withEnabled(false))));
        assertFalse(runtime.setIconTunnels(List.of(tunnel(10, 10))));
        assertTrue(runtime.setIconTunnels(List.of(active)));
        assertTrue(runtime.setIconTunnels(null));
    }

    @Test public void overlappingAndAdjacentProtectionUnionsAreTunnels() {
        List<HoleRects.Hole> result = new ArrayList<>();
        HoleRects.collectDynamicTunnels(List.of(tunnel(20, 30), tunnel(0, 10), tunnel(10, 20)), result);
        assertEquals(1, result.size());
        assertEquals(0, result.get(0).left);
        assertEquals(30, result.get(0).right);
        assertFalse(result.get(0).isWormhole());
        assertEquals("configuration slot limit remains unchanged", 8, HoleRects.MAX_HOLES);
    }
}
