package io.github.rude56.poemstatus;

/** Layer policy independent of the clipping backend. */
final class LockscreenLayer {
    private LockscreenLayer() {}
    static boolean aboveContent(boolean locked, boolean selective) {
        return locked || !selective;
    }
}
