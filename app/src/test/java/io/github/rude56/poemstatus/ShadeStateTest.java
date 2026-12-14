package io.github.rude56.poemstatus;

import org.junit.Test;
import static org.junit.Assert.*;

public class ShadeStateTest {
    @Test public void legacyKeyguardAndShadeRoundTrip() {
        ShadeState state = new ShadeState();
        assertFalse(state.coversPoem(true));
        state.status(1);
        assertFalse(state.coversPoem(true));
        state.status(2);
        assertTrue(state.coversPoem(true));
        assertFalse(state.coversPoem(false));
        state.status(1);
        assertFalse(state.coversPoem(true));
        state.status(2);
        assertTrue(state.coversPoem(true));
        state.status(0);
        assertFalse(state.coversPoem(true));
    }

    @Test public void scenePartialDragCancelAndClose() {
        ShadeState state = new ShadeState();
        state.status(1);
        state.expansion(0f);
        assertFalse(state.coversPoem(true));
        state.expansion(0.001f);
        assertTrue(state.coversPoem(true));
        state.expansion(1f);
        assertTrue(state.coversPoem(true));
        state.expansion(0f);
        assertFalse(state.coversPoem(true));
        state.expansion(0.1f);
        state.expansion(0f);
        assertFalse(state.coversPoem(true));
    }

    @Test public void flowIsAuthoritativeOverDelayedStatusAndIgnoresInvalidSamples() {
        ShadeState state = new ShadeState();
        state.status(2);
        state.expansion(0f);
        assertFalse(state.coversPoem(true));
        state.expansion(Float.NaN);
        state.expansion(-1f);
        state.expansion(2f);
        state.expansion("unknown");
        assertFalse(state.coversPoem(true));
        state.expansion(0.5f);
        state.status(1);
        assertTrue(state.coversPoem(true));
        state.expansion(0f);
        assertFalse(state.coversPoem(true));
    }
}
