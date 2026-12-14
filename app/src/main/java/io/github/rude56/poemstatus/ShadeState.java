package io.github.rude56.poemstatus;

/** Independent signals: KEYGUARD's panel can be full height while neither shade is open. */
final class ShadeState {
    private int status = -1;
    private Boolean expansion;

    void status(int value) {
        if (value >= 0 && value <= 2) status = value;
    }

    void expansion(Object value) {
        if (value instanceof Boolean b) expansion = b;
        else if (value instanceof Number n) {
            float fraction = n.floatValue();
            if (Float.isFinite(fraction) && fraction >= 0f && fraction <= 1f) {
                expansion = fraction > 0f;
            }
        }
    }

    void reset() {
        status = -1;
        expansion = null;
    }

    String diagnostic() {
        return "shadeState=" + status + " shadeExpanded=" + (expansion == null ? "unknown" : expansion);
    }

    boolean coversPoem(boolean locked) {
        // Scene's actual anyExpansion is authoritative; legacy uses SHADE_LOCKED=2.
        return locked && (expansion != null ? expansion : status == 2);
    }
}
