package io.github.rude56.poemstatus;

import org.junit.Test;
import static org.junit.Assert.*;

public class LockBarVisibilityTest {
    @Test public void hideAndShowOnlyNotifyOnEdges() {
        LockBarVisibility bar = new LockBarVisibility();
        assertFalse(bar.update(true, true, 1f));
        assertTrue(bar.update(false, true, 1f));
        assertTrue(bar.hidden());
        assertFalse(bar.update(false, true, 1f));
        assertTrue(bar.update(true, true, 1f));
        assertFalse(bar.hidden());
    }

    @Test public void transparentHeaderPausesButDetachedHeaderDoesNot() {
        LockBarVisibility bar = new LockBarVisibility();
        assertFalse(bar.update(true, true, 0.5f));
        assertTrue(bar.update(true, true, 0f));
        assertTrue(bar.hidden());
        assertTrue(bar.update(false, false, 0f));
        assertFalse(bar.hidden());
        assertFalse(bar.update(true, true, 1f));
    }
}
