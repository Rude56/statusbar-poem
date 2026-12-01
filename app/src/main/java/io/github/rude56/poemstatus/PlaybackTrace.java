package io.github.rude56.poemstatus;

import java.util.function.Consumer;

/** Diagnostic labels are scoped to one recording; never include poem IDs or app names. */
final class PlaybackTrace {
    private final Consumer<String> output;
    final LayerSizeTrace layerSize;
    private int play;
    private String barVisibility;
    private String screenMode;
    private Boolean pauseApp;

    PlaybackTrace(Consumer<String> output) {
        this.output = output;
        layerSize = new LayerSizeTrace(output);
    }

    void initial(PoemEngine.State state, String reason, int progress) {
        if (progress >= 0) play = 1;
        output.accept("PLAY initial phase=" + state
                + (state == PoemEngine.State.PAUSED ? " reason=" + reason : "") + position(progress));
    }

    void pause(String reason, int progress) {
        output.accept("PLAY pause reason=" + reason + position(progress));
    }

    void crawl(boolean resumed, int progress) {
        if (!resumed || play == 0) play++;
        output.accept((resumed ? "PLAY resume-same" : "PLAY new-poem") + position(progress));
    }

    void clock(boolean resumed, long remainingMs) {
        output.accept((resumed ? "PLAY clock-resume" : "PLAY clock-start") + " remainingMs=" + remainingMs);
    }

    void screen(boolean interactive, boolean locked) {
        String next = !interactive ? "non-interactive" : locked ? "locked" : "unlocked";
        if (next.equals(screenMode)) return;
        screenMode = next;
        output.accept("SCREEN mode=" + next);
    }

    void statusBarHidden(Boolean hidden) {
        String next = hidden == null ? "unknown" : hidden ? "hidden" : "shown";
        if (next.equals(barVisibility)) return;
        barVisibility = next;
        output.accept("SCREEN statusBar=" + next + " source=window-metrics");
    }

    void pauseApp(boolean matched) {
        if (pauseApp != null && pauseApp == matched) return;
        pauseApp = matched;
        output.accept("FG pauseAppMatched=" + matched);
    }

    private String position(int progress) {
        return play > 0 && progress >= 0 ? " play=" + play + " progress=" + progress + "%" : "";
    }
}
