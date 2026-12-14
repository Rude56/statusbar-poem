package io.github.rude56.poemstatus;

import java.util.ArrayList;
import java.util.List;

/** Geometry of the currently measured line; only updated at start/resume or layout, never per frame. */
final class CrawlLayout {
    private static final float TEXT_SP = 13f;

    interface Font {
        float resolvePx(float sp);
        Line measureLine(String text, float px);
    }

    record Line(float width, float ascent, float descent) {}

    private final Font font;
    private float density = Float.NaN;
    private float fontScale;
    private float textPx;
    private String measuredText;
    private Line line;
    int width, height, screenOriginX, screenOriginY;
    final List<HoleRects.Hole> visibleHoles = new ArrayList<>();
    boolean hasWormholes;
    float finishLeft;
    private float centerBaseline;

    CrawlLayout(Font font) {
        this.font = font;
    }

    void hostChanged() {
        density = Float.NaN;
    }

    boolean update(String text, float density, float fontScale, int w, int h, int x, int y,
                   List<HoleRects.Hole> holes) {
        float px = this.density != density || this.fontScale != fontScale
                ? font.resolvePx(TEXT_SP) : textPx;
        boolean remeasure = px != textPx || !text.equals(measuredText);
        if (remeasure) {
            line = font.measureLine(text, px);
            measuredText = text;
        }
        this.density = density;
        this.fontScale = fontScale;
        textPx = px;
        boolean changed = remeasure || w != width || h != height || x != screenOriginX || y != screenOriginY;
        float previousFinish = finishLeft;
        width = w;
        height = h;
        screenOriginX = x;
        screenOriginY = y;
        updateHoles(holes);
        centerBaseline = (h - (line.ascent() + line.descent())) / 2f;
        return changed || finishLeft != previousFinish;
    }

    void updateHoles(List<HoleRects.Hole> holes) {
        visibleHoles.clear();
        hasWormholes = false;
        if (holes != null) {
            long end = (long) screenOriginX + width;
            for (HoleRects.Hole h : holes) {
                if (h == null || !h.enabled) continue;
                int l = Math.max(h.left, screenOriginX);
                int r = (int) Math.min(h.right, end);
                if (l >= r) continue;
                visibleHoles.add(l == h.left && r == h.right ? h : h.withRange(l, r));
                hasWormholes |= h.isWormhole();
                if (visibleHoles.size() == HoleRects.MAX_RENDER_HOLES) break;
            }
        }
        // User slots and normalized dynamic tunnels have separate budgets; retain
        // both before the two drawing backends sweep them left to right.
        visibleHoles.sort(java.util.Comparator.comparingInt(h -> h.left));
        finishLeft = HoleRects.finishLeft(visibleHoles, line.width());
    }

    ScrollPosition position(float left, float bob) {
        return new ScrollPosition(width, finishLeft, screenOriginX, left, bob);
    }

    float leftFor(ScrollPosition previous) {
        return previous == null ? width : previous.leftIn(width, finishLeft, screenOriginX);
    }

    float baseline(float bob) { return centerBaseline + bob; }
    float top(float baseline) { return baseline + line.ascent(); }
    float bottom(float baseline) { return baseline + line.descent(); }
    float right(float left) { return left + line.width(); }
}
