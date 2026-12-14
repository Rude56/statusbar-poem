package io.github.rude56.poemstatus;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class ColorResolverTest {
    private static final int WHITE = ColorResolver.DEFAULT_LIGHT_TEXT, BLACK = ColorResolver.DEFAULT_DARK_TEXT;
    private static final int DARK_ICONS = TintState.APPEARANCE_LIGHT_STATUS_BARS;

    private static ColorResolver.Result fallback(int clock, Boolean appearance, int text) {
        return ColorResolver.resolveFallback(() -> clock, () -> appearance, () -> text);
    }

    @Test
    public void resolutionOnlyReadsFallbacksUntilAUsableColorIsFound() {
        var clock = ColorResolver.resolveFallback(() -> 0xff332211,
                () -> { throw new AssertionError("Window must not be read"); },
                () -> { throw new AssertionError("View text must not be read"); });
        assertEquals(ColorResolver.Source.CLOCK, clock.source);
        var appearance = ColorResolver.resolveFallback(() -> 0, () -> true,
                () -> { throw new AssertionError("View text must not be read"); });
        assertEquals(ColorResolver.Source.APPEARANCE, appearance.source);
        assertEquals(BLACK, appearance.color);
    }

    @Test
    public void tintOnlyBurstUsesLatestActualShadeOnNextDraw() {
        TintState tint = new TintState();
        tint.set(0x00ffffff);
        assertFalse(tint.hasSignal());
        assertEquals(0xff224466, tint.colorForDraw(0xff224466));
        for (int shade = 1; shade < 255; shade++) tint.set(BLACK | shade * 0x010101);
        tint.set(0xffaaccee);
        assertTrue(tint.hasSignal());
        assertNull(tint.drawnSource()); // Pushes neither draw nor enqueue intermediate shades.
        assertEquals(0xffaaccee, tint.colorForDraw(BLACK));
        assertEquals(ColorResolver.Source.TINT, tint.drawnSource());
        tint.set(0x00ffffff);
        assertEquals(0xffaaccee, tint.colorForDraw(BLACK));
    }

    @Test
    public void appearanceSupersedesOldTintAndStaleClockInBothDirections() {
        TintState tint = new TintState();
        tint.set(WHITE);
        assertEquals(WHITE, tint.colorForDraw(BLACK));
        tint.setAppearance(DARK_ICONS);
        assertEquals(BLACK, tint.colorForDraw(WHITE));
        assertEquals(ColorResolver.Source.APPEARANCE, tint.drawnSource());
        tint.set(BLACK);
        assertEquals(BLACK, tint.colorForDraw(WHITE));
        assertEquals(ColorResolver.Source.TINT, tint.drawnSource());
        tint.setAppearance(0);
        assertEquals(WHITE, tint.colorForDraw(BLACK));
    }

    @Test
    public void lateAnimatedShadesDoNotFlashAfterAppearanceWasAlreadyDrawn() {
        TintState tint = new TintState();
        tint.setAppearance(DARK_ICONS);
        assertEquals(BLACK, tint.colorForDraw(WHITE));
        for (int shade : new int[]{0xffeeeeee, 0xff777777, 0xff666666, 0xff444444, 0xff213344}) {
            tint.set(shade);
            assertEquals(BLACK, tint.colorForDraw(WHITE));
        }
        assertEquals(0xff213344, tint.colorForDraw(WHITE)); // Native custom endpoint, not forced black.
        assertEquals(ColorResolver.Source.TINT, tint.drawnSource());
    }

    @Test
    public void rapidReversalAndResumeUseOnlyLatestSignals() {
        TintState tint = new TintState();
        tint.setAppearance(0);
        tint.setAppearance(DARK_ICONS);
        tint.setAppearance(0);
        assertEquals(WHITE, tint.colorForDraw(BLACK));
        tint.setAppearance(DARK_ICONS);
        tint.set(0xff112244);
        tint.beginDrawing(); // While off, arrivals had no draw side effects.
        assertEquals(0xff112244, tint.colorForDraw(WHITE));
        tint.setAppearance(0);
        assertEquals(WHITE, tint.colorForDraw(BLACK));
        tint.set(0xffdddddd);
        assertEquals(WHITE, tint.colorForDraw(BLACK));
        tint.setAppearance(DARK_ICONS); // Discard a pending light candidate.
        assertEquals(BLACK, tint.colorForDraw(WHITE));
        tint.set(BLACK);
        assertEquals(BLACK, tint.colorForDraw(WHITE));
        assertEquals(ColorResolver.Source.TINT, tint.drawnSource());
    }

    @Test
    public void localFallbackStillUsesClockWindowOrTextWithoutHooks() {
        assertEquals(0xff333333, fallback(0xff333333, null, 0).color);
        assertEquals(WHITE, fallback(0, false, 0).color);
        assertEquals(BLACK, fallback(0, true, 0).color);
        assertEquals(ColorResolver.Source.MODULE_TEXT, fallback(0, null, 0xff202020).source);
        assertEquals(0xff202020, fallback(0, null, 0xff202020).color);
        assertEquals(ColorResolver.Source.DEFAULT, fallback(0, null, 0).source);
        assertEquals(WHITE, fallback(0, null, 0).color);
    }

    @Test
    public void appearanceReaderCachesInheritedPrivateAndMissingOemMembers() throws Exception {
        class Region { private int getAppearance() { return DARK_ICONS; } }
        class VendorRegion extends Region {}
        int[] lookups = {0};
        var readers = Reflect.byReceiver(Object.class, type -> {
            lookups[0]++;
            return Reflect.noArgMethod(type, "getAppearance");
        });
        VendorRegion region = new VendorRegion();
        assertEquals(DARK_ICONS, readers.apply(region).invoke(region));
        assertEquals(readers.apply(region), readers.apply(new VendorRegion()));
        assertNull(readers.apply("missing"));
        assertNull(readers.apply("still missing"));
        assertEquals(3, lookups[0]); // Base, concrete region, unsupported type.
    }

    @Test
    public void diagnosticFormat() {
        String d = new ColorResolver.Result(WHITE, ColorResolver.Source.TINT, false).diagnostic();
        assertTrue(d.startsWith("POEM-COLOR src=tint"));
        assertTrue(d.contains("bg=dark"));
        assertTrue(d.contains("light=false"));
        assertTrue(d.contains("fg=#FFFFFFFF"));
    }

    @Test
    public void luminanceAndLightDetection() {
        assertFalse(ColorResolver.isLightBackgroundFor(0xFFFFFFFF));
        assertTrue(ColorResolver.isLightBackgroundFor(0xFF000000));
        assertTrue(ColorResolver.luminance(0xFFFFFFFF) > 0.9f);
        assertTrue(ColorResolver.luminance(0xFF000000) < 0.1f);
        assertTrue(ColorResolver.isUsableTextColor(0xFFFFFFFF));
        assertFalse(ColorResolver.isUsableTextColor(0));
        assertFalse(ColorResolver.isUsableTextColor(0x00FFFFFF));
    }
}
