package io.github.rude56.poemstatus;

import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.assertEquals;

public class PlaybackTraceTest {
    @Test public void resumeKeepsItsRecordingLocalNumberAndNextPoemUsesANewOne() {
        List<String> lines = new ArrayList<>();
        PlaybackTrace trace = new PlaybackTrace(lines::add);
        trace.initial(PoemEngine.State.CRAWL, "", 25);
        trace.pause("lockscreen", 29);
        trace.crawl(true, 29);
        trace.pause("view-replaced", 32);
        trace.crawl(true, 32);
        trace.clock(false, 10_000);
        trace.crawl(false, 0);
        assertEquals(List.of("PLAY initial phase=CRAWL play=1 progress=25%",
                "PLAY pause reason=lockscreen play=1 progress=29%",
                "PLAY resume-same play=1 progress=29%",
                "PLAY pause reason=view-replaced play=1 progress=32%",
                "PLAY resume-same play=1 progress=32%", "PLAY clock-start remainingMs=10000",
                "PLAY new-poem play=2 progress=0%"), lines);
    }

    @Test public void lockAndWakeAreVisibleEvenWhenPlaybackDoesNotPause() {
        List<String> lines = new ArrayList<>();
        PlaybackTrace trace = new PlaybackTrace(lines::add);
        trace.screen(true, false);
        trace.screen(true, true);
        trace.screen(true, true);
        trace.screen(false, true);
        trace.screen(true, true);
        trace.screen(true, false);
        assertEquals(List.of("SCREEN mode=unlocked", "SCREEN mode=locked", "SCREEN mode=non-interactive",
                "SCREEN mode=locked", "SCREEN mode=unlocked"), lines);
    }

    @Test public void repeatedFullscreenAndAppObservationsDoNotFloodTheLog() {
        List<String> lines = new ArrayList<>();
        PlaybackTrace trace = new PlaybackTrace(lines::add);
        trace.pauseApp(false);
        trace.pauseApp(false);
        trace.pauseApp(true);
        trace.pauseApp(true);
        trace.statusBarHidden(null);
        trace.statusBarHidden(null);
        trace.statusBarHidden(true);
        trace.statusBarHidden(true);
        trace.statusBarHidden(false);
        assertEquals(List.of("FG pauseAppMatched=false", "FG pauseAppMatched=true",
                "SCREEN statusBar=unknown source=window-metrics", "SCREEN statusBar=hidden source=window-metrics",
                "SCREEN statusBar=shown source=window-metrics"), lines);
    }
}
