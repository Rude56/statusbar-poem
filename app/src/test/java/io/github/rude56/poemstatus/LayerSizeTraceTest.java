package io.github.rude56.poemstatus;

import org.junit.Test;
import java.util.ArrayList;
import java.util.List;
import static org.junit.Assert.assertEquals;

public class LayerSizeTraceTest {
    @Test public void desktopAppDesktopSeparatesFontSizeFromScaleAndIgnoresRotationAndNoise() {
        var lines = new ArrayList<String>();
        var trace = new LayerSizeTrace(lines::add);
        Object layer = new Object();
        trace.record(layer, 32, 1, 0, 0, 1);
        trace.record(layer, 32.0001f, 0, 1.0001f, -1, 0);
        trace.record(layer, 32, 0, 1.33f, -1.21f, 0);
        trace.record(layer, 32, 1, 0, 0, 1);
        trace.record(layer, 40, 1, 0, 0, 1);
        assertEquals(List.of("LAYER id=1 textPx=32.0 viewScaleX=1.0 viewScaleY=1.0",
                "LAYER id=1 textPx=32.0 viewScaleX=1.33 viewScaleY=1.21",
                "LAYER id=1 textPx=32.0 viewScaleX=1.0 viewScaleY=1.0",
                "LAYER id=1 textPx=40.0 viewScaleX=1.0 viewScaleY=1.0"), lines);
    }

    @Test public void replacementAndReuseHaveStableIdsOnlyWithinTheRecording() {
        var lines = new ArrayList<String>();
        var trace = new LayerSizeTrace(lines::add);
        Object a = new Object(), b = new Object();
        for (Object layer : List.of(a, b, a)) trace.record(layer, 18, 1, 0, 0, 1);
        new LayerSizeTrace(lines::add).record(b, 18, 1, 0, 0, 1);
        assertEquals(List.of("LAYER id=1", "LAYER id=2", "LAYER id=1", "LAYER id=1"),
                lines.stream().map(s -> s.substring(0, s.indexOf(" textPx"))).toList());
    }

    @Test public void unreadableTransformIsNotReportedAsNormalAndCanRecover() {
        var lines = new ArrayList<String>();
        var trace = new LayerSizeTrace(lines::add);
        Object layer = new Object();
        for (int i = 0; i < 2; i++) trace.record(layer, 23, Float.NaN, 0, 0, Float.NaN);
        trace.record(layer, 23, 1, 0, 0, 1);
        assertEquals(List.of("LAYER id=1 textPx=23.0 viewScaleX=unknown viewScaleY=unknown",
                "LAYER id=1 textPx=23.0 viewScaleX=1.0 viewScaleY=1.0"), lines);
    }
}
