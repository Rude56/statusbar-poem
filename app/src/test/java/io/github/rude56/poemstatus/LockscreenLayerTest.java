package io.github.rude56.poemstatus;

import org.junit.Test;
import static org.junit.Assert.*;

public class LockscreenLayerTest {
    @Test public void lockscreenPoemRemainsAboveOpaqueSceneForBothBackends() {
        assertTrue(LockscreenLayer.aboveContent(true, true));
        assertTrue(LockscreenLayer.aboveContent(true, false));
    }
    @Test public void unlockingRestoresExistingSelectiveIconOrder() {
        assertFalse(LockscreenLayer.aboveContent(false, true));
        assertTrue(LockscreenLayer.aboveContent(false, false));
    }
}
