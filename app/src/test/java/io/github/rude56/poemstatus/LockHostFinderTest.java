package io.github.rude56.poemstatus;

import org.junit.Test;

import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

/**
 * The old source-audit test verified that SystemUiController mentions fallbacks.
 * After extraction, verify the extracted class exposes the contract the controller relies on.
 */
public class LockHostFinderTest {
    @Test
    public void finderExposesMountHostAndOcclusionRoot() throws Exception {
        // LockHostFinder is package-private; use reflection to confirm the methods exist.
        Class<?> type = Class.forName("io.github.rude56.poemstatus.LockHostFinder");
        assertNotNull(type.getDeclaredMethod("findLockMountHost"));
        assertNotNull(type.getDeclaredMethod("lockOccludeRoot", android.view.View.class));
    }

    @Test
    public void controllerDelegatesToFinder() throws Exception {
        String text = new String(java.nio.file.Files.readAllBytes(
                java.nio.file.Paths.get("src/main/java/io/github/rude56/poemstatus/SystemUiController.java")),
                java.nio.charset.StandardCharsets.UTF_8);
        assertTrue("控制器必须持有 LockHostFinder", text.contains("private final LockHostFinder lockHost"));
        assertTrue("控制器必须委托 lockOccludeRoot", text.contains("lockHost.lockOccludeRoot"));
        assertTrue("控制器必须委托 findLockMountHost", text.contains("lockHost.findLockMountHost()"));
    }
}