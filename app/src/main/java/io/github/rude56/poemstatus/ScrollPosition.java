package io.github.rude56.poemstatus;

/** Logical horizontal position, before the wormhole mapping. */
record ScrollPosition(int width, float finishLeft, int originX, float left, float bobOffsetPx) {
    float leftIn(int newWidth, float newFinishLeft, int newOriginX) {
        if (width == newWidth) return left + originX - newOriginX;
        return newWidth - fraction(width, finishLeft, left) * (newWidth - newFinishLeft);
    }

    static float fraction(int width, float finishLeft, float left) {
        float distance = width - finishLeft;
        float fraction = distance > 0f ? (width - left) / distance : 0f;
        return Math.max(0f, Math.min(1f, fraction));
    }
}
