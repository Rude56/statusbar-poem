package io.github.rude56.poemstatus;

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
        float finish = HoleRects.finishLeft(holes, line.width());
        if (!remeasure && w == width && h == height && x == screenOriginX
                && y == screenOriginY && finish == finishLeft) return false;
        width = w;
        height = h;
        screenOriginX = x;
        screenOriginY = y;
        finishLeft = finish;
        centerBaseline = (h - (line.ascent() + line.descent())) / 2f;
        return true;
    }

    void updateHoles(List<HoleRects.Hole> holes) {
        finishLeft = HoleRects.finishLeft(holes, line.width());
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
