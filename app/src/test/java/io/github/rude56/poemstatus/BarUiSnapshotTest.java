package io.github.rude56.poemstatus;

import org.junit.Test;
import static org.junit.Assert.*;

public class BarUiSnapshotTest {
    @Test public void clippingAFullPageDoesNotMakeItATopBar() {
        assertFalse(BarUiSnapshot.fitsTop(1920, 0, 48, 96)); // Same visible rect as the real header below.
        assertTrue(BarUiSnapshot.fitsTop(48, 0, 48, 96));
        assertFalse(BarUiSnapshot.fitsTop(48, 120, 168, 96));
    }

    @Test public void absentAnchorsStillReturnTheirReasonsWithoutAWindowService() {
        var rows = BarUiSnapshot.sample(null, null, null);
        for (String src : new String[]{"bar", "lock", "header"})
            assertTrue(rows.contains("BAR-NOTE src=" + src + " reason=no-host"));
        assertTrue(rows.stream().anyMatch(row -> row.startsWith("BAR-NOTE src=island reason=")));
    }
}
